package com.aetherforge.world

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.opengl.GLSurfaceView

class MainActivity : Activity() {
    private lateinit var world: WorldSurface
    private lateinit var status: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        world = WorldSurface(this)
        val root = FrameLayout(this)
        root.addView(world, FrameLayout.LayoutParams(-1, -1))
        status = TextView(this).apply {
            text = "AETHERFORGE 0.3  •  SEED 20261212  •  1 KM CORE"
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(18, 12, 18, 12)
            setBackgroundColor(0x880B1720.toInt())
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val camera = Button(this).apply {
            text = "切换视角"
            setOnClickListener { world.toggleCamera(); status.text = world.statusLine() }
        }
        val reset = Button(this).apply {
            text = "重置位置"
            setOnClickListener { world.resetPlayer() }
        }
        top.addView(camera); top.addView(reset)
        root.addView(top, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        fun control(label: String, dx: Float, dz: Float): Button = Button(this).apply {
            text = label
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) world.setMove(dx, dz)
                if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) world.setMove(0f, 0f)
                true
            }
        }
        pad.addView(control("▲", 0f, 1f))
        val row = LinearLayout(this)
        row.addView(control("◀", -1f, 0f)); row.addView(control("▼", 0f, -1f)); row.addView(control("▶", 1f, 0f))
        pad.addView(row)
        root.addView(pad, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        val hint = TextView(this).apply {
            text = "拖动屏幕转动视角  ·  方向键移动  ·  种子世界可复现"
            setTextColor(Color.WHITE); textSize = 11f
            setPadding(14, 8, 14, 8); setBackgroundColor(0x770B1720)
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        setContentView(root)
    }
    override fun onPause() { super.onPause(); world.onPause() }
    override fun onResume() { super.onResume(); world.onResume() }
}
