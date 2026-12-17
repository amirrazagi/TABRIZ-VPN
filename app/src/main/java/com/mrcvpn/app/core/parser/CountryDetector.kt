package com.mrcvpn.app.core.parser

import java.util.Locale

/**
 * Best-effort country detection for display purposes only (flag badge +
 * country filter). Sources, in order:
 *  1. flag emoji (regional-indicator pair) anywhere in the name
 *  2. a leading/bracketed ISO code like `DE`, `[NL]`, `US-…`
 *  3. common English/Persian country keywords in the name
 * Returns an ISO-3166 alpha-2 code or null. Never used for routing.
 */
object CountryDetector {

    fun detectFromName(name: String): String? {
        flagCodeFromEmoji(name)?.let { return it }

        // Bracketed or tokenised alpha-2 at the start, e.g. "[DE] Frankfurt"
        Regex("""^\s*[\[\(|]?\s*([A-Za-z]{2})\b""").find(name)?.let { match ->
            val code = match.groupValues[1].uppercase()
            if (isRealCountryCode(code) && looksLikeCodeContext(name, match)) return code
        }

        val lower = name.lowercase()
        for ((keyword, code) in keywords) {
            if (lower.contains(keyword)) return code
        }
        return null
    }

    private fun looksLikeCodeContext(name: String, match: MatchResult): Boolean {
        val token = match.groupValues[1]
        val after = name.substring(match.range.last + 1).trimStart()
        // "DE Frankfurt", "DE | ...", "[DE] ...", "US-West"
        return token.all { it.isUpperCase() } ||
            after.startsWith("|") || after.startsWith("-") || after.startsWith("]") ||
            after.startsWith(")") || after.startsWith(":")
    }

    fun flagCodeFromEmoji(name: String): String? {
        val chars = ArrayList<Char>()
        var i = 0
        while (i < name.length) {
            val c = name[i]
            if (c.code in 0x1F1E6..0x1F1FF) {
                chars += c
                if (chars.size == 2) {
                    val code = chars.map { ('A' + (it.code - 0x1F1E6)).toString() }
                        .joinToString("")
                    if (isRealCountryCode(code)) return code
                    chars.clear()
                }
            } else {
                chars.clear()
            }
            i++
        }
        return null
    }

    fun emojiFlag(countryCode: String?): String {
        if (countryCode.isNullOrBlank() || countryCode.length != 2) return "🌐"
        val first = 0x1F1E6 + (countryCode[0].uppercaseChar().code - 'A'.code)
        val second = 0x1F1E6 + (countryCode[1].uppercaseChar().code - 'A'.code)
        return StringBuilder().appendCodePoint(first).appendCodePoint(second).toString()
    }

    fun localizedName(countryCode: String?, locale: Locale): String {
        if (countryCode.isNullOrBlank()) return ""
        return runCatching {
            Locale.Builder().setRegion(countryCode.uppercase()).build()
                .getDisplayCountry(locale)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: countryCode.uppercase()
    }

    private val knownCodes: Set<String> by lazy { Locale.getISOCountries().toHashSet() }

    private fun isRealCountryCode(code: String): Boolean = code.uppercase() in knownCodes

    private val keywords: List<Pair<String, String>> = listOf(
        "germany" to "DE", "deutschland" to "DE", "آلمان" to "DE", "frankfurt" to "DE", "nuremberg" to "DE",
        "netherlands" to "NL", "holland" to "NL", "amsterdam" to "NL", "هلند" to "NL",
        "finland" to "FI", "helsinki" to "FI", "فنلاند" to "FI",
        "sweden" to "SE", "stockholm" to "SE", "سوئد" to "SE",
        "france" to "FR", "paris" to "FR", "فرانسه" to "FR",
        "united kingdom" to "GB", "london" to "GB", "england" to "GB", "بریتانیا" to "GB", "لندن" to "GB",
        "united states" to "US", "america" to "US", "new york" to "US", "los angeles" to "US",
        "chicago" to "US", "virginia" to "US", "آمریکا" to "US",
        "canada" to "CA", "toronto" to "CA", "کانادا" to "CA",
        "japan" to "JP", "tokyo" to "JP", "ژاپن" to "JP",
        "singapore" to "SG", "سنگاپور" to "SG",
        "hong kong" to "HK", "هنگ کنگ" to "HK",
        "korea" to "KR", "seoul" to "KR", "کره" to "KR",
        "turkey" to "TR", "istanbul" to "TR", "ترکیه" to "TR", "استانبول" to "TR",
        "emirates" to "AE", "dubai" to "AE", "امارات" to "AE", "دبی" to "AE",
        "iran" to "IR", "tehran" to "IR", "ایران" to "IR", "تهران" to "IR",
        "azerbaijan" to "AZ", "baku" to "AZ", "آذربایجان" to "AZ", "باکو" to "AZ",
        "russia" to "RU", "moscow" to "RU", "روسیه" to "RU", "مسکو" to "RU",
        "poland" to "PL", "warsaw" to "PL", "لهستان" to "PL",
        "switzerland" to "CH", "zurich" to "CH", "سوئیس" to "CH",
        "austria" to "AT", "vienna" to "AT", "اتریش" to "AT",
        "spain" to "ES", "madrid" to "ES", "اسپانیا" to "ES",
        "italy" to "IT", "milan" to "IT", "rome" to "IT", "ایتالیا" to "IT",
        "portugal" to "PT", "lisbon" to "PT", "پرتغال" to "PT",
        "brazil" to "BR", "sao paulo" to "BR", "برزیل" to "BR",
        "india" to "IN", "mumbai" to "IN", "هند" to "IN",
        "indonesia" to "ID", "jakarta" to "ID", "اندونزی" to "ID",
        "malaysia" to "MY", "kuala lumpur" to "MY", "مالزی" to "MY",
        "thailand" to "TH", "bangkok" to "TH", "تایلند" to "TH",
        "vietnam" to "VN", "ویتنام" to "VN",
        "australia" to "AU", "sydney" to "AU", "استرالیا" to "AU",
        "new zealand" to "NZ",
        "south africa" to "ZA", "johannesburg" to "ZA",
        "egypt" to "EG", "cairo" to "EG", "مصر" to "EG",
        "nigeria" to "NG",
        "argentina" to "AR", "buenos aires" to "AR",
        "mexico" to "MX",
        "greece" to "GR", "athens" to "GR", "یونان" to "GR",
        "czech" to "CZ", "prague" to "CZ",
        "romania" to "RO", "bucharest" to "RO",
        "hungary" to "HU", "budapest" to "HU",
        "ukraine" to "UA", "kyiv" to "UA",
        "ireland" to "IE", "dublin" to "IE",
        "denmark" to "DK", "copenhagen" to "DK",
        "norway" to "NO", "oslo" to "NO", "نروژ" to "NO",
        "philippines" to "PH", "manila" to "PH",
        "pakistan" to "PK",
        "israel" to "IL", "tel aviv" to "IL",
        "qatar" to "QA", "doha" to "QA",
        "saudi" to "SA",
        "georgia" to "GE", "tbilisi" to "GE",
        "kazakhstan" to "KZ",
        "armenia" to "AM", "yerevan" to "AM",
        "estonia" to "EE", "tallinn" to "EE",
        "latvia" to "LV", "riga" to "LV",
        "lithuania" to "LT", "vilnius" to "LT",
        "bulgaria" to "BG", "sofia" to "BG",
        "serbia" to "RS", "belgrade" to "RS",
        "croatia" to "HR", "zagreb" to "HR",
    )
}
