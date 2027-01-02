package dev.apkworkbench.diag

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.apkworkbench.core.Share
import dev.apkworkbench.hub.HubActivity

/**
 * Shows fault reports. It uses plain views and its own process so that it still works
 * when the rest of the app is what broke.
 */
class CrashActivity : Activity() {
    private var shown: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shown = savedInstanceState?.getString(REPORT) ?: intent.getStringExtra(REPORT)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(REPORT, shown)
    }

    private fun render() {
        val journal = Diag.journalOf(this)
        val file = shown?.let { journal.find(it) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        fun text(value: String, size: Float = 14f, selectable: Boolean = false) = column.addView(TextView(this).apply {
            this.text = value; textSize = size; setTextIsSelectable(selectable); setPadding(0, dp(4), 0, dp(8))
        })
        fun button(label: String, action: () -> Unit) = column.addView(Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() } })

        if (file != null) {
            val report = file.readText()
            val crashed = report.startsWith("应用闪退")
            text(if (crashed) "应用遇到问题，已停止" else report.lineSequence().first(), 20f)
            text("下面是出错时的参数、文件、调用栈和操作记录。它只保存在本机，不会自动上传。")
            button("重新启动应用") {
                Diag.dismissPending()
                startActivity(Intent(this, HubActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                finish()
            }
            button("复制全部报告") { copy(report) }
            button("保存为 TXT 文件") {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE, "apk-workbench-fault-${file.nameWithoutExtension}.txt"), SAVE)
            }
            button("查看全部记录") { shown = null; render() }
            text(report, 12f, true)
        } else {
            text("运行日志与故障", 20f)
            val all = journal.list()
            text(if (all.isEmpty()) "还没有故障记录。" else "共 ${all.size} 份报告，点开查看。")
            all.forEach { f ->
                val lines = f.useLines { it.take(2).toList() }
                button("${lines.getOrElse(0) { f.name }}\n${lines.getOrElse(1) { "" }}") { shown = f.name; render() }
            }
            if (all.isNotEmpty()) button("清空故障记录") { journal.clear(); Diag.dismissPending(); render() }
            val trail = journal.tail(200)
            button("复制操作记录") { copy(trail) }
            button("返回") { finish() }
            text(trail, 11f, true)
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(column) })
    }

    private fun copy(value: String) {
        // The clipboard cannot take more than about a megabyte in one go.
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("故障报告", value.take(Share.CLIP_LIMIT)))
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Plain Activity keeps this screen independent of the libraries that may have failed.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val target: Uri = data?.data ?: return
        val file = shown?.let { Diag.journalOf(this).find(it) } ?: return
        if (requestCode == SAVE && resultCode == RESULT_OK) {
            val ok = runCatching { contentResolver.openOutputStream(target, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } } }.isSuccess
            Toast.makeText(this, if (ok) "已保存" else "保存失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val REPORT = "report"
        private const val SAVE = 1
    }
}
