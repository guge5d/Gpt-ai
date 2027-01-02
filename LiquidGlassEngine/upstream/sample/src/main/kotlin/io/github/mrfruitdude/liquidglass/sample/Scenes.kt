/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass.sample

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Pictures to look at through glass. All of them are worked out here, none is a file. */
enum class Scene(val title: String, private val paint: (Canvas, Float, Float) -> Unit) {
  Dunes("Dunes", ::dunes),
  Orchard("Orchard", ::orchard),
  Letters("Letters", ::letters),
  City("City", ::city);

  fun picture(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), w.toFloat(), h.toFloat()) }
}

private fun sky(c: Canvas, w: Float, h: Float, vararg colors: Int) {
  c.drawRect(0f, 0f, w, h, Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, colors, null, Shader.TileMode.CLAMP) })
}

/** Hills behind hills under an evening sun, with ripples in the sand. */
private fun dunes(c: Canvas, w: Float, h: Float) {
  sky(c, w, h, 0xFF24366E.toInt(), 0xFF8D5A9B.toInt(), 0xFFF2916B.toInt(), 0xFFFFD29A.toInt())
  val p = Paint(Paint.ANTI_ALIAS_FLAG)
  p.shader = RadialGradient(w * 0.68f, h * 0.30f, h * 0.30f, intArrayOf(0xFFFFF3D0.toInt(), 0x66FFD9A0, 0x00FFD9A0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
  c.drawRect(0f, 0f, w, h, p)
  p.shader = null
  p.color = 0xFFFFF6DF.toInt()
  c.drawCircle(w * 0.68f, h * 0.30f, h * 0.075f, p)
  val lit = intArrayOf(0xFFD9825F.toInt(), 0xFFC2603F.toInt(), 0xFF9C4636.toInt(), 0xFF6E2F35.toInt())
  val dark = intArrayOf(0xFFA2566A.toInt(), 0xFF7E3A4E.toInt(), 0xFF562745.toInt(), 0xFF321A38.toInt())
  for (i in 0..3) {
    val top = h * (0.42f + 0.14f * i)
    fun ridge(x: Float) = top + h * 0.075f * sin(x / w * PI.toFloat() * (1.6f + 0.5f * i) + i * 1.9f)
    for (line in 0..14) {
      val down = line * h * 0.028f
      val path = Path().apply {
        moveTo(0f, h)
        var x = 0f
        while (x <= w + 8f) { lineTo(x, ridge(x) + down + h * 0.004f * line * sin(x / w * 19f + line)); x += 8f }
        lineTo(w, h)
        close()
      }
      p.shader = LinearGradient(0f, top, w, top + h * 0.3f, if (line % 2 == 0) lit[i] else mixed(lit[i], dark[i], 0.35f), dark[i], Shader.TileMode.CLAMP)
      c.drawPath(path, p)
    }
  }
  p.shader = null
}

/** Many round, bright things on green. */
private fun orchard(c: Canvas, w: Float, h: Float) {
  sky(c, w, h, 0xFF0F5B4F.toInt(), 0xFF1C8A5B.toInt(), 0xFF7CB34A.toInt())
  val r = Random(7)
  val p = Paint(Paint.ANTI_ALIAS_FLAG)
  val colors = intArrayOf(0xFFFF5D4A.toInt(), 0xFFFFB02E.toInt(), 0xFFFFE45C.toInt(), 0xFFFF7FA8.toInt(), 0xFF9BE15D.toInt(), 0xFF2FB6A8.toInt())
  val unit = minOf(w, h)
  repeat(90) {
    val x = r.nextFloat() * w
    val y = r.nextFloat() * h
    val s = unit * (0.03f + 0.07f * r.nextFloat())
    val color = colors[r.nextInt(colors.size)]
    p.shader = RadialGradient(x - s * 0.35f, y - s * 0.4f, s * 1.5f, intArrayOf(mixed(color, -1, 0.55f), color, mixed(color, 0xFF000000.toInt(), 0.35f)), null, Shader.TileMode.CLAMP)
    c.drawCircle(x, y, s, p)
  }
  p.shader = null
}

/** Words and lines, on which every bend is seen at once. */
private fun letters(c: Canvas, w: Float, h: Float) {
  c.drawColor(0xFFF6F1E7.toInt())
  val p = Paint(Paint.ANTI_ALIAS_FLAG)
  val row = minOf(w, h) / 14f
  p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
  p.textSize = row * 0.72f
  val colors = intArrayOf(0xFF1B1B1F.toInt(), 0xFFD6402B.toInt(), 0xFF1B1B1F.toInt(), 0xFF1F5FD0.toInt())
  val words = "clear water over round stones bends every line of light that falls through it  "
  var i = 0
  var y = row
  while (y < h + row) {
    p.color = colors[i % colors.size]
    c.drawText(words.repeat(6), -row * 3f * (i % 5), y, p)
    p.color = 0x331B1B1F
    c.drawRect(0f, y + row * 0.22f, w, y + row * 0.25f, p)
    y += row
    i++
  }
}

/** Lights of a town at night. */
private fun city(c: Canvas, w: Float, h: Float) {
  sky(c, w, h, 0xFF05070F.toInt(), 0xFF101B3A.toInt(), 0xFF3A2352.toInt())
  val r = Random(3)
  val p = Paint(Paint.ANTI_ALIAS_FLAG)
  val unit = minOf(w, h)
  for (far in 0..2) {
    var x = -unit * 0.05f
    while (x < w) {
      val bw = unit * (0.08f + 0.08f * r.nextFloat())
      val top = h * (0.25f + 0.17f * far + 0.2f * r.nextFloat())
      p.color = intArrayOf(0xFF1C2850.toInt(), 0xFF131C3B.toInt(), 0xFF0A1026.toInt())[far]
      c.drawRect(x, top, x + bw, h, p)
      val s = unit * 0.013f
      var wy = top + s * 1.5f
      while (wy < h) {
        var wx = x + s
        while (wx < x + bw - s) {
          if (r.nextFloat() < 0.42f) {
            p.color = intArrayOf(0xFFFFD98A.toInt(), 0xFFFFB35C.toInt(), 0xFFBFE3FF.toInt(), 0xFFFF7E9A.toInt())[r.nextInt(4)]
            c.drawRect(wx, wy, wx + s, wy + s * 1.3f, p)
          }
          wx += s * 2f
        }
        wy += s * 2.6f
      }
      x += bw + unit * 0.012f
    }
  }
}

private fun mixed(a: Int, b: Int, t: Float): Int {
  fun part(s: Int) = ((a ushr s and 255) * (1 - t) + (b ushr s and 255) * t).toInt() shl s
  return (0xFF shl 24) or part(16) or part(8) or part(0)
}
