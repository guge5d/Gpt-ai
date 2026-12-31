package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory

enum class EvidenceMatchKind { NETWORK_HOST, NATIVE_LIBRARY, FILE_PATH }

data class EvidenceMatch(val indicator: String, val kind: EvidenceMatchKind, val event: RuntimeEvent)

/** Conservative correlation: a static indicator is matched only to an observed runtime event. */
object StaticRuntimeCorrelator {
    fun correlate(indicators: Collection<String>, events: Collection<RuntimeEvent>): List<EvidenceMatch> {
        val normalized = indicators.mapNotNull { raw -> normalize(raw)?.let { raw to it } }
        return buildList {
            normalized.forEach { (raw, value) ->
                events.forEach { event ->
                    val matchKind = when {
                        event.category in setOf(RuntimeEventCategory.NETWORK, RuntimeEventCategory.DNS) &&
                            eventValues(event).any { candidate -> hostMatches(value, candidate) } -> EvidenceMatchKind.NETWORK_HOST
                        event.category == RuntimeEventCategory.NATIVE_LIBRARY &&
                            eventValues(event).any { candidate -> basename(value) == basename(candidate) } -> EvidenceMatchKind.NATIVE_LIBRARY
                        event.category == RuntimeEventCategory.FILE &&
                            eventValues(event).any { candidate -> value == normalize(candidate) } -> EvidenceMatchKind.FILE_PATH
                        else -> null
                    }
                    if (matchKind != null) add(EvidenceMatch(raw, matchKind, event))
                }
            }
        }.distinctBy { Triple(it.indicator.lowercase(), it.kind, it.event.id) }
    }

    private fun eventValues(event: RuntimeEvent): List<String> =
        buildList { event.subject?.let(::add); event.attributes.values.forEach(::add) }

    private fun normalize(raw: String): String? {
        val value = raw.trim().lowercase().removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore('?').substringBefore('#').trimEnd('.')
        return value.takeIf { it.isNotBlank() }
    }

    private fun hostMatches(indicator: String, candidate: String): Boolean {
        val host = normalize(candidate) ?: return false
        return host == indicator || host.endsWith(".$indicator")
    }

    private fun basename(value: String): String = value.substringAfterLast('/').substringAfterLast('\\').lowercase()
}
