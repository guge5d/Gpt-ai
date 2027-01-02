/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import io.github.mrfruitdude.liquidglass.Contour
import io.github.mrfruitdude.liquidglass.GlassField
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassParameters

/** Any version of Android, any canvas: a translucent pane, as milky as the glass would be, with a bright line around it. */
internal class PlainGlass {
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

  fun draw(canvas: Canvas, bodies: List<GlassBody>, density: Float, finger: GlassFinger) {
    for (b in bodies) {
      val o = b.outline
      if (o != null) pane(canvas, o.path, b, b.presence, density, finger)
      else if (b.rects.size > 1 && b.melt > 0f) {
        val box = b.bounds()
        val melted = GlassField(b.rects, b.melt)
        for (c in Contour.trace(melted, box.left - b.melt, box.top - b.melt, box.right + b.melt, box.bottom + b.melt, 5f * density)) {
          pane(canvas, c.path(), b, b.rects.maxOf { it.presence }, density, finger)
        }
      } else for (r in b.rects) pane(canvas, Contour.of(r).path(), b, r.presence, density, finger)
    }
  }

  private fun pane(canvas: Canvas, path: Path, b: GlassBody, presence: Float, density: Float, finger: GlassFinger) {
    val box = b.bounds()
    fill.shader = null
    fill.color = argb(milk(b.parameters) * presence, 0xFFFFFF)
    canvas.drawPath(path, fill)
    if (b.outline != null) tint(canvas, path, b.tint, presence)
    else {
      canvas.save()
      canvas.clipPath(path)
      b.rects.zip(b.shapeTints).forEach { (r, c) -> if (c ushr 24 != 0) tint(canvas, Contour.of(r).path(), c, r.presence) }
      canvas.restore()
    }
    fingerLight(finger)?.let {
      fill.shader = it
      fill.color = argb(presence, 0)
      canvas.drawPath(path, fill)
    }
    val light = b.parameters.highlight
    val side = argb(0.12f * light * presence, 0xFFFFFF)
    line.strokeWidth = density
    line.shader =
        LinearGradient(
            0f, box.top, 0f, box.bottom + 0.01f, intArrayOf(argb(0.5f * light * presence, 0xFFFFFF), side, side, argb(0.4f * light * presence, 0xFFFFFF)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    canvas.drawPath(path, line)
  }

  private fun tint(canvas: Canvas, path: Path, color: Int, presence: Float) {
    fill.color = argb((color ushr 24) / 255f * presence, color)
    canvas.drawPath(path, fill)
  }

  /** How much white stands in for the blur and the face of the glass. */
  private fun milk(p: GlassParameters): Float = (0.18f + 0.9f * p.faceBlack + p.brightness).coerceIn(0f, 0.7f)
}

/** [rgb] with an alpha of [a], 0 to 1. */
internal fun argb(a: Float, rgb: Int): Int = ((a * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (rgb and 0xFFFFFF)

/** The light under a finger, or null without one. */
internal fun fingerLight(f: GlassFinger): Shader? =
    if (f.strength <= 0.01f) null
    else
        RadialGradient(
            f.x, f.y, f.reach.coerceAtLeast(1f) * 1.8f,
            intArrayOf(argb(0.4f * f.strength, 0xFFFFFF), argb(0.15f * f.strength, 0xFFFFFF)), null, Shader.TileMode.CLAMP)

/** The outline as a path. */
internal fun Contour.path(to: Path = Path()): Path = to.also { p ->
  p.moveTo(points[0], points[1])
  for (i in 1 until size) p.lineTo(points[2 * i], points[2 * i + 1])
  p.close()
}
