package com.dallas.cabletv.data

/**
 * What a Settings row may show for an address: the scheme-less host and port only.
 * Logins (user:pass@), paths, and query strings such as ?username=&password= are dropped.
 * The full value stays in the settings and in the edit box; this is display only.
 */
fun displayHost(address: String): String {
    val trimmed = address.trim()
    if (trimmed.isEmpty()) return ""
    val afterScheme = trimmed.substringAfter("://", trimmed)
    val authority = afterScheme
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    return authority.substringAfterLast('@').ifEmpty { "Saved" }
}

/** A login name is never shown. A fixed run of dots says one is saved without giving its length. */
fun maskedLogin(value: String): String = if (value.isEmpty()) "" else "••••••"

/**
 * What a Settings row shows for an address or a comma separated list of them: scheme and host
 * (with the port), nothing else. Logins (user:pass@), path logins such as /live/user/pass/, and
 * query values such as ?username=, ?password= or a token are all dropped. The saved value and
 * the edit box keep the full address; this is display only.
 */
fun maskUrlForDisplay(address: String): String {
    val pieces = address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (pieces.isEmpty()) return ""
    return pieces.joinToString(", ") { piece ->
        val hasScheme = piece.contains("://")
        val scheme = if (hasScheme) piece.substringBefore("://").lowercase() else ""
        val host = displayHost(piece)
        if (scheme.isNotEmpty() && host != "Saved") "$scheme://$host" else host
    }
}
