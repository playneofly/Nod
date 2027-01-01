package com.nod.vpn.core.engine

import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.NetworkPathMemoryEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount

/**
 * Lazy, deterministic Candidate Matrix Generator (Phase 11).
 * Expands real primitives into deduplicated, pruned, budgeted test tuples
 * across Tier 0..3 instead of inventing fake protocol names.
 */
class CandidateMatrixGenerator {

    data class MatrixSnapshot(
        val tier0: List<CandidateTuple>,
        val tier1: List<CandidateTuple>,
        val totalRaw: Int,
        val prunedCount: Int
    ) {
        val orderedInitial: List<CandidateTuple>
            get() = tier0 + tier1
    }

    fun buildCanonicalKey(
        engineId: EngineId,
        protocol: String,
        hostOrIp: String,
        port: Int,
        sni: String,
        path: String,
        transport: String,
        security: String
    ): String = listOf(
        engineId.name.lowercase(),
        protocol.lowercase(),
        hostOrIp.lowercase(),
        port.toString(),
        sni.lowercase(),
        path,
        transport.lowercase(),
        security.lowercase()
    ).joinToString("|")

    fun generateInitialMatrix(
        servers: List<ServerConfigEntity>,
        memory: List<NetworkPathMemoryEntity>,
        edges: List<EdgeScanResultEntity>,
        settings: NodSettings,
        warpAccount: WarpAccount?,
        capabilities: Map<EngineId, EngineCapabilities>,
        requestedServerId: Long? = null,
        excludedKeys: Set<String> = emptySet(),
        budgetCap: Int = 80
    ): MatrixSnapshot {
        val seenKeys = mutableSetOf<String>()
        seenKeys.addAll(excludedKeys)
        var totalRaw = 0
        var pruned = 0

        val targetCountry = settings.selectedCountryCode.trim().uppercase().ifBlank { AUTO_COUNTRY_CODE }
        val strictCountryMode = targetCountry != AUTO_COUNTRY_CODE && requestedServerId == null

        val tier0 = mutableListOf<CandidateTuple>()
        val tier1 = mutableListOf<CandidateTuple>()

        fun tryAdd(target: MutableList<CandidateTuple>, tuple: CandidateTuple, requiresAvailable: Boolean = true): Boolean {
            totalRaw++
            if (tuple.engineId !in settings.enabledEngines) {
                pruned++
                return false
            }
            if (requiresAvailable && capabilities[tuple.engineId]?.availableInBuild == false) {
                pruned++
                return false
            }
            if (!seenKeys.add(tuple.canonicalKey)) {
                pruned++
                return false
            }
            if (tier0.size + tier1.size >= budgetCap) {
                pruned++
                return false
            }
            target.add(tuple)
            return true
        }

        val serverById = servers.associateBy { it.id }
        val scopedServers = if (strictCountryMode) {
            servers.filter { EndpointIntelligence.extractCountry(it.name)?.code == targetCountry }
        } else {
            servers
        }
        val scopedServerById = scopedServers.associateBy { it.id }

        // Requested server always goes first in Tier 0
        if (requestedServerId != null) {
            serverById[requestedServerId]?.let { srv ->
                if (srv.isUsable) {
                    tryAdd(tier0, serverToTuple(srv, SearchTier.TIER_0_MEMORY, PathTag.DIRECT))
                } else {
                    totalRaw++
                    pruned++
                }
            }
        }

        // Tier 0: Fast working tuples for this operator/network + pinned user configs
        // Avoid locking Tier 0 onto slow/congested free relays (< 150 KB/s or > 600ms)
        for (mem in memory) {
            val srv = mem.serverId?.let { scopedServerById[it] }
            val fastEnough = (mem.delayMs ?: 999L) <= 600L &&
                (srv == null || srv.downloadBps == 0L || srv.downloadBps >= 150_000L)
            if (srv != null && srv.isUsable && fastEnough) {
                tryAdd(tier0, serverToTuple(srv, SearchTier.TIER_0_MEMORY, PathTag.DIRECT))
            } else if (!strictCountryMode && mem.engineId == EngineId.WARP.name && warpAccount != null) {
                tryAdd(tier0, warpTuple(warpAccount, SearchTier.TIER_0_MEMORY, fragmentProfileId = null))
            }
        }

        scopedServers.filter { it.isPinned }.forEach { srv ->
            if (!srv.isUsable) {
                totalRaw++
                pruned++
            } else {
                tryAdd(tier0, serverToTuple(srv, SearchTier.TIER_0_MEMORY, PathTag.DIRECT))
            }
        }

        // Tier 1: Diverse beam sorted by composite speed/quality score
        val nowMs = System.currentTimeMillis()
        val usableServers = scopedServers.filter {
            if (!it.isUsable) {
                totalRaw++
                pruned++
                false
            } else {
                true
            }
        }.sortedWith(
            compareByDescending<com.nod.vpn.data.model.ServerConfigEntity> {
                com.nod.vpn.core.evaluation.ServerEvaluationEngine.evaluateEntity(it, nowMs).score
            }
                .thenByDescending { it.downloadBps }
                .thenByDescending { it.successCount - it.failCount }
                .thenBy { if (it.lastDelayMs != null && it.lastDelayMs > 0) it.lastDelayMs else Long.MAX_VALUE }
                .thenBy { if (it.security == "reality" || it.security == "tls" || it.transport == "hysteria") 0 else 1 }
        )

        // In AUTO mode, seed top 2 clean Cloudflare WARP endpoints immediately alongside top Xray nodes
        // so WireGuard/WARP competes head-to-head in the very first speed race wave.
        if (!strictCountryMode && warpAccount != null && EngineId.WARP in settings.enabledEngines) {
            tryAdd(tier1, warpTuple(warpAccount, SearchTier.TIER_1_BEAM, fragmentProfileId = null))
            WARP_CLEAN_ENDPOINTS.take(2).forEach { (host, port) ->
                tryAdd(
                    tier1,
                    warpTuple(
                        account = warpAccount,
                        tier = SearchTier.TIER_1_BEAM,
                        fragmentProfileId = null,
                        overrideHost = host,
                        overridePort = port
                    )
                )
            }
        }

        val engineOrder = settings.engineOrder.filter { it in settings.enabledEngines }
        val maxServersInBeam = if (settings.dataSaver) 12 else 28
        val bestEdge = edges.firstOrNull { it.h2Reachable } ?: edges.firstOrNull()

        // Interleave families (Direct, CF-Edge, Fragment, WARP, Psiphon, Tor, DNS)
        var xrayInserted = 0
        for (engine in engineOrder) {
            when (engine) {
                EngineId.XRAY -> {
                    // Round-robin across protocols so no single protocol crowds out working paths
                    val protocolPriority = listOf("VLESS", "HYSTERIA2", "TROJAN", "VMESS", "SHADOWSOCKS", "WIREGUARD", "SOCKS5", "HTTP")
                    val grouped = usableServers.groupBy { it.protocol.uppercase() }
                    val orderedGroups = (protocolPriority + (grouped.keys - protocolPriority.toSet()))
                        .mapNotNull { proto -> grouped[proto]?.takeIf { it.isNotEmpty() }?.iterator() }

                    while (xrayInserted < maxServersInBeam && orderedGroups.any { it.hasNext() }) {
                        for (iter in orderedGroups) {
                            if (xrayInserted >= maxServersInBeam) break
                            if (!iter.hasNext()) continue
                            val srv = iter.next()
                            val tag = if (srv.transport == "ws" || srv.transport == "httpupgrade" || srv.transport == "xhttp") {
                                PathTag.CF_EDGE
                            } else {
                                PathTag.DIRECT
                            }
                            if (tryAdd(tier1, serverToTuple(srv, SearchTier.TIER_1_BEAM, tag))) {
                                xrayInserted++
                            }
                        }
                    }

                    // Automatic TLS-Fragment variants for top TLS/Reality servers to bypass SNI/DPI filtering
                    val tlsCandidates = usableServers.filter { it.security == "tls" || it.security == "reality" }
                        .take(if (settings.dataSaver) 1 else 2)
                    tlsCandidates.forEachIndexed { idx, srv ->
                        tryAdd(
                            tier1,
                            serverToTuple(
                                server = srv,
                                tier = SearchTier.TIER_1_BEAM,
                                tag = PathTag.FRAGMENT,
                                fragmentProfileId = "tlshello-light"
                            )
                        )
                        if (idx == 0 && !settings.dataSaver) {
                            tryAdd(
                                tier1,
                                serverToTuple(
                                    server = srv,
                                    tier = SearchTier.TIER_1_BEAM,
                                    tag = PathTag.FRAGMENT,
                                    fragmentProfileId = "tlshello-tight"
                                )
                            )
                        }
                    }
                    // Optional CF-Edge override if user ran Edge Hunter
                    val topSrv = usableServers.firstOrNull()
                    if (bestEdge != null && topSrv != null && (topSrv.transport == "ws" || topSrv.transport == "httpupgrade")) {
                        tryAdd(
                            tier1,
                            serverToTuple(
                                server = topSrv,
                                tier = SearchTier.TIER_1_BEAM,
                                tag = PathTag.CF_EDGE,
                                overrideAddress = bestEdge.ip,
                                overrideSni = bestEdge.sni.ifBlank { topSrv.sni }
                            )
                        )
                    }
                }
                EngineId.WARP -> {
                    // Remaining clean WARP endpoints when user didn't lock a specific country
                    if (!strictCountryMode && warpAccount != null) {
                        val cleanEndpoints = if (settings.dataSaver) WARP_CLEAN_ENDPOINTS.take(3) else WARP_CLEAN_ENDPOINTS
                        for ((host, port) in cleanEndpoints) {
                            tryAdd(
                                tier1,
                                warpTuple(
                                    account = warpAccount,
                                    tier = SearchTier.TIER_1_BEAM,
                                    fragmentProfileId = null,
                                    overrideHost = host,
                                    overridePort = port
                                )
                            )
                        }
                    }
                }
                EngineId.PSIPHON -> {
                    if (strictCountryMode) continue
                    val host = settings.psiphonManualCdnIp.trim().ifBlank { "auto-cdn" }
                    val key = buildCanonicalKey(EngineId.PSIPHON, "psiphon", host, 443, settings.psiphonManualSni, "/", "tls", "tls")
                    tryAdd(
                        tier1,
                        CandidateTuple(
                            canonicalKey = key,
                            engineId = EngineId.PSIPHON,
                            protocol = "PSIPHON",
                            hostOrIp = host,
                            port = 443,
                            sni = settings.psiphonManualSni,
                            pathTag = PathTag.PSIPHON,
                            tier = SearchTier.TIER_1_BEAM,
                            displayName = if (host == "auto-cdn") "سایفون (خودکار)" else "سایفون ($host)"
                        )
                    )
                }
                EngineId.TOR -> {
                    if (strictCountryMode) continue
                    val bridgeVariant = if (settings.torCustomBridges.isNotBlank()) "custom" else "snowflake"
                    val key = buildCanonicalKey(EngineId.TOR, bridgeVariant, "tor-net", 443, "", "/", "pt", "tls")
                    tryAdd(
                        tier1,
                        CandidateTuple(
                            canonicalKey = key,
                            engineId = EngineId.TOR,
                            protocol = bridgeVariant.uppercase(),
                            hostOrIp = "tor-net",
                            port = 443,
                            pathTag = PathTag.TOR_SNOWFLAKE,
                            tier = SearchTier.TIER_1_BEAM,
                            displayName = if (bridgeVariant == "custom") "تور (پل دستی)" else "تور (Snowflake)",
                            bridgeVariant = bridgeVariant
                        )
                    )
                }
                EngineId.DNS_TUNNEL -> {
                    if (strictCountryMode) continue
                    if (settings.enableDnsTunnelOptIn && settings.dnsTunnelDomain.isNotBlank()) {
                        val key = buildCanonicalKey(
                            EngineId.DNS_TUNNEL, "dnstt", settings.dnsTunnelResolver, 53,
                            settings.dnsTunnelDomain, "", "dns", "noise"
                        )
                        tryAdd(
                            tier1,
                            CandidateTuple(
                                canonicalKey = key,
                                engineId = EngineId.DNS_TUNNEL,
                                protocol = "DNSTT",
                                hostOrIp = settings.dnsTunnelResolver,
                                port = 53,
                                sni = settings.dnsTunnelDomain,
                                pathTag = PathTag.DNS_TUNNEL,
                                tier = SearchTier.TIER_1_BEAM,
                                displayName = "تونل DNS (اضطراری)"
                            )
                        )
                    }
                }
            }
        }

        return MatrixSnapshot(
            tier0 = tier0,
            tier1 = tier1,
            totalRaw = totalRaw,
            prunedCount = pruned
        )
    }

