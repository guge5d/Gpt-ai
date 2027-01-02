package dev.huawen.studio

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.huawen.compiler.HuaCompiler
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val compilerExecutor = Executors.newSingleThreadExecutor()
    private lateinit var sourceEditor: EditText
    private lateinit var compileButton: Button
    private lateinit var resultView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "华文编程工坊"
        window.statusBarColor = 0xFFF5F5F5.toInt()
        window.navigationBarColor = 0xFFF5F5F5.toInt()
        window.decorView.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            setBackgroundColor(0xFFF5F5F5.toInt())
        }

        val heading = TextView(this).apply {
            text = "华文编程工坊"
            textSize = 25f
            setTextColor(0xFF171717.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(heading)

        val subtitle = TextView(this).apply {
            text = "Hua 中文编程 · Android 预览版"
            textSize = 13f
            setTextColor(0xFF666666.toInt())
            setPadding(0, dp(5), 0, dp(16))
        }
        root.addView(subtitle)

        val editorLabel = TextView(this).apply {
            text = "源代码"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF252525.toInt())
        }
        root.addView(editorLabel)

        sourceEditor = EditText(this).apply {
            setText(
                "定义 用户年龄 为 数字 = 18\n" +
                "如果 用户年龄 大于等于 18：\n" +
                "    显示(「你好，华文编程工坊」)\n" +
                "否则：\n" +
                "    显示(「欢迎继续学习」)"
            )
            gravity = Gravity.TOP or Gravity.START
            textSize = 15f
            typeface = Typeface.MONOSPACE
            minLines = 9
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextColor(0xFF202124.toInt())
            setBackgroundColor(0xFFFFFFFF.toInt())
            isVerticalScrollBarEnabled = true
        }
        root.addView(
            sourceEditor,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.2f
            ).apply { topMargin = dp(8) }
        )

        compileButton = Button(this).apply {
            text = "编译为 JavaScript"
            isAllCaps = false
            setOnClickListener { compileSource() }
        }
        root.addView(
            compileButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        val outputLabel = TextView(this).apply {
            text = "编译结果"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF252525.toInt())
            setPadding(0, dp(14), 0, dp(7))
        }
        root.addView(outputLabel)

        resultView = TextView(this).apply {
            text = "编辑上方 Hua 代码，然后点击编译。"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF30343B.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFFFFFFFF.toInt())
            setTextIsSelectable(true)
        }
        val outputScroll = ScrollView(this).apply {
            addView(resultView)
        }
        root.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.8f
            )
        )

        setContentView(root)
    }

    private fun compileSource() {
        val source = sourceEditor.text.toString()
        compileButton.isEnabled = false
        resultView.text = "正在编译…"
        compilerExecutor.execute {
            val result = runCatching { HuaCompiler.compile(source, includeSourcesContent = false) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                compileButton.isEnabled = true
                resultView.text = result.fold(
                    onSuccess = { compiled ->
                        if (compiled.success) {
                            compiled.javascript ?: "编译器未返回 JavaScript 输出。"
                        } else {
                            compiled.diagnostics.joinToString("\n") {
                                "${it.code} · 第${it.span.line}行，第${it.span.column}列：${it.message}"
                            }.ifBlank { "编译失败，但没有返回诊断信息。" }
                        }
                    },
                    onFailure = { error ->
                        "编译器异常：${error.message ?: error.javaClass.simpleName}"
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        compilerExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
