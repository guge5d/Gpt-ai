package com.aetherforge.world

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.sqrt

class MainActivity : Activity() {
    private lateinit var world: WorldSurface
    private lateinit var status: TextView
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        world = WorldSurface(this)
        val root = FrameLayout(this)
        root.addView(world, FrameLayout.LayoutParams(-1, -1))
        status = TextView(this).apply {
            text = "AETHERFORGE 0.4  •  SEED 20261212  •  OPEN WORLD"
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            setBackgroundColor(0x9909141B.toInt())
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(Button(this).apply {
            text = "切换视角"
            setOnClickListener { world.toggleCamera(); status.text = world.statusLine() }
        })
        top.addView(Button(this).apply { text = "重置"; setOnClickListener { world.resetPlayer() } })
        root.addView(top, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))

        val stick = CircularStick(this) { x, y -> world.setMove(x, -y) }
        root.addView(stick, FrameLayout.LayoutParams(dp(164f), dp(164f), Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(24f); bottomMargin = dp(20f)
        })

        val look = LookPad(this) { dx, dy -> world.rotateLook(dx, dy) }
        root.addView(look, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.58f).toInt(),
            (resources.displayMetrics.heightPixels * 0.62f).toInt(), Gravity.BOTTOM or Gravity.END))

        val hint = TextView(this).apply {
            text = "左侧摇杆移动  ·  右侧区域滑动转向  ·  视角可切换"
            setTextColor(Color.WHITE); textSize = 11f
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f)); setBackgroundColor(0x7709141B)
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(12f)
        })
        setContentView(root)
    }

    override fun onPause() { super.onPause(); world.onPause() }
    override fun onResume() { super.onResume(); world.onResume() }

    private class CircularStick(context: android.content.Context, val changed: (Float, Float) -> Unit) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var nx = 0f; private var ny = 0f
        private fun drawCircle(c: Canvas, x: Float, y: Float, r: Float, color: Int, stroke: Float = 0f) {
            paint.color = color; paint.style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = stroke; c.drawCircle(x, y, r, paint); paint.style = Paint.Style.FILL
        }
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val base = min(width, height) * 0.43f
            drawCircle(canvas, cx, cy, base, 0x6630404A)
            drawCircle(canvas, cx, cy, base, 0x99D9E7EA.toInt(), 2.2f * density)
            drawCircle(canvas, cx + nx * base * 0.58f, cy + ny * base * 0.58f, base * 0.43f, 0xCCDFEDF2.toInt())
            drawCircle(canvas, cx + nx * base * 0.58f, cy + ny * base * 0.58f, base * 0.43f, 0xCCFFFFFF.toInt(), 1.4f * density)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val cx = width / 2f; val cy = height / 2f; val radius = min(width, height) * 0.40f
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    var dx = (e.x - cx) / radius; var dy = (e.y - cy) / radius
                    val len = sqrt(dx * dx + dy * dy)
                    if (len > 1f) { dx /= len; dy /= len }
                    nx = dx; ny = dy; changed(nx, ny); invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    nx = 0f; ny = 0f; changed(0f, 0f); invalidate(); performClick(); return true
                }
            }
            return true
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }

    private class LookPad(context: android.content.Context, val changed: (Float, Float) -> Unit) : View(context) {
        private var lastX = 0f; private var lastY = 0f
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; return true }
                MotionEvent.ACTION_MOVE -> {
                    changed(e.x - lastX, e.y - lastY); lastX = e.x; lastY = e.y; return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { performClick(); return true }
            }
            return true
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
