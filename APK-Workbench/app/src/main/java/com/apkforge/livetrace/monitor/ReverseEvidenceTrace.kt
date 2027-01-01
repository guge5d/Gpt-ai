package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Builds a conservative, query-driven evidence neighborhood. Edges describe evidence relations, not causation. */
object ReverseEvidenceTrace {
    data class Node(val eventId: String, val category: String, val packageName: String?, val timestamp: Long, val title: String, val source: String, val relation: String)
    data class Edge(val fromEventId: String, val toEventId: String, val relation: String, val strength: String, val explanation: String)
    data class StaticMatch(val eventId: String, val kind: String, val subject: String, val confidence: String, val note: String)
    data class Result(val query: String, val seedEventIds: List<String>, val nodes: List<Node>, val edges: List<Edge>, val staticMatches: List<StaticMatch>, val truncated: Boolean, val limitations: List<String>)

    fun trace(
        events: List<RuntimeEvent>,
        query: String,
        correlation: StaticReportAnalyzer.Correlation? = null,
        windowMs: Long = 5_000L,
        maxNodes: Int = 300
    ): Result {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return Result(query, emptyList(), emptyList(), emptyList(), emptyList(), false, listOf("请输入事件 ID、包名、PID、域名、组件名或事件关键词。"))
        val ordered = events.sortedWith(compareBy<RuntimeEvent> { it.timestamp }.thenBy { it.id })
        fun haystack(e: RuntimeEvent) = listOfNotNull(e.id, e.category, e.packageName, e.title, e.detail, e.processId?.toString(), e.processName).joinToString(" ").lowercase(Locale.ROOT)
        val seeds = ordered.filter { haystack(it).contains(q) }.take(20)
        if (seeds.isEmpty()) return Result(query, emptyList(), emptyList(), emptyList(), emptyList(), false, listOf("当前事件集中没有找到匹配项；这不表示目标行为没有发生。"))

        val selected = linkedMapOf<String, Pair<RuntimeEvent, String>>()
        val edges = linkedMapOf<String, Edge>()
        var truncated = false
        fun addNode(e: RuntimeEvent, relation: String) {
            if (selected.containsKey(e.id)) return
            if (selected.size < maxNodes) selected[e.id] = e to relation else truncated = true
        }
        fun addEdge(a: RuntimeEvent, b: RuntimeEvent, relation: String, strength: String, explanation: String) {
            if (a.id == b.id) return
            addNode(a, if (seeds.any { it.id == a.id }) "seed" else relation)
            addNode(b, relation)
            if (selected.containsKey(a.id) && selected.containsKey(b.id)) {
                val key = listOf(a.id, b.id, relation).joinToString("|")
                edges.putIfAbsent(key, Edge(a.id, b.id, relation, strength, explanation))
            }
        }
        val staticByEvent = correlation?.links.orEmpty().filter { it.runtimeEventId != null }.groupBy { it.runtimeEventId!! }
        val staticMatches = mutableListOf<StaticMatch>()
        val seedIds = seeds.map { it.id }.toSet()
        seeds.forEach { seed ->
            addNode(seed, "seed")
            // Explicit same-PID relations only; PID must come from parsed target lifecycle fields.
            if (seed.processId != null && seed.processId > 0) ordered.filter { it.id != seed.id && it.processId == seed.processId }.forEach { other ->
                addEdge(seed, other, "same_explicit_pid", "strong_identity", "两条事件携带相同的明确目标 PID；仍需考虑 PID 复用及时间范围。")
            }
            if (!seed.packageName.isNullOrBlank()) ordered.filter { it.id != seed.id && it.packageName == seed.packageName }.forEach { other ->
                addEdge(seed, other, "same_package", "package_context", "包名相同，只能建立包级上下文，不能证明同一进程或调用关系。")
            }
            val seedDomain = domainIn(seed.detail)
            if (seedDomain != null) ordered.filter { it.id != seed.id && domainIn(it.detail) == seedDomain }.forEach { other ->
                addEdge(seed, other, "same_domain_observed", "content_match", "事件文本中出现相同域名；域名相同不证明同一应用发起。")
            }
            ordered.filter { it.id != seed.id && kotlin.math.abs(it.timestamp - seed.timestamp) <= windowMs }.forEach { other ->
                addEdge(seed, other, "temporal_proximity", "weak_temporal", "仅在设定时间窗口内相邻；不构成因果或调用链。")
            }
            staticByEvent[seed.id].orEmpty().forEach { link ->
                staticMatches += StaticMatch(seed.id, link.kind, link.subject, link.confidence, link.note)
            }
        }
        val nodes = selected.values.map { (e, relation) -> Node(e.id, e.category, e.packageName, e.timestamp, e.title, e.source, relation) }
            .sortedWith(compareBy<Node> { it.timestamp }.thenBy { it.eventId })
        return Result(query, seedIds.toList(), nodes, edges.values.toList(), staticMatches.distinct(), truncated, listOf(
            "同 PID 仅表示明确字段相同；PID 可能复用，且 PCAP/NetworkStats 不会被推断映射到 PID。",
            "同包名只建立包级上下文，不证明同一进程、组件或方法调用。",
            "相同域名和时间邻近均不证明请求归属或因果关系。",
            "静态报告匹配沿用原关联器的限制；未出现的记录可能受采集范围和日志完整性影响。"
        ))
    }

    private fun domainIn(text: String): String? = Regex("(?i)(?:[a-z0-9-]+\\.)+[a-z]{2,}").find(text)?.value?.lowercase(Locale.ROOT)?.trimEnd('.')

    fun toJson(result: Result): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.reverse-evidence-trace.v1")
        put("generatedAt", System.currentTimeMillis()); put("query", result.query)
        put("seedEventIds", JSONArray(result.seedEventIds)); put("nodeCount", result.nodes.size); put("edgeCount", result.edges.size); put("truncated", result.truncated)
        put("nodes", JSONArray().apply { result.nodes.forEach { n -> put(JSONObject().apply {
            put("eventId", n.eventId); put("category", n.category); put("packageName", n.packageName ?: JSONObject.NULL)
            put("timestamp", n.timestamp); put("title", n.title); put("source", n.source); put("relationToSeed", n.relation)
        }) } })
        put("edges", JSONArray().apply { result.edges.forEach { e -> put(JSONObject().apply {
            put("fromEventId", e.fromEventId); put("toEventId", e.toEventId); put("relation", e.relation)
            put("strength", e.strength); put("explanation", e.explanation)
        }) } })
        put("staticMatches", JSONArray().apply { result.staticMatches.forEach { m -> put(JSONObject().apply {
            put("eventId", m.eventId); put("kind", m.kind); put("subject", m.subject); put("confidence", m.confidence); put("note", m.note)
        }) } })
        put("limitations", JSONArray(result.limitations))
    }
}
