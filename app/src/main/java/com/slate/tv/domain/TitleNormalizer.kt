package com.slate.tv.domain

import java.text.Normalizer
import java.util.Locale

data class NormalizedTitleInfo(
    val rawTitle: String,
    val cleanTitle: String,
    val normalizedTitle: String,
    val year: Int?,
    val qualityLabel: String,
    val isCam: Boolean,
    val languageTag: String,
)

object TitleNormalizer {

    private val KNOWN_LANGUAGE_MAP = mapOf(
        "EN" to "EN",
        "ENG" to "EN",
        "ENGLISH" to "EN",
        "US" to "EN",
        "UK" to "EN",
        "MULTI" to "MULTI",
        "MULTISUB" to "MULTI",
        "FR" to "FR",
        "FRE" to "FR",
        "FRENCH" to "FR",
        "VF" to "FR",
        "VFF" to "FR",
        "TRUEFRENCH" to "FR",
        "VOSTFR" to "VOSTFR",
        "ES" to "ES",
        "ESP" to "ES",
        "SPA" to "ES",
        "SPANISH" to "ES",
        "CASTELLANO" to "ES",
        "LAT" to "LAT",
        "LATINO" to "LAT",
        "DE" to "DE",
        "GER" to "DE",
        "GERMAN" to "DE",
        "IT" to "IT",
        "ITA" to "IT",
        "ITALIAN" to "IT",
        "PT" to "PT",
        "POR" to "PT",
        "PORTUGUESE" to "PT",
        "BR" to "PT",
        "AR" to "AR",
        "ARA" to "AR",
        "ARABIC" to "AR",
        "TR" to "TR",
        "TUR" to "TR",
        "TURKISH" to "TR",
        "PL" to "PL",
        "POL" to "PL",
        "NL" to "NL",
        "RU" to "RU",
        "RUS" to "RU",
        "HI" to "HI",
        "HIN" to "HI",
        "HINDI" to "HI",
        "SUB" to "SUB",
        "DUB" to "DUB",
    )

    // Matches leading provider/country/network tags like "EN - ", "US | ", "UK: ", "4K - ", "NF - ", "[EN] ", "(US) ", "|FR| "
    private val LEADING_BRACKET_PREFIX = Regex(
        """^\s*(?:\[([^\]]{1,16})\]|\(([^)]{1,16})\)|\|([^|]{1,16})\|)\s*[-:|/»]*\s*""",
    )
    private val LEADING_CODE_PREFIX = Regex(
        """^\s*(?:(4K|UHD|FHD|HD|SD|NF|NETFLIX|AMZ|PRIME|DSNP|DISNEY|HBO|MAX|ATV\+?|HULU|PEACOCK|PARAMOUNT|VIP|TOP|NEW|MULTI|VOSTFR|CAM)|(EN|ENG|US|UK|FR|FRE|ES|ESP|SPA|LAT|DE|GER|IT|ITA|PT|POR|AR|ARA|TR|TUR|PL|POL|NL|RU|RUS|HI|HIN|CA|AU|BR|MX|SE|NO|DK|FI))\s*(?:\||:|»|/|\s-\s|-)\s*""",
    )

