package dev.apkworkbench.core

/** One piece of project data that any tool can reuse. */
data class DataItem(val title: String, val count: Int, val text: String)

object Share {
    /** Clipboard transfers go through a ~1 MB binder buffer, so long text is copied in parts. */
    const val CLIP_LIMIT = 200_000

    /** Splits at line breaks where possible; joining the parts gives back the input. */
    fun parts(text: String, limit: Int = CLIP_LIMIT): List<String> {
        require(limit >= 2)
        val out = ArrayList<String>()
        var start = 0
        while (text.length - start > limit) {
            var end = text.lastIndexOf('\n', start + limit - 1) + 1
            if (end <= start) {
                end = start + limit
                if (text[end - 1].isHighSurrogate()) end--
            }
            out.add(text.substring(start, end))
            start = end
        }
        out.add(text.substring(start))
        return out
    }

    fun items(a: Analysis, evidence: List<Evidence>, notes: String): List<DataItem> {
        fun item(title: String, rows: List<String>) = DataItem(title, rows.size, rows.joinToString("\n"))
        fun from(title: String, prefix: String) = item(title, evidence.filter { it.source.startsWith(prefix) }.map { "[${it.category}] ${it.title}" })
        return listOf(
            item("网络主机", a.endpoints.map { it.host }),
            item("完整网址", a.endpoints.flatMap { it.urls }.distinct()),
            item("权限", a.permissions.map { "${it.name}  ${it.label}" }),
            item("导出组件", a.components.filter { it.exported }.map { "${it.type} ${it.name}" }),
            item("敏感 API 调用点", a.apiUses.flatMap { u -> u.callers.map { "${u.api} ← $it" } }),
            from("取证事件（LiveTrace）", "livetrace"),
            from("沙箱会话事件", "workbench"),
            from("网页资源与请求", "webforge"),
            item("备注", if (notes.isBlank()) emptyList() else listOf(notes))
        )
    }
}
