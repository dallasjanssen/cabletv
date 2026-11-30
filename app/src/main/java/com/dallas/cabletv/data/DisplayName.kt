package com.dallas.cabletv.data

/**
 * The one rule for showing a provider's name. Channel names, movie and show titles, category and
 * group names, row headings, search results, the hero, the banner and the OK bar all use it.
 *
 * It removes a leading country or service code ("US| ", "UK| ", "EN - ", "4K-A+ - ", "NF - ") and
 * quality or format words anywhere in the name ("HD", "FHD", "UHD", "4K", "SD", "RAW", "HEVC", "HDR",
 * "3840P", "60fps", "Dolby VISION"). A combined tag such as "HD/RAW" goes too. Spacing is tidied.
 * If nothing would be left, the trimmed input is returned unchanged.
 *
 * Settings' extra prefixes and suffixes are applied on top of this for channel names only, see [tidyChannelName].
 */
fun cleanDisplayName(raw: String): String {
    var s = raw.trim().replace(Regex("\\s+"), " ")
    var guard = 0
    while (guard++ < 3) {
        val next = leadingCode.replace(s, "")
        if (next == s) break
        s = next
    }
    val tokens = s.split(' ').filter { it.isNotEmpty() }
    val kept = mutableListOf<String>()
    var i = 0
    while (i < tokens.size) {
        val core = tokens[i].trim(*EDGE)
        val after = tokens.getOrNull(i + 1)?.trim(*EDGE)
        if (core.equals("Dolby", ignoreCase = true) && after != null && (after.equals("vision", true) || after.equals("atmos", true))) {
            i += 2
            continue
        }
        if (isTagWord(core) || (core.contains('/') && core.split('/').filter { it.isNotEmpty() }.let { it.isNotEmpty() && it.all(::isTagWord) })) {
            i++
            continue
        }
        kept += tokens[i]
        i++
    }
    val out = kept.joinToString(" ").trimStart(*SEPARATORS).trimEnd(*SEPARATORS).trim()
    return out.ifEmpty { raw.trim() }
}

/** A prefix such as "US| ", "UK| ", "EN - ", "4K-A+ - " or "NF - ", at the start of a name. */
private val leadingCode = Regex("^(?:[A-Za-z]{2}\\s*\\|\\s*|[A-Z]{2}\\s*[:\\-]\\s*|[A-Z0-9+]{2,6}(?:-[A-Z0-9+]{1,6})?\\s+-\\s+)")

private val ignoreCaseTag = Regex("(?i)4K|8K|UHD|FHD|HD|HDR|HEVC|H\\.?26[45]|\\d{3,4}P|\\d{2,3}FPS")
private val exactTag = setOf("SD", "RAW")

private fun isTagWord(word: String): Boolean =
    word.isNotEmpty() && (word in exactTag || ignoreCaseTag.matches(word))

private val EDGE = charArrayOf(' ', '[', ']', '(', ')', '{', '}', '|', '/', ',', '·', '•', ':')
private val SEPARATORS = charArrayOf(' ', '|', '/', ',', '·', '•', ':', '-')
