package com.apkforge.livetrace.data

/** Pure Kotlin, offline HTML report renderer. All externally supplied text is HTML-escaped. */
object HtmlInvestigationReport {
    data class Finding(val level: String, val title: String, val count: Int, val explanation: String, val evidenceIds: List<String>)
    data class Process(val packageName: String, val processName: String, val pid: Int, val start: String, val end: String, val state: String)
    data class Event(val time: String, val category: String, val packageName: String, val title: String, val source: String, val confidence: String)
    data class Data(
        val generatedAt: String,
        val targetPackage: String,
        val eventCount: Int,
        val findingCount: Int,
        val temporalLinkCount: Int,
        val unattributedNetworkCount: Int,
        val findings: List<Finding>,
        val processes: List<Process>,
        val events: List<Event>,
        val limitations: List<String>
    )

    fun render(data: Data): String {
        fun e(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
        val findingRows = if (data.findings.isEmpty()) "<p class=\"muted\">当前证据集中没有生成发现项。</p>" else data.findings.map { f ->
            "<article class=\"finding\"><div class=\"tag\">${e(f.level)}</div><h3>${e(f.title)} <small>× ${f.count}</small></h3><p>${e(f.explanation)}</p><p class=\"muted\">证据事件：${e(f.evidenceIds.joinToString(", ").ifBlank { "未提供" })}</p></article>"
        }.joinToString("\n")
        val processRows = if (data.processes.isEmpty()) "<tr><td colspan=\"6\" class=\"muted\">没有可重建的 PID 生命周期记录。</td></tr>" else data.processes.map { p ->
            "<tr><td>${e(p.packageName)}</td><td>${e(p.processName)}</td><td>${p.pid}</td><td>${e(p.start)}</td><td>${e(p.end)}</td><td>${e(p.state)}</td></tr>"
        }.joinToString("\n")
        val eventRows = if (data.events.isEmpty()) "<tr><td colspan=\"6\" class=\"muted\">没有事件记录。</td></tr>" else data.events.map { v ->
            "<tr><td>${e(v.time)}</td><td>${e(v.category)}</td><td>${e(v.packageName)}</td><td>${e(v.title)}</td><td>${e(v.source)}</td><td>${e(v.confidence)}</td></tr>"
        }.joinToString("\n")
        val limitationRows = if (data.limitations.isEmpty()) "<li>未提供限制说明。</li>" else data.limitations.joinToString("\n") { "<li>${e(it)}</li>" }
        return """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="dark"><title>LiveTrace 调查报告</title>
<style>
:root{color-scheme:dark;--bg:#0b1018;--panel:#151f2d;--line:#29384b;--text:#e8eef7;--muted:#9aabc1;--accent:#9fc6ff}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:14px/1.65 system-ui,-apple-system,"Segoe UI",sans-serif}
main{max-width:1100px;margin:auto;padding:28px 18px 60px}.eyebrow{letter-spacing:.16em;color:var(--accent);font-size:11px}.hero{padding:26px;border:1px solid var(--line);border-radius:22px;background:linear-gradient(135deg,#19283b,#111925)}
h1{font-size:30px;margin:4px 0 8px}.muted,small{color:var(--muted)}.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:10px;margin:16px 0}
.metric,.card{background:var(--panel);border:1px solid var(--line);border-radius:16px;padding:16px}.metric b{display:block;font-size:24px;color:var(--accent)}section{margin-top:24px}h2{font-size:18px;margin:0 0 12px}.finding{padding:14px 16px;border:1px solid var(--line);border-radius:14px;background:var(--panel);margin:10px 0}.finding h3{margin:4px 0;font-size:15px}.tag{font-size:10px;color:var(--accent);letter-spacing:.04em}.finding p{margin:6px 0}.table-wrap{overflow:auto;border:1px solid var(--line);border-radius:14px}table{width:100%;border-collapse:collapse;min-width:760px;background:var(--panel)}th,td{text-align:left;padding:10px 12px;border-bottom:1px solid var(--line);vertical-align:top}th{color:var(--accent);font-weight:600;background:#1b293a}li{margin:7px 0}.foot{margin-top:28px;color:var(--muted);font-size:11px}@media print{body{background:#fff;color:#111} .hero,.metric,.card,.finding,table{background:#fff;color:#111;border-color:#ccc}.muted,small{color:#555}th{background:#eee;color:#111}}
</style></head><body><main>
<header class="hero"><div class="eyebrow">APKFORGE · LIVETRACE · 1.2.0</div><h1>运行时证据调查报告</h1><div>目标包：${e(data.targetPackage.ifBlank { "未指定" })}</div><div class="muted">生成时间：${e(data.generatedAt)} · 本地离线生成</div></header>
<div class="metrics"><div class="metric"><b>${data.eventCount}</b>事件记录</div><div class="metric"><b>${data.findingCount}</b>类发现</div><div class="metric"><b>${data.temporalLinkCount}</b>仅时间邻近关系</div><div class="metric"><b>${data.unattributedNetworkCount}</b>未归属网络事件</div></div>
<section><h2>一、交叉证据发现</h2>$findingRows</section>
<section><h2>二、PID 生命周期</h2><div class="table-wrap"><table><thead><tr><th>包名</th><th>进程名</th><th>PID</th><th>开始</th><th>结束</th><th>状态</th></tr></thead><tbody>$processRows</tbody></table></div></section>
<section><h2>三、事件记录</h2><div class="table-wrap"><table><thead><tr><th>时间</th><th>类别</th><th>包名</th><th>标题</th><th>来源</th><th>置信标记</th></tr></thead><tbody>$eventRows</tbody></table></div></section>
<section class="card"><h2>四、证据边界与限制</h2><ul>$limitationRows</ul></section>
<footer class="foot">本报告仅整理导入和系统可见证据，不进行恶意性判定。静态声明不等于运行时执行；时间邻近不证明因果；未观察到不等于未发生。请结合原始 JSONL、PCAP、logcat 和静态报告复核。</footer>
</main></body></html>"""
    }
}
