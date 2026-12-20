package io.github.jcool_j.pocketil.places

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** Treat imported URLs as data. Only a single, explicit HTTP(S) URL can become an action. */
internal object PlaceWebsite {
    private val bundledLink = Regex(";https?://", RegexOption.IGNORE_CASE)

    fun parse(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.any { it.isWhitespace() || it.isISOControl() || it == '\\' } || bundledLink.containsMatchIn(value)) return null
        return try {
            val url = URI(value).parseServerAuthority()
            val scheme = url.scheme?.lowercase(Locale.ROOT)
            val host = url.host?.trimEnd('.') ?: return null
            if ((scheme != "http" && scheme != "https") || url.rawUserInfo != null ||
                url.rawAuthority.endsWith(':') || '%' in url.rawAuthority ||
                url.port !in -1..65535 || ('.' !in host && ':' !in host)) return null
            scheme + value.substring(value.indexOf(':'))
        } catch (_: URISyntaxException) {
            null
        }
    }
}
