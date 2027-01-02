/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.util.Half
import android.util.Log
import androidx.annotation.RequiresApi
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassShaders
import io.github.mrfruitdude.liquidglass.GlassUniforms
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor

/** Android 13 and later: what lies behind is drawn into a node, blurred, and handed to the shader of the glass. */
@RequiresApi(33)
internal class ShaderGlass : BodyDrawing {
  private val node = RenderNode("behind glass")
  private var shader: RuntimeShader? = null
  /** What [shader] was made for: a number of shapes, or an outline. */
  private var made: Any? = null
  private var values: Map<String, FloatArray>? = null
  private var shape: GlassOutline? = null
  private var blur = -1f
  private var shown: Any? = null

  override fun update(body: GlassBody, box: RectF, density: Float, source: GlassSource, sourceToLocal: Matrix, finger: GlassFinger) {
    val p = body.parameters.forSize(body.side / density)
    // Room for the blur to look beyond the edge of the glass.
    val more = 2f * p.frosting * density
    val l = floor(box.left - more).toInt()
    val t = floor(box.top - more).toInt()
    node.setPosition(l, t, ceil(box.right + more).toInt(), ceil(box.bottom + more).toInt())

    val outline = body.outline
    val kind: Any = if (outline != null) "path" else GlassShaders.roomFor(body.rects.size)
    var fresh = false
    val s =
        shader.takeIf { made == kind }
            ?: RuntimeShader(if (outline != null) GlassShaders.agslPath() else GlassShaders.agsl(kind as Int)).also {
              shader = it
              made = kind
              fresh = true
            }
    val now =
        GlassUniforms.material(p, density, finger, -l.toFloat(), -t.toFloat()) +
            if (outline != null) GlassUniforms.path(body.presence, body.tint) + mapOf("at" to floatArrayOf(l.toFloat(), t.toFloat()))
            else GlassUniforms.shapes(body.rects, body.melt, kind as Int, -l.toFloat(), -t.toFloat(), body.shapeTints, GlassUniforms.TINT_FADE * density)
    val sigma = p.frosting * density
    if (fresh || sigma != blur || outline !== shape || !same(now, values)) {
      shape = outline
      values = now
      blur = sigma
      for ((name, v) in now) if (name != "at") s.setFloatUniform(name, v)
      if (outline != null) s.setInputBuffer("uField", depths(outline, l, t))
      // The effect keeps the values it was made with, so new ones need a new effect.
      val glass = RenderEffect.createRuntimeShaderEffect(s, "content")
      val r = radiusOf(sigma)
      node.setRenderEffect(if (r > 0f) RenderEffect.createChainEffect(glass, RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)) else glass)
    }

    // A fixed picture need not be drawn again while nothing has moved.
    val still = source.picture?.let { listOf(it, source.width, source.height, Matrix(sourceToLocal), l, t, node.width, node.height) }
    if (still != null && still == shown) return
    shown = still
    val c = node.beginRecording()
    try {
      c.translate(-l.toFloat(), -t.toFloat())
      c.concat(sourceToLocal)
      source.draw(c)
    } finally {
      node.endRecording()
    }
  }

  override fun draw(canvas: Canvas) = canvas.drawRenderNode(node)

  override fun release() {
    node.setRenderEffect(null)
    node.discardDisplayList()
    values = null
    shown = null
  }

  private var field: Bitmap? = null
  private var fieldOf: GlassOutline? = null

  /** The depth of [o] as a picture in half floats, placed in a node that starts at [l], [t]. */
  private fun depths(o: GlassOutline, l: Int, t: Int): BitmapShader {
    val b =
        field.takeIf { fieldOf === o }
            ?: Bitmap.createBitmap(o.field.width, o.field.height, Bitmap.Config.RGBA_F16).also { b ->
              val px = ByteBuffer.allocate(b.rowBytes * b.height).order(ByteOrder.nativeOrder())
              val one = Half.toHalf(1f)
              for (y in 0 until b.height) {
                px.position(y * b.rowBytes)
                for (x in 0 until b.width) {
                  px.putShort(Half.toHalf(o.field.depths[y * b.width + x])).putShort(0).putShort(0).putShort(one)
                }
              }
              px.rewind()
              b.copyPixelsFromBuffer(px)
              field = b
              fieldOf = o
            }
    return BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
      filterMode = BitmapShader.FILTER_MODE_LINEAR
      setLocalMatrix(Matrix().apply { setTranslate((o.left - l).toFloat(), (o.top - t).toFloat()) })
    }
  }

  companion object {
    /** Whether this device takes the shader, asked once. Glass must never be what brings an app down. */
    val works: Boolean by lazy {
      try {
        RuntimeShader(GlassShaders.agsl(1))
        true
      } catch (e: IllegalArgumentException) {
        Log.w("LiquidGlass", "no shader: ${e.message}")
        false
      }
    }
  }

  private fun same(a: Map<String, FloatArray>, b: Map<String, FloatArray>?): Boolean =
      b != null && a.size == b.size && a.all { (k, v) -> b[k]?.contentEquals(v) == true }
}

/** The radius Android wants for a blur of the standard deviation [sigma] px. */
internal fun radiusOf(sigma: Float): Float = ((sigma - 0.5f) / 0.57735f).coerceAtLeast(0f)