    private val CAM_WORD_REGEX = Regex(
        """\b(HD-?CAM|CAM-?RIP|HQ-?CAM|CAM|HD-?TS|TELESYNC|TELECINE|DVD-?SCR|SCREENER|SCR|WORKPRINT|R5)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CAM_UPPER_SHORT_REGEX = Regex("""(?:\b|[\[(])(TS|TC)(?:\b|[\])])""")

    private val QUALITY_4K_HDR_REGEX = Regex(
        """\b(4K|UHD|2160P)\s*[-_/]?\s*(HDR10\+?|HDR|DV|DOLBY\s*VISION)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val QUALITY_4K_REGEX = Regex("""\b(4K|UHD|2160P)\b""", RegexOption.IGNORE_CASE)
    private val QUALITY_1080_REGEX = Regex("""\b(1080P|FHD|FULL\s*HD|BLURAY|BLU-RAY|BDRIP|BRRIP|REMUX)\b""", RegexOption.IGNORE_CASE)
    private val QUALITY_720_REGEX = Regex("""\b(720P|HDTV|WEBRIP|WEB-DL|WEBDL)\b""", RegexOption.IGNORE_CASE)
    private val QUALITY_SD_REGEX = Regex("""\b(480P|360P|SD|SDTV|DVDRIP)\b""", RegexOption.IGNORE_CASE)
    private val QUALITY_GENERIC_HD_REGEX = Regex("""\bHD\b""")

    private val PAREN_YEAR_REGEX = Regex("""[\[(]\s*(19[2-9]\d|20[0-3]\d)\s*[\])]""")
    private val TRAILING_BARE_YEAR_REGEX = Regex("""(?:^|[\s._-])(19[2-9]\d|20[0-3]\d)\s*$""")

    private val BRACKET_TAG_REGEX = Regex("""[\[(]([^\])]{1,24})[\])]""")
    private val TRAILING_JUNK_TOKENS = Regex(
        """\b(4K|UHD|2160P|1080P|720P|480P|360P|FHD|FULL\s*HD|HDR10\+?|HDR|DV|DOLBY\s*VISION|BLURAY|BLU-RAY|BDRIP|BRRIP|REMUX|WEBRIP|WEB-DL|WEBDL|HDTV|DVDRIP|SDTV|SD|X264|X265|H264|H265|HEVC|AAC|AC3|DTS|ATMOS|10BIT|MULTI|MULTISUB|VOSTFR|SUBBED|DUBBED|EXTENDED|UNRATED|DIRECTORS\s*CUT|THEATRICAL|REMASTERED|PROPER|REPACK|HD-?CAM|CAM-?RIP|HQ-?CAM|CAM|HD-?TS|TELESYNC|TELECINE|DVD-?SCR|SCREENER|SCR|WORKPRINT)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_UPPER_TAG_REGEX = Regex("""\s+(TS|TC|EN|ENG|FR|FRE|ES|ESP|DE|IT|PT|AR|TR|PL|NL|RU|HI)\s*$""")

    private val PART_WORD_REGEX = Regex(
        """\b(part|chapter)\s+(one|two|three|four|five|six|seven|eight|nine|ten)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val ROMAN_NUMERAL_REGEX = Regex("""\b(ii|iii|iv|vi|vii|viii|ix)\b""", RegexOption.IGNORE_CASE)
    private val COMBINING_MARKS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val APOSTROPHE_REGEX = Regex("""['’`]""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
    private val LEADING_ARTICLE_REGEX = Regex("""^(?:the|a|an)\s+(?=\S)""")

    private val PART_NUMBER_MAP = mapOf(
        "one" to "1",
        "two" to "2",
        "three" to "3",
        "four" to "4",
        "five" to "5",
        "six" to "6",
        "seven" to "7",
        "eight" to "8",
        "nine" to "9",
        "ten" to "10",
    )

    private val ROMAN_MAP = mapOf(
        "ii" to "2",
        "iii" to "3",
        "iv" to "4",
        "vi" to "6",
        "vii" to "7",
        "viii" to "8",
        "ix" to "9",
    )

    fun parse(rawTitle: String): NormalizedTitleInfo {
        var working = rawTitle.trim()
        if (working.isEmpty()) {
            return NormalizedTitleInfo(
                rawTitle = rawTitle,
                cleanTitle = "",
                normalizedTitle = "",
                year = null,
                qualityLabel = "HD",
                isCam = false,
                languageTag = "",
            )
        }

        var detectedLanguage = ""
        // 1. Strip one or more leading provider/country/quality prefixes
        for (i in 0 until 3) {
            val bracketMatch = LEADING_BRACKET_PREFIX.find(working)
            if (bracketMatch != null) {
                val token = (bracketMatch.groupValues[1].ifEmpty {
                    bracketMatch.groupValues[2].ifEmpty { bracketMatch.groupValues[3] }
                }).trim().uppercase(Locale.US)
                if (detectedLanguage.isEmpty()) {
                    detectedLanguage = mapLanguageToken(token)
                }
                working = working.substring(bracketMatch.range.last + 1).trimStart()
                continue
            }
            val codeMatch = LEADING_CODE_PREFIX.find(working)
            if (codeMatch != null) {
                val rawPrefix = codeMatch.groupValues[1].ifEmpty { codeMatch.groupValues[2] }.trim()
                val token = rawPrefix.uppercase(Locale.US)
                // Avoid stripping lowercase/titlecase "It:" or "Us:" when colon-separated
                val separator = codeMatch.value.trimEnd().lastOrNull()
                if (separator == ':' && token in setOf("IT", "US", "IN") && rawPrefix != token) {
                    break
                }
                if (detectedLanguage.isEmpty()) {
                    detectedLanguage = mapLanguageToken(token)
                }
                working = working.substring(codeMatch.range.last + 1).trimStart()
                continue
            }
            break
        }

        // 2. Detect CAM & quality flags before stripping tags
        val isCam = CAM_WORD_REGEX.containsMatchIn(working) || CAM_UPPER_SHORT_REGEX.containsMatchIn(working)
        val rawQuality = when {
            isCam -> "CAM"
            QUALITY_4K_HDR_REGEX.containsMatchIn(working) -> "4K HDR"
            QUALITY_4K_REGEX.containsMatchIn(working) -> "4K"
            QUALITY_1080_REGEX.containsMatchIn(working) -> "1080p"
            QUALITY_720_REGEX.containsMatchIn(working) -> "720p"
            QUALITY_SD_REGEX.containsMatchIn(working) -> "SD"
            QUALITY_GENERIC_HD_REGEX.containsMatchIn(working) -> "720p"
            else -> "HD"
        }

        // 3. Extract language tags inside brackets or trailing tokens if not already found
        BRACKET_TAG_REGEX.findAll(working).forEach { match ->
            val inner = match.groupValues[1].trim()
            if (detectedLanguage.isEmpty()) {
                val tokens = inner.split(' ', '/', ',', '-', '|')
                for (t in tokens) {
                    val mapped = mapLanguageToken(t.trim().uppercase(Locale.US))
                    if (mapped.isNotEmpty()) {
                        detectedLanguage = mapped
                        break
                    }
                }
            }
        }
        if (detectedLanguage.isEmpty()) {
            val upperTokens = working.uppercase(Locale.US).split(Regex("""[\s\[\]()|/_-]+"""))
            for (t in upperTokens) {
                if (t in setOf("MULTI", "MULTISUB", "VOSTFR")) {
                    detectedLanguage = mapLanguageToken(t)
                    break
                }
            }
        }

        // 4. Extract release year (rightmost parenthesized/bracketed year first, then trailing bare year)
        var extractedYear: Int? = null
        val parenYears = PAREN_YEAR_REGEX.findAll(working).toList()
        if (parenYears.isNotEmpty()) {
            val lastYearMatch = parenYears.last()
            extractedYear = lastYearMatch.groupValues[1].toIntOrNull()
            working = (working.substring(0, lastYearMatch.range.first) + " " + working.substring(lastYearMatch.range.last + 1)).trim()
        }

        // 5. Strip bracketed metadata tags like [4K HDR], [MULTI], (CAM), (DUB)
        working = BRACKET_TAG_REGEX.replace(working) { match ->
            val content = match.groupValues[1].trim()
            val isMeta = TRAILING_JUNK_TOKENS.containsMatchIn(content) ||
                CAM_WORD_REGEX.containsMatchIn(content) ||
                CAM_UPPER_SHORT_REGEX.containsMatchIn("[$content]") ||
                content.split(' ', '/', ',', '-').any { mapLanguageToken(it.trim().uppercase(Locale.US)).isNotEmpty() }
            if (isMeta) " " else match.value
        }

        // 6. Strip trailing technical / release / language tags
        working = TRAILING_JUNK_TOKENS.replace(working, " ")
        working = CAM_UPPER_SHORT_REGEX.replace(working, " ")
        working = TRAILING_UPPER_TAG_REGEX.replace(working, " ")
        working = working.replace(Regex("""\s+[-|:]\s*$"""), "").trim()

        // 7. If no parenthesized year was extracted, check trailing bare year if words remain before it
        if (extractedYear == null) {
            val bareYearMatch = TRAILING_BARE_YEAR_REGEX.find(working)
            if (bareYearMatch != null) {
                val candidateYear = bareYearMatch.groupValues[1].toIntOrNull()
                val remainder = working.substring(0, bareYearMatch.range.first).trim()
                if (candidateYear != null && remainder.isNotEmpty()) {
                    extractedYear = candidateYear
                    working = remainder
                }
            }
        }

        val cleanTitle = working
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', ':', '|', '.', '_')

        val normalizedTitle = normalizeTitle(cleanTitle.ifEmpty { rawTitle })

        return NormalizedTitleInfo(
            rawTitle = rawTitle,
            cleanTitle = cleanTitle.ifEmpty { rawTitle.trim() },
            normalizedTitle = normalizedTitle,
            year = extractedYear,
            qualityLabel = rawQuality,
            isCam = isCam,
            languageTag = detectedLanguage,
        )
    }

    /**
     * Produces a canonical lowercase ASCII alphanumeric match key aligned with `build_snapshot.py`.
     */
    private val EPISODE_PREFIX_REGEX = Regex("""^.*?\bS\d{1,2}\s*E\d{1,4}\b\s*[-–—:·|]?\s*""", RegexOption.IGNORE_CASE)

    /** "Show Name - S04E01 - Truth" -> "Truth"; falls back to "Episode N" when nothing is left. */
    fun cleanEpisodeTitle(rawTitle: String, episodeNumber: Int): String {
        val stripped = rawTitle.replace(EPISODE_PREFIX_REGEX, "").trim()
        return stripped.ifEmpty { if (episodeNumber > 0) "Episode $episodeNumber" else rawTitle.trim() }
    }

    fun normalizeTitle(title: String): String {
        if (title.isBlank()) return ""
        val decomposed = Normalizer.normalize(title, Normalizer.Form.NFKD)
        var text = COMBINING_MARKS_REGEX.replace(decomposed, "")
        text = text.replace("&", " and ")
        text = APOSTROPHE_REGEX.replace(text, "")
        text = PART_WORD_REGEX.replace(text) { m ->
            val kind = m.groupValues[1].lowercase(Locale.US)
            val num = PART_NUMBER_MAP[m.groupValues[2].lowercase(Locale.US)] ?: m.groupValues[2]
            "$kind $num"
        }
        text = ROMAN_NUMERAL_REGEX.replace(text) { m ->
            ROMAN_MAP[m.groupValues[1].lowercase(Locale.US)] ?: m.groupValues[1]
        }
        text = text.lowercase(Locale.US)
        text = NON_ALNUM_REGEX.replace(text, " ").trim()
        text = LEADING_ARTICLE_REGEX.replace(text, "")
        return text
    }

    private fun mapLanguageToken(token: String): String {
        return KNOWN_LANGUAGE_MAP[token.uppercase(Locale.US)] ?: ""
    }
}
