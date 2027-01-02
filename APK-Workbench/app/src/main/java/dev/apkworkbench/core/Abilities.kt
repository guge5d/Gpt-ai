package dev.apkworkbench.core

/** What the app can do, in words a non-developer understands, and how sure static analysis is. */
data class Ability(val title: String, val status: Status, val evidence: String) {
    enum class Status(val label: String) { USED("有权限，代码里也在用"), CODE("代码里在用，无需权限"), GRANTED("已申请权限"), DECLARED("申请了权限，没找到常见调用") }
}

object Abilities {
    private class Spec(val title: String, val permissions: List<String>, val category: String? = null)

    private val specs = listOf(
        Spec("读取你的位置", listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"), "读取位置"),
        Spec("使用相机", listOf("CAMERA"), "录音 / 相机"),
        Spec("录音", listOf("RECORD_AUDIO"), "录音 / 相机"),
        Spec("发送短信", listOf("SEND_SMS"), "发送短信"),
        Spec("读取短信", listOf("READ_SMS", "RECEIVE_SMS")),
        Spec("读取通讯录", listOf("READ_CONTACTS")),
        Spec("读取通话记录", listOf("READ_CALL_LOG")),
        Spec("访问相册和文件", listOf("READ_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")),
        Spec("读取手机状态和标识", listOf("READ_PHONE_STATE", "READ_PHONE_NUMBERS"), "读取设备标识"),
        Spec("在其他应用上面弹窗", listOf("SYSTEM_ALERT_WINDOW")),
        Spec("安装其他应用", listOf("REQUEST_INSTALL_PACKAGES")),
        Spec("开机后自动启动", listOf("RECEIVE_BOOT_COMPLETED")),
        Spec("查看你使用了哪些应用", listOf("PACKAGE_USAGE_STATS")),
        Spec("查看装了哪些应用", listOf("QUERY_ALL_PACKAGES"), "枚举已安装应用"),
        Spec("读取剪贴板", emptyList(), "读取剪贴板"),
        Spec("执行系统命令", emptyList(), "执行系统命令"),
        Spec("运行时加载额外代码", emptyList(), "动态加载代码"),
        Spec("录屏或代替你点击", emptyList(), "屏幕录制 / 手势控制"),
        Spec("访问网络", listOf("INTERNET"))
    )

    fun of(a: Analysis): List<Ability> {
        val declared = a.permissions.map { it.name.removePrefix("android.permission.") }.toSet()
        // Calls made only from common libraries are reported as "仅库代码引用" and do not count here.
        val own = a.findings.filter { it.title.startsWith("代码引用：") }.map { it.title.removePrefix("代码引用：") }.toSet()
        return specs.mapNotNull { spec ->
            val held = spec.permissions.filter { it in declared }
            val called = spec.category != null && spec.category in own
            when {
                held.isNotEmpty() && called -> Ability(spec.title, Ability.Status.USED, held.joinToString())
                // "Not found" is only meaningful where the calls are actually searched for.
                held.isNotEmpty() -> Ability(spec.title, if (spec.category == null) Ability.Status.GRANTED else Ability.Status.DECLARED, held.joinToString())
                called && spec.permissions.isEmpty() -> Ability(spec.title, Ability.Status.CODE, spec.category!!)
                else -> null
            }
        }.sortedBy { it.status.ordinal }
    }

    /** A few lines that can be pasted into a chat. */
    fun summary(a: Analysis): String = buildString {
        append(a.name).append('\n')
        if (a.packageName.isNotEmpty()) append(a.packageName).append(' ').append(a.versionName).append('\n')
        val list = of(a)
        append(if (list.isEmpty()) "没有识别到需要特别说明的能力。\n" else "它能做什么：\n")
        list.forEach { append("· ").append(it.title).append("（").append(it.status.label).append("）\n") }
        val risks = a.findings.filter { it.severity == "critical" || it.severity == "high" }
        if (risks.isNotEmpty()) append("高风险发现：\n").also { risks.forEach { append("· ").append(it.title).append('\n') } }
        if (a.sdks.isNotEmpty()) append("内含 SDK：").append(a.sdks.joinToString("、") { it.name }).append('\n')
        append("SHA-256 ").append(a.sha256).append("\n（静态分析结果，不代表运行时一定这么做）")
    }
}
