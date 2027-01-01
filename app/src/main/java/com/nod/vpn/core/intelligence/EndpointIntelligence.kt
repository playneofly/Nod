package com.nod.vpn.core.intelligence

import com.nod.vpn.core.evaluation.EndpointGrade
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser

const val AUTO_COUNTRY_CODE = "AUTO"

data class CountryInfo(
    val code: String,
    val nameFa: String,
    val flag: String
)

data class CountryOption(
    val info: CountryInfo,
    val serverCount: Int,
    val connectableCount: Int
)

data class CatalogSummary(
    val totalDiscovered: Int,
    val validatedConnectable: Int,
    val unsupportedCount: Int,
    val offlineCount: Int,
    val expiredCount: Int
)

/**
 * Automatic IP and Endpoint Intelligence module.
 * Handles deduplication, expiration detection, compatibility checks, ranking,
 * and conservative country detection ONLY from explicit verified metadata (never invented).
 */
object EndpointIntelligence {

    const val DEFAULT_EXPIRATION_MS = 7L * 24L * 3_600_000L

    private data class CountryMatcher(
        val info: CountryInfo,
        val tokens: List<String>
    )

    private val countryMatchers: List<CountryMatcher> = listOf(
        CountryMatcher(CountryInfo("DE", "آلمان", "🇩🇪"), listOf("GERMANY", "DEUTSCHLAND", "FRANKFURT", "BERLIN", "MUNICH", "FALKENSTEIN", "NUREMBERG")),
        CountryMatcher(CountryInfo("NL", "هلند", "🇳🇱"), listOf("NETHERLANDS", "HOLLAND", "AMSTERDAM", "ROTTERDAM")),
        CountryMatcher(CountryInfo("US", "آمریکا", "🇺🇸"), listOf("UNITED STATES", "USA", "NEW YORK", "LOS ANGELES", "MIAMI", "SEATTLE", "CHICAGO", "DALLAS", "ASHBURN", "ATLANTA", "SILICON")),
        CountryMatcher(CountryInfo("GB", "بریتانیا", "🇬🇧"), listOf("UNITED KINGDOM", "BRITAIN", "LONDON", "MANCHESTER", "ENGLAND")),
        CountryMatcher(CountryInfo("FR", "فرانسه", "🇫🇷"), listOf("FRANCE", "PARIS", "MARSEILLE", "STRASBOURG", "GRAVELINES")),
        CountryMatcher(CountryInfo("FI", "فنلاند", "🇫🇮"), listOf("FINLAND", "HELSINKI")),
        CountryMatcher(CountryInfo("SE", "سوئد", "🇸🇪"), listOf("SWEDEN", "STOCKHOLM")),
        CountryMatcher(CountryInfo("TR", "ترکیه", "🇹🇷"), listOf("TURKEY", "TURKIYE", "ISTANBUL", "ANKARA", "IZMIR")),
        CountryMatcher(CountryInfo("CH", "سوئیس", "🇨🇭"), listOf("SWITZERLAND", "ZURICH", "GENEVA")),
        CountryMatcher(CountryInfo("CA", "کانادا", "🇨🇦"), listOf("CANADA", "TORONTO", "MONTREAL", "VANCOUVER")),
        CountryMatcher(CountryInfo("JP", "ژاپن", "🇯🇵"), listOf("JAPAN", "TOKYO", "OSAKA")),
        CountryMatcher(CountryInfo("SG", "سنگاپور", "🇸🇬"), listOf("SINGAPORE")),
        CountryMatcher(CountryInfo("AE", "امارات", "🇦🇪"), listOf("EMIRATES", "DUBAI", "ABU DHABI", "UAE")),
        CountryMatcher(CountryInfo("PL", "لهستان", "🇵🇱"), listOf("POLAND", "WARSAW")),
        CountryMatcher(CountryInfo("AT", "اتریش", "🇦🇹"), listOf("AUSTRIA", "VIENNA")),
        CountryMatcher(CountryInfo("IT", "ایتالیا", "🇮🇹"), listOf("ITALY", "MILAN", "ROME")),
        CountryMatcher(CountryInfo("ES", "اسپانیا", "🇪🇸"), listOf("SPAIN", "MADRID", "BARCELONA")),
        CountryMatcher(CountryInfo("NO", "نروژ", "🇳🇴"), listOf("NORWAY", "OSLO")),
        CountryMatcher(CountryInfo("DK", "دانمارک", "🇩🇰"), listOf("DENMARK", "COPENHAGEN")),
        CountryMatcher(CountryInfo("IE", "ایرلند", "🇮🇪"), listOf("IRELAND", "DUBLIN")),
        CountryMatcher(CountryInfo("BE", "بلژیک", "🇧🇪"), listOf("BELGIUM", "BRUSSELS")),
        CountryMatcher(CountryInfo("CZ", "چک", "🇨🇿"), listOf("CZECH", "PRAGUE")),
        CountryMatcher(CountryInfo("RO", "رومانی", "🇷🇴"), listOf("ROMANIA", "BUCHAREST")),
        CountryMatcher(CountryInfo("BG", "بلغارستان", "🇧🇬"), listOf("BULGARIA", "SOFIA")),
        CountryMatcher(CountryInfo("AU", "استرالیا", "🇦🇺"), listOf("AUSTRALIA", "SYDNEY", "MELBOURNE")),
        CountryMatcher(CountryInfo("KR", "کره جنوبی", "🇰🇷"), listOf("KOREA", "SEOUL")),
        CountryMatcher(CountryInfo("HK", "هنگ‌کنگ", "🇭🇰"), listOf("HONG KONG", "HONGKONG")),
        CountryMatcher(CountryInfo("TW", "تایوان", "🇹🇼"), listOf("TAIWAN", "TAIPEI")),
        CountryMatcher(CountryInfo("IN", "هند", "🇮🇳"), listOf("INDIA", "MUMBAI", "DELHI")),
        CountryMatcher(CountryInfo("BR", "برزیل", "🇧🇷"), listOf("BRAZIL", "SAO PAULO")),
        CountryMatcher(CountryInfo("RU", "روسیه", "🇷🇺"), listOf("RUSSIA", "MOSCOW")),
        CountryMatcher(CountryInfo("UA", "اوکراین", "🇺🇦"), listOf("UKRAINE", "KYIV", "KIEV")),
        CountryMatcher(CountryInfo("LT", "لیتوانی", "🇱🇹"), listOf("LITHUANIA", "VILNIUS")),
        CountryMatcher(CountryInfo("LV", "لتونی", "🇱🇻"), listOf("LATVIA", "RIGA")),
        CountryMatcher(CountryInfo("EE", "استونی", "🇪🇪"), listOf("ESTONIA", "TALLINN")),
        CountryMatcher(CountryInfo("HU", "مجارستان", "🇭🇺"), listOf("HUNGARY", "BUDAPEST")),
        CountryMatcher(CountryInfo("PT", "پرتغال", "🇵🇹"), listOf("PORTUGAL", "LISBON")),
        CountryMatcher(CountryInfo("GR", "یونان", "🇬🇷"), listOf("GREECE", "ATHENS")),
        CountryMatcher(CountryInfo("AM", "ارمنستان", "🇦🇲"), listOf("ARMENIA", "YEREVAN")),
        CountryMatcher(CountryInfo("AZ", "آذربایجان", "🇦🇿"), listOf("AZERBAIJAN", "BAKU")),
        CountryMatcher(CountryInfo("GE", "گرجستان", "🇬🇪"), listOf("GEORGIA", "TBILISI")),
        CountryMatcher(CountryInfo("MD", "مولداوی", "🇲🇩"), listOf("MOLDOVA", "CHISINAU")),
        CountryMatcher(CountryInfo("KZ", "قزاقستان", "🇰🇿"), listOf("KAZAKHSTAN", "ALMATY")),
        CountryMatcher(CountryInfo("IR", "ایران", "🇮🇷"), listOf("IRAN", "TEHRAN"))
    )

