package com.nod.vpn.data.network

import android.content.Context
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.security.EncryptedLocalStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class BundledSourcesFile(
    val version: Int = 1,
    val sources: List<BundledSourceItem> = emptyList()
)

@Serializable
data class BundledSourceItem(
    val id: String,
    val name: String,
    val url: String,
    val mirrorGroup: String = "",
    val enabled: Boolean = true
)

@Serializable
data class NodBundle(
    val schema: String = BUNDLE_SCHEMA,
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val warning: String = "منبع خارجی/دوستانه — پیش از استفاده بررسی شود.",
    val configs: List<String> = emptyList(),
    val sourceUrls: List<String> = emptyList()
) {
    companion object {
        const val BUNDLE_SCHEMA = "nod-peer-bundle"
    }
}

sealed class BundleImportResult {
    data class Success(val configsAdded: Int, val sourcesAdded: Int, val warning: String?) : BundleImportResult()
    data class Error(val message: String) : BundleImportResult()
}

class SourceManager(
    private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; prettyPrint = false }
    private val cacheDir: File = File(context.filesDir, "encrypted_cache").apply { mkdirs() }

    fun loadBundledSources(): List<SubscriptionEntity> = runCatching {
        val raw = context.assets.open("sources.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val items = json.decodeFromString(BundledSourcesFile.serializer(), raw).sources
        items.mapNotNull { item ->
            if (!SubscriptionFetcher.isValidSubscriptionUrl(item.url)) return@mapNotNull null
            SubscriptionEntity(
                name = item.name.take(64),
                url = item.url.trim(),
                mirrorGroup = item.mirrorGroup.trim(),
                enabled = item.enabled,
                isUserAdded = false,
                cacheKey = cacheKeyFor(item.url)
            )
        }
    }.getOrDefault(emptyList())

    /**
     * Fetches a subscription trying its own URL first, then any explicit mirrors in the same
     * mirrorGroup or user-configured mirrors. Never injects untrusted third-party proxies.
     */
    suspend fun fetchWithMirrors(
        subscription: SubscriptionEntity,
        allSources: List<SubscriptionEntity>,
        customMirrors: List<String>,
        useLocalTunnelProxy: Boolean,
        maxConfigs: Int = 250
    ): SubscriptionFetcher.FetchResult {
        val candidateUrls = buildMirrorUrlList(subscription, allSources, customMirrors)
        var lastError = "خطای ناشناخته"

        for ((index, candidateUrl) in candidateUrls.withIndex()) {
            val res = SubscriptionFetcher.fetch(
                url = candidateUrl,
                subscriptionId = subscription.id,
                etag = if (index == 0) subscription.etag else null,
                lastModified = if (index == 0) subscription.lastModified else null,
                useLocalTunnelProxy = useLocalTunnelProxy,
                maxConfigs = maxConfigs
            )
            when (res) {
                is SubscriptionFetcher.FetchResult.Success -> {
                    if (!res.notModified && res.rawBody.isNotBlank()) {
                        saveEncryptedSnapshot(subscription.cacheKey ?: cacheKeyFor(subscription.url), res.rawBody)
                    }
                    return res
                }
                is SubscriptionFetcher.FetchResult.Error -> {
                    lastError = res.message
                }
            }
        }

        // Fall back to private encrypted local snapshot if all mirrors are unreachable
        val cachedConfigs = loadCachedConfigs(subscription.cacheKey ?: cacheKeyFor(subscription.url), subscription.id, maxConfigs)
        return if (cachedConfigs.isNotEmpty()) {
            SubscriptionFetcher.FetchResult.Success(
                configs = cachedConfigs,
                rawBody = "",
                title = subscription.name,
                etag = subscription.etag,
                lastModified = subscription.lastModified,
                fetchedUrl = subscription.url,
                notModified = false
            )
        } else {
            SubscriptionFetcher.FetchResult.Error(lastError)
        }
    }

    fun buildMirrorUrlList(
        subscription: SubscriptionEntity,
        allSources: List<SubscriptionEntity>,
        customMirrors: List<String>
    ): List<String> {
        val urls = linkedSetOf(subscription.url.trim())
        if (subscription.mirrorGroup.isNotBlank()) {
            allSources
                .filter { it.enabled && it.id != subscription.id && it.mirrorGroup == subscription.mirrorGroup }
                .forEach { urls.add(it.url.trim()) }
        }
        // Automatically append jsDelivr CDN mirror and user-configured mirrors for GitHub raw URLs
        val trimmed = subscription.url.trim()
        if (trimmed.contains("raw.githubusercontent.com", ignoreCase = true)) {
            toJsDelivrMirror(trimmed)?.let { urls.add(it) }
            customMirrors.forEach { prefix ->
                val clean = prefix.trim().trimEnd('/')
                if (clean.startsWith("https://")) {
                    urls.add("$clean/$trimmed")
                }
            }
        }
        return urls.toList()
    }

    private fun toJsDelivrMirror(rawUrl: String): String? {
        val refsMatch = GITHUB_REFS_HEADS_REGEX.matchEntire(rawUrl)
        if (refsMatch != null) {
            val (owner, repo, branch, path) = refsMatch.destructured
            return "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path"
        }
        val match = GITHUB_RAW_REGEX.matchEntire(rawUrl) ?: return null
        val (owner, repo, branch, path) = match.destructured
        return "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path"
    }

    companion object {
        private val GITHUB_REFS_HEADS_REGEX =
            Regex("""^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/refs/heads/([^/]+)/(.+)$""", RegexOption.IGNORE_CASE)
        private val GITHUB_RAW_REGEX =
            Regex("""^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$""", RegexOption.IGNORE_CASE)
    }

    fun saveEncryptedSnapshot(key: String, rawBody: String) {
        val cipher = runCatching { EncryptedLocalStore.encryptToBase64(rawBody) }.getOrNull() ?: return
        runCatching {
            File(cacheDir, "$key.enc").writeText(cipher, Charsets.UTF_8)
        }
    }

    fun loadCachedConfigs(key: String, subscriptionId: Long, maxConfigs: Int = 250): List<ServerConfigEntity> {
        val file = File(cacheDir, "$key.enc")
        if (!file.exists()) return emptyList()
        val raw = runCatching { EncryptedLocalStore.decryptFromBase64(file.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return emptyList()
        return ConfigParser.parseBatch(raw, subscriptionId = subscriptionId, sourceId = "cache_$subscriptionId", maxPoolSize = maxConfigs)
    }

    fun clearAllCaches() {
        runCatching { cacheDir.listFiles()?.forEach { it.delete() } }
    }

    fun exportBundleJson(configs: List<ServerConfigEntity>, sources: List<SubscriptionEntity>): String {
        val safeConfigs = configs.filter { it.isUsable }.take(200).map { it.rawUri }
        val safeSources = sources.filter { SubscriptionFetcher.isValidSubscriptionUrl(it.url) }.map { it.url }
        val bundle = NodBundle(
            configs = safeConfigs,
            sourceUrls = safeSources
        )
        return json.encodeToString(NodBundle.serializer(), bundle)
    }

    fun parseAndValidateBundle(rawJson: String): NodBundle? = runCatching {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || trimmed.length > 512_000) return@runCatching null
        val bundle = json.decodeFromString(NodBundle.serializer(), trimmed)
        if (bundle.schema != NodBundle.BUNDLE_SCHEMA) return@runCatching null
        val validUrls = bundle.sourceUrls.filter { SubscriptionFetcher.isValidSubscriptionUrl(it) }
        val validConfigs = bundle.configs.filter { it.length in 10..4096 }
        bundle.copy(configs = validConfigs, sourceUrls = validUrls)
    }.getOrNull()

    fun cacheKeyFor(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
