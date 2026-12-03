package org.standalones.concat.spike

import java.net.URI

/** Extract a valid HTTPS CapCut URL from a browser intent or share-sheet message. */
internal fun parseCapCutShare(text: String?): String? {
    if (text.isNullOrBlank() || text.length > 16_384) return null
    return Regex("https://[^\\s<>\"']+", RegexOption.IGNORE_CASE).findAll(text).firstNotNullOfOrNull { match ->
        val value = match.value.trimEnd('.', ',', ')', ']', '}', '!', ';')
        val uri = runCatching { URI(value) }.getOrNull() ?: return@firstNotNullOfOrNull null
        val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return@firstNotNullOfOrNull null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443) || (host != "capcut.com" && !host.endsWith(".capcut.com"))) {
            null
        } else uri.toASCIIString()
    }
}