    val countryCatalog: List<CountryInfo> = countryMatchers.map { it.info }

    private val countryByIso: Map<String, CountryInfo> = countryCatalog.associateBy { it.code }

    fun countryByCode(code: String): CountryInfo? = countryByIso[code.trim().uppercase()]

    fun deduplicate(configs: List<ServerConfigEntity>): List<ServerConfigEntity> {
        val seen = linkedSetOf<String>()
        return configs.filter { seen.add(ConfigParser.canonicalKey(it)) }
    }

    fun isExpired(entity: ServerConfigEntity, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (entity.isPinned) return false
        val lastActivity = entity.lastTestedAt ?: entity.createdAt
        return (nowMs - lastActivity) > DEFAULT_EXPIRATION_MS && entity.successCount == 0
    }

    fun rankCandidates(configs: List<ServerConfigEntity>, nowMs: Long = System.currentTimeMillis()): List<ServerConfigEntity> =
        configs.sortedWith(
            compareByDescending<ServerConfigEntity> { it.isPinned }
                .thenByDescending { it.isUsable }
                .thenByDescending { ServerEvaluationEngine.evaluateEntity(it, nowMs).score }
                .thenBy { if ((it.lastDelayMs ?: -1L) > 0L) it.lastDelayMs!! else Long.MAX_VALUE }
        )