    /**
     * Tier 2: Local mutations of a winning/promising tuple (SNI, fragment, edge IP, uTLS fingerprint).
     */
    fun generateTier2Mutations(
        winner: CandidateTuple,
        sniCandidates: List<String>,
        fingerprints: List<String>,
        fragmentIds: List<String>,
        edges: List<EdgeScanResultEntity>,
        excludedKeys: Set<String>,
        limit: Int = 12
    ): List<CandidateTuple> {
        if (winner.engineId != EngineId.XRAY) return emptyList()
        val seen = excludedKeys.toMutableSet()
        seen.add(winner.canonicalKey)
        val out = mutableListOf<CandidateTuple>()

        for (frag in fragmentIds.take(2)) {
            val mut = winner.copy(
                canonicalKey = "${winner.canonicalKey}|frag=$frag",
                fragmentProfileId = frag,
                pathTag = PathTag.FRAGMENT,
                tier = SearchTier.TIER_2_MUTATE,
                displayName = "${winner.displayName} • Frag($frag)"
            )
            if (seen.add(mut.canonicalKey) && out.size < limit) out.add(mut)
        }

        for (edge in edges.take(4)) {
            val sni = edge.sni.ifBlank { winner.sni }
            val mut = winner.copy(
                canonicalKey = buildCanonicalKey(
                    winner.engineId, winner.protocol, edge.ip, edge.port, sni, winner.path, winner.transport, winner.security
                ),
                hostOrIp = edge.ip,
                port = edge.port,
                sni = sni,
                overrideAddress = edge.ip,
                pathTag = PathTag.CF_EDGE,
                tier = SearchTier.TIER_2_MUTATE,
                displayName = "${winner.displayName} • Edge ${edge.ip}"
            )
            if (seen.add(mut.canonicalKey) && out.size < limit) out.add(mut)
        }

        for (fp in fingerprints.take(2)) {
            val mut = winner.copy(
                canonicalKey = "${winner.canonicalKey}|fp=$fp",
                fingerprint = fp,
                tier = SearchTier.TIER_2_MUTATE,
                displayName = "${winner.displayName} • $fp"
            )
            if (seen.add(mut.canonicalKey) && out.size < limit) out.add(mut)
        }

        for (sni in sniCandidates.take(2)) {
            val mut = winner.copy(
                canonicalKey = buildCanonicalKey(
                    winner.engineId, winner.protocol, winner.hostOrIp, winner.port, sni, winner.path, winner.transport, winner.security
                ),
                sni = sni,
                pathTag = PathTag.CF_EDGE,
                tier = SearchTier.TIER_2_MUTATE,
                displayName = "${winner.displayName} • SNI"
            )
            if (seen.add(mut.canonicalKey) && out.size < limit) out.add(mut)
        }

        return out
    }

