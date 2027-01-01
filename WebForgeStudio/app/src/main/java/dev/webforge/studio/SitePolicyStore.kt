package dev.webforge.studio

import android.content.Context
import android.net.Uri
import java.util.Locale
import java.net.IDN
import org.json.JSONObject

data class SitePolicy(
    val javaScriptEnabled: Boolean = true,
    val cssEnabled: Boolean = true,
    val imagesEnabled: Boolean = true,
    val thirdPartyResourcesEnabled: Boolean = true,
    val popupsEnabled: Boolean = false,
    val domStorageEnabled: Boolean = true,
    val thirdPartyCookiesEnabled: Boolean = false,
    val mediaPlaybackRequiresUserGesture: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject()
        .put("javascript", javaScriptEnabled)
        .put("css", cssEnabled)
        .put("images", imagesEnabled)
        .put("thirdPartyResources", thirdPartyResourcesEnabled)
        .put("popups", popupsEnabled)
        .put("domStorage", domStorageEnabled)
        .put("thirdPartyCookies", thirdPartyCookiesEnabled)
        .put("mediaRequiresGesture", mediaPlaybackRequiresUserGesture)

    companion object {
        fun fromJson(json: JSONObject) = SitePolicy(
            javaScriptEnabled = json.optBoolean("javascript", true),
            cssEnabled = json.optBoolean("css", true),
            imagesEnabled = json.optBoolean("images", true),
            thirdPartyResourcesEnabled = json.optBoolean("thirdPartyResources", true),
            popupsEnabled = json.optBoolean("popups", false),
            domStorageEnabled = json.optBoolean("domStorage", true),
            thirdPartyCookiesEnabled = json.optBoolean("thirdPartyCookies", false),
            mediaPlaybackRequiresUserGesture = json.optBoolean("mediaRequiresGesture", true)
        )
    }
}

object SiteOrigin {
    fun fromUrl(raw: String?): String? = runCatching {
        val uri = Uri.parse(raw ?: return null)
        normalize(uri.scheme, uri.host, uri.port)
    }.getOrNull()

    internal fun normalize(schemeRaw: String?, hostRaw: String?, port: Int): String? {
        val scheme = schemeRaw?.lowercase(Locale.ROOT) ?: return null
        val rawHost = hostRaw?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = if (rawHost.contains(":")) rawHost else IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        val hostPart = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443) || port == -1
        return "$scheme://$hostPart" + if (defaultPort) "" else ":$port"
    }
}

class SitePolicyStore(context: Context) {
    private val prefs = context.getSharedPreferences("webforge_site_policies", Context.MODE_PRIVATE)

    fun get(url: String?): SitePolicy {
        val origin = SiteOrigin.fromUrl(url) ?: return SitePolicy()
        val raw = prefs.getString(key(origin), null) ?: return SitePolicy()
        return runCatching { SitePolicy.fromJson(JSONObject(raw)) }.getOrDefault(SitePolicy())
    }

    fun put(url: String?, policy: SitePolicy): Boolean {
        val origin = SiteOrigin.fromUrl(url) ?: return false
        prefs.edit().putString(key(origin), policy.toJson().toString()).apply()
        return true
    }

    fun all(): Map<String, SitePolicy> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith("site_") || value !is String) null
        else runCatching { key.removePrefix("site_") to SitePolicy.fromJson(JSONObject(value)) }.getOrNull()
    }.toMap()

    private fun key(origin: String) = "site_$origin"
}
