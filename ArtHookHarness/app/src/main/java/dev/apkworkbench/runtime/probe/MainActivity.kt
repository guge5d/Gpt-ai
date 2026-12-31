package dev.apkworkbench.runtime.probe

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.apkworkbench.runtime.systemapi.ArtTrace
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = File(filesDir, "selftest.log")
        val output = TextView(this).apply {
            setTextIsSelectable(true)
            text = if (file.exists()) "上次运行记录（末行是 STEP 表示在该步崩溃）：\n" + file.readText() else "尚未运行"
        }
        val run = Button(this).apply { text = "运行 ART Hook 自检" }
        val copy = Button(this).apply {
            text = "复制结果"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("selftest", output.text))
            }
        }
        val behaviour = Button(this).apply { text = "运行行为追踪演示（实验性）" }
        fun start(test: ((String) -> Unit) -> Unit) {
            run.isEnabled = false
            behaviour.isEnabled = false
            output.text = ""
            file.delete()
            thread {
                fun log(line: String) {
                    // The harness's own log must not appear as observed behaviour.
                    ArtTrace.untraced {
                        FileOutputStream(file, true).use {
                            it.write((line + "\n").toByteArray())
                            it.fd.sync()
                        }
                    }
                    runOnUiThread { output.append(line + "\n") }
                }
                log("${Build.MANUFACTURER} ${Build.MODEL} API ${Build.VERSION.SDK_INT} " +
                    "${Build.SUPPORTED_ABIS.first()} page=${Os.sysconf(OsConstants._SC_PAGESIZE)}")
                test(::log)
                runOnUiThread {
                    run.isEnabled = true
                    behaviour.isEnabled = true
                }
            }
        }
        run.setOnClickListener { start { log -> SelfTest.run(log) } }
        behaviour.setOnClickListener { start { log -> SelfTest.runBehavior(cacheDir, packageCodePath, log) } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(32, 32, 32, 32)
            addView(run)
            addView(behaviour)
            addView(copy)
            addView(ScrollView(context).apply { addView(output) })
        })
    }
}
