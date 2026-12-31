package dev.webforge.studio

import java.net.URI
import java.util.Locale

object GoogleOAuthUrlPolicy {
    private val authorizationHosts = setOf("accounts.google.com", "consent.google.com")

    fun isGoogleAuthorizationUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        return host in authorizationHosts
    }
}
