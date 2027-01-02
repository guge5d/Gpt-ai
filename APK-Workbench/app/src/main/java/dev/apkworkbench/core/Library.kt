package dev.apkworkbench.core

/** Answers "which of my analysed apps has this?" */
object Library {
    fun match(a: Analysis, query: String, limit: Int = 4): List<String> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        fun has(s: String) = s.contains(q, ignoreCase = true)
        return buildList {
            if (has(a.packageName) || has(a.name)) add("名称 ${a.packageName.ifEmpty { a.name }}")
            a.endpoints.filter { e -> has(e.host) || e.urls.any(::has) }.forEach { add("联网 ${it.host}") }
            a.permissions.filter { has(it.name) || has(it.label) }.forEach { add("权限 ${it.label}") }
            a.sdks.filter { has(it.name) || has(it.company) }.forEach { add("SDK ${it.name}") }
            Abilities.of(a).filter { has(it.title) }.forEach { add("能力 ${it.title}") }
            a.components.filter { has(it.name) }.forEach { add("组件 ${it.name}") }
        }.take(limit)
    }
}