    private fun serverToTuple(
        server: ServerConfigEntity,
        tier: SearchTier,
        tag: PathTag,
        fragmentProfileId: String? = null,
        overrideAddress: String? = null,
        overrideSni: String? = null
    ): CandidateTuple {
        val host = overrideAddress ?: server.address
        val sni = overrideSni ?: server.sni
        val baseKey = buildCanonicalKey(
            engineId = EngineId.XRAY,
            protocol = server.protocol,
            hostOrIp = host,
            port = server.port,
            sni = sni,
            path = server.path,
            transport = server.transport,
            security = server.security
        )
        val finalKey = if (fragmentProfileId != null) "$baseKey|frag=$fragmentProfileId" else baseKey
        return CandidateTuple(
            canonicalKey = finalKey,
            engineId = EngineId.XRAY,
            protocol = server.protocol,
            hostOrIp = host,
            port = server.port,
            sni = sni,
            path = server.path,
            transport = server.transport,
            security = server.security,
            pathTag = tag,
            tier = tier,
            serverId = server.id,
            displayName = if (fragmentProfileId != null) "${server.name} • Frag" else server.name,
            fragmentProfileId = fragmentProfileId,
            overrideAddress = overrideAddress
        )
    }

    private fun warpTuple(
        account: WarpAccount,
        tier: SearchTier,
        fragmentProfileId: String?,
        overrideHost: String? = null,
        overridePort: Int? = null
    ): CandidateTuple {
        val rawEndpoint = account.endpoint.trim()
        val host = overrideHost ?: rawEndpoint.substringBeforeLast(":").trim('[', ']').ifBlank { "162.159.192.1" }
        val port = overridePort ?: (rawEndpoint.substringAfterLast(":", "2408").toIntOrNull() ?: 2408)
        val baseKey = buildCanonicalKey(EngineId.WARP, "WIREGUARD", host, port, "", "", "udp", "noise")
        val finalKey = if (fragmentProfileId != null) "$baseKey|frag=$fragmentProfileId" else baseKey
        val label = if (overrideHost != null) "Cloudflare WARP ($host:$port)" else "Cloudflare WARP"
        return CandidateTuple(
            canonicalKey = finalKey,
            engineId = EngineId.WARP,
            protocol = "WIREGUARD",
            hostOrIp = host,
            port = port,
            pathTag = if (fragmentProfileId != null) PathTag.FRAGMENT else PathTag.WARP,
            tier = tier,
            displayName = if (fragmentProfileId != null) "$label • Fragment" else label,
            fragmentProfileId = fragmentProfileId
        )
    }

    companion object {
        val WARP_CLEAN_ENDPOINTS: List<Pair<String, Int>> = listOf(
            "162.159.192.1" to 2408,
            "162.159.193.5" to 500,
            "188.114.96.1" to 890,
            "188.114.97.2" to 1701,
            "162.159.195.2" to 4500,
            "188.114.98.3" to 2371
        )
    }
}
