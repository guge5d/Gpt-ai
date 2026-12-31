package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory

enum class EvidenceMatchKind { NETWORK_HOST, NATIVE_LIBRARY, FILE_PATH }
data class EvidenceMatch(val indicator: String, val kind: EvidenceMatchKind, val event: RuntimeEvent)

/** Conservative correlation: only direct observed events create a match. */
object StaticRuntimeCorrelator {
    fun correlate(indicators: Collection<String>, events: Collection<RuntimeEvent>): List<EvidenceMatch> = buildList {
        indicators.forEach { raw ->
            val host = normalizeHost(raw)
            val path = normalizePath(raw)
            events.forEach { event ->
                val values = buildList { event.subject?.let(::add); event.attributes.values.forEach(::add) }
                val kind = when {
                    host != null && event.category in setOf(RuntimeEventCategory.NETWORK, RuntimeEventCategory.DNS) &&
                        values.any { candidate -> normalizeHost(candidate)?.let { it == host || it.endsWith(".$host") } == true } -> EvidenceMatchKind.NETWORK_HOST
                    event.category == RuntimeEventCategory.NATIVE_LIBRARY &&
                        values.any { candidate -> basename(candidate) == basename(raw) } -> EvidenceMatchKind.NATIVE_LIBRARY
                    path != null && event.category == RuntimeEventCategory.FILE &&
                        values.any { candidate -> normalizePath(candidate) == path } -> EvidenceMatchKind.FILE_PATH
                    else -> null
                }
                if (kind != null) add(EvidenceMatch(raw, kind, event))
            }
        }
    }.distinctBy { Triple(it.indicator.lowercase(), it.kind, it.event.id) }

    private fun normalizeHost(raw: String): String? {
        val withoutScheme = raw.trim().lowercase().removePrefix("https://").removePrefix("http://")
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return authority.trimEnd('.').takeIf { it.isNotBlank() }
    }

    private fun normalizePath(raw: String): String? = raw.trim().lowercase().replace("\\\\", "/")
        .takeIf { it.startsWith("/") && it.length > 1 }

    private fun basename(raw: String): String = raw.trim().lowercase().replace("\\\\", "/").substringAfterLast('/')
}