    fun summarizeCatalog(configs: List<ServerConfigEntity>, nowMs: Long = System.currentTimeMillis()): CatalogSummary {
        var connectable = 0
        var unsupported = 0
        var offline = 0
        var expired = 0
        for (cfg in configs) {
            if (!cfg.isUsable) {
                unsupported++
                continue
            }
            if (isExpired(cfg, nowMs)) expired++
            val eval = ServerEvaluationEngine.evaluateEntity(cfg, nowMs)
            when (eval.grade) {
                EndpointGrade.EXCELLENT, EndpointGrade.GOOD, EndpointGrade.AVERAGE -> connectable++
                EndpointGrade.OFFLINE -> offline++
                else -> Unit
            }
        }
        return CatalogSummary(
            totalDiscovered = configs.size,
            validatedConnectable = connectable,
            unsupportedCount = unsupported,
            offlineCount = offline,
            expiredCount = expired
        )
    }

    /**
     * Groups usable servers by their explicitly declared country metadata.
     * Unknown servers are never assigned a fabricated country.
     */
    fun groupCountries(
        configs: List<ServerConfigEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): List<CountryOption> {
        data class Bucket(val info: CountryInfo, var total: Int = 0, var connectable: Int = 0)
        val buckets = linkedMapOf<String, Bucket>()
        for (cfg in configs) {
            if (!cfg.isUsable) continue
            val country = extractCountry(cfg.name) ?: continue
            // Never surface Iran as a circumvention exit country target unless explicitly imported later;
            // keep it grouped only if present so nothing is silently hidden from counts.
            val bucket = buckets.getOrPut(country.code) { Bucket(country) }
            bucket.total++
            val eval = ServerEvaluationEngine.evaluateEntity(cfg, nowMs)
            if (eval.grade == EndpointGrade.EXCELLENT || eval.grade == EndpointGrade.GOOD || eval.grade == EndpointGrade.AVERAGE) {
                bucket.connectable++
            }
        }
        return buckets.values
            .map { CountryOption(it.info, it.total, it.connectable) }
            .sortedWith(
                compareByDescending<CountryOption> { it.connectableCount }
                    .thenByDescending { it.serverCount }
                    .thenBy { it.info.nameFa }
            )
    }

    /**
     * Infers CountryInfo ONLY when an explicit flag emoji or unambiguous country/city token exists
     * in the config remark. Returns null when unknown — never fabricates a country.
     */
    fun extractCountry(name: String): CountryInfo? {
        if (name.isBlank()) return null
        for (matcher in countryMatchers) {
            if (name.contains(matcher.info.flag)) return matcher.info
        }
        val upper = name.uppercase()
        for (matcher in countryMatchers) {
            if (matcher.tokens.any { it in upper }) return matcher.info
        }
        // Conservative check for standalone ISO code delimiters like "[DE]", "| NL |", "_US_"
        val isoRegex = Regex("""(?:^|[\s\[\(\|_,\-•])([A-Z]{2})(?:$|[\s\]\)\|_,\-•])""")
        for (match in isoRegex.findAll(upper)) {
            val code = match.groupValues[1]
            // Avoid false positives from common protocol/transport tokens
            if (code in setOf("WS", "H2", "SS", "IP", "CF", "TLS", "SNI", "CDN", "VIP", "PRO", "NEW", "TOP", "OK")) {
                continue
            }
            val found = countryByIso[code]
            if (found != null) return found
        }
        return null
    }

    /**
     * Infers region label ONLY when an explicit ISO/flag token exists in the config remark.
     * Returns empty string when unknown — never fabricates a country.
     */
    fun extractDeclaredRegion(name: String): String = extractCountry(name)?.nameFa.orEmpty()
}
