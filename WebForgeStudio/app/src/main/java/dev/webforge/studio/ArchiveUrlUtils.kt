package dev.webforge.studio

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/** Pure URL helpers shared by the archive engine and its unit tests. */
internal object ArchiveUrlUtils {
    fun canonicalHttpUrl(value: String, baseUrl: String? = null): String? = runCatching {
        val raw = value.trim().trim('"', '\'')
        if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("data:", true) ||
            raw.startsWith("blob:", true) || raw.startsWith("javascript:", true) ||
            raw.startsWith("mailto:", true) || raw.startsWith("tel:", true)) return null

        val candidate = URI(raw)
        val resolved = if (candidate.isAbsolute) candidate else {
            val base = baseUrl?.let(::URI) ?: return null
            base.resolve(candidate)
        }.normalize()
        val scheme = resolved.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = resolved.host?.lowercase() ?: return null
        if (resolved.rawUserInfo != null || host.isBlank()) return null
        val port = when {
            scheme == "http" && resolved.port == 80 -> -1
            scheme == "https" && resolved.port == 443 -> -1
            else -> resolved.port
        }
        val authorityHost = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
        val authority = authorityHost + if (port >= 0) ":$port" else ""
        val path = resolved.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        buildString {
            append(scheme).append("://").append(authority).append(path)
            resolved.rawQuery?.let { append('?').append(it) }
        }
    }.getOrNull()

    /** Reject loopback, private, link-local, multicast and local-name targets (including DNS results). */
    fun isPublicInternetUrl(value: String): Boolean {
        val canonical = canonicalHttpUrl(value) ?: return false
        val host = runCatching { URI(canonical).host }.getOrNull()?.lowercase() ?: return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan")) return false
        return runCatching {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.all(::isPublicAddress)
        }.getOrDefault(false)
    }

    fun sameOrigin(first: String, second: String): Boolean = runCatching {
        val a = URI(canonicalHttpUrl(first) ?: return false)
        val b = URI(canonicalHttpUrl(second) ?: return false)
        a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && effectivePort(a) == effectivePort(b)
    }.getOrDefault(false)

    fun resolve(value: String, baseUrl: String): String? = canonicalHttpUrl(value, baseUrl)

    /** Apply the browser's strict-origin-when-cross-origin referrer policy to archive requests. */
    fun archiveReferer(pageUrl: String, requestUrl: String): String? = runCatching {
        val sourceText = canonicalHttpUrl(pageUrl) ?: return null
        val targetText = canonicalHttpUrl(requestUrl) ?: return null
        val source = URI(sourceText)
        val target = URI(targetText)
        if (source.scheme.equals("https", true) && target.scheme.equals("http", true)) return null
        if (sameOrigin(sourceText, targetText)) return sourceText
        URI(source.scheme, null, source.host, source.port, "/", null, null).toASCIIString()
    }.getOrNull()

    /** srcset tokenizer that keeps URL commas unless they terminate a candidate. */
    data class SrcsetCandidate(val url: String, val descriptor: String)

    fun parseSrcsetEntries(value: String): List<SrcsetCandidate> {
        val result = mutableListOf<SrcsetCandidate>()
        var i = 0
        while (i < value.length) {
            while (i < value.length && (value[i].isWhitespace() || value[i] == ',')) i++
            if (i >= value.length) break
            val start = i
            while (i < value.length && !value[i].isWhitespace()) i++
            var token = value.substring(start, i)
            val endedWithComma = token.endsWith(',')
            token = token.trimEnd(',')
            if (token.isNotBlank()) {
                var descriptor = ""
                if (!endedWithComma) {
                    val descriptorStart = i
                    while (i < value.length && value[i] != ',') i++
                    descriptor = value.substring(descriptorStart, i).trim()
                }
                result += SrcsetCandidate(token, descriptor)
            }
            if (i < value.length && value[i] == ',') i++
        }
        return result
    }

    fun parseSrcset(value: String): List<String> = parseSrcsetEntries(value).map { it.url }

    private fun effectivePort(uri: URI): Int = when {
        uri.port >= 0 -> uri.port
        uri.scheme.equals("https", true) -> 443
        else -> 80
    }

    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        if (address is Inet4Address) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            return when {
                a == 0 || a == 10 || a == 127 || a >= 224 -> false
                a == 100 && b in 64..127 -> false // Shared address space
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && b == 168 -> false
                a == 192 && b == 0 -> false
                a == 192 && b == 0x02 -> false // Documentation network
                a == 192 && b == 88 -> false // Deprecated relay network
                a == 198 && b in 18..19 -> false // Benchmark networks
                a == 198 && b == 51 -> false // Documentation network
                a == 203 && b == 0 && (bytes[2].toInt() and 0xff) == 113 -> false // Documentation network
                else -> true
            }
        }
        if (address is Inet6Address) {
            val first = bytes[0].toInt() and 0xff
            // Unique-local fc00::/7 and deprecated site-local fec0::/10.
            if ((first and 0xfe) == 0xfc || (first == 0xfe && ((bytes[1].toInt() and 0xff) and 0xc0) == 0xc0)) return false
            if (first == 0x20 && (bytes[1].toInt() and 0xff) == 0x01 &&
                (bytes[2].toInt() and 0xff) == 0x0d && (bytes[3].toInt() and 0xff) == 0xb8) return false // Documentation range
        }
        return true
    }
}
