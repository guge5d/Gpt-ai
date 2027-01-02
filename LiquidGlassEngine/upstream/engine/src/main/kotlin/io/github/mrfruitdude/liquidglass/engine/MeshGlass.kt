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
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.mrfruitdude.liquidglass.Contour
import io.github.mrfruitdude.liquidglass.GlassField
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassMesh
import io.github.mrfruitdude.liquidglass.GlassMeshes
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.GlassUniforms
import io.github.mrfruitdude.liquidglass.LightMesh
import io.github.mrfruitdude.liquidglass.Piece
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Android 10 to 12, where there are no shaders of one's own. Over a fixed picture the bent edge is the blurred picture laid
 * over triangles. Over live content there is no picture to lay: the content is drawn small into one texture, and the edge is
 * cut from that in pieces, each moved and stretched on its own. The light is coloured triangles in both.
 */
@RequiresApi(29)
internal class MeshGlass : BodyDrawing {
  /** One outline and everything that lies along it. */
  private class Edge(val path: Path, val lens: GlassMesh?, val pieces: List<Piece>, val clips: List<Path>, val maps: List<Matrix>, val light: LightMesh, val hair: LightMesh, val shadow: LightMesh?)

  private var edges: List<Edge> = emptyList()
  /** Of several shapes, each its own outline, the edge of its colour, and that. */
  private var tints: List<Triple<Path, LightMesh, Int>> = emptyList()
  private var madeFor: Any? = null
  private var body: GlassBody? = null
  private var box = RectF()
  private var finger = GlassFinger.None
  private var density = 1f
  private var p = GlassParameters()

  // Over a picture.
  private var soft: Bitmap? = null
  private var shader: BitmapShader? = null

  // Over live content: it, small.
  private val small = RenderNode("behind glass")
  private var scale = 1f
  private var effectOf: Any? = null

  private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
  private val face = Paint()
  private val film = Paint(Paint.ANTI_ALIAS_FLAG)
  private val add = Paint().apply { blendMode = BlendMode.PLUS; color = -1 }
  private val over = Paint().apply { color = -1 }

  override fun update(body: GlassBody, box: RectF, density: Float, source: GlassSource, sourceToLocal: Matrix, finger: GlassFinger) {
    p = body.parameters.forSize(body.side / density)
    this.body = body
    this.box = box
    this.density = density
    this.finger = finger
    val picture = source.picture
    val key = listOf(body.rects.map { it.copy(presence = 1f) }, body.outline, body.melt, p, density, picture != null, body.shapeTints)
    if (key != madeFor) {
      madeFor = key
      tints =
          if (body.outline != null || body.rects.size < 2) emptyList()
          else
              body.rects.zip(body.shapeTints).filter { (r, c) -> c ushr 24 != 0 && r.side > 1f }.map { (r, c) ->
                val own = Contour.of(r)
                Triple(own.path(), GlassMeshes.tint(own, c, GlassUniforms.TINT_FADE * density), c)
              }
      edges = contours(body, density, picture == null).map { edge(it, body.side * 0.48f, picture == null) }
    }
    val filter = ColorMatrixColorFilter(faceOf(p))
    if (picture != null) {
      val s = SoftPictures.of(picture, source.width, source.height, p.frosting * density)
      if (s !== soft) {
        soft = s
        shader = BitmapShader(s, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
      }
      shader?.setLocalMatrix(Matrix((source as? PictureSource ?: PictureSource(picture, source.width, source.height)).placeOf(s)).apply { postConcat(sourceToLocal) })
      paint.shader = shader
      paint.colorFilter = filter
      return
    }
    // Drawn small it is soft already, and it is cheap to draw again and again.
    val sigma = p.frosting * density
    val blurs = Build.VERSION.SDK_INT >= 31
    scale = (sigma / if (blurs) 2f else 1.2f).coerceIn(1f, if (blurs) 4f else 8f)
    val l = floor(box.left)
    val t = floor(box.top)
    small.setPosition(0, 0, ceil((box.right - l) / scale).toInt() + 1, ceil((box.bottom - t) / scale).toInt() + 1)
    val look = listOf(sigma, scale, p.faceWhite, p.faceBlack, p.brightness, p.saturation)
    if (look != effectOf) {
      effectOf = look
      if (Build.VERSION.SDK_INT >= 31) {
        val r = radiusOf(sigma / scale)
        val colors = if (r > 0f) RenderEffect.createColorFilterEffect(filter, RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)) else RenderEffect.createColorFilterEffect(filter)
        small.setRenderEffect(colors)
      } else {
        face.colorFilter = filter
        small.setUseCompositingLayer(true, face)
      }
    }
    val c = small.beginRecording()
    try {
      c.scale(1f / scale, 1f / scale)
      c.translate(-l, -t)
      c.concat(sourceToLocal)
      source.draw(c)
    } finally {
      small.endRecording()
    }
  }

  override fun draw(canvas: Canvas) {
    val b = body ?: return
    // Shapes that come or go fade: those that are melted together do it as one.
    val there = if (b.outline != null) b.presence else b.rects.maxOf { it.presence }
    val fades = there < 0.995f
    if (fades) canvas.saveLayerAlpha(box, (there * 255f).toInt().coerceIn(0, 255))
    for (e in edges) {
      if (e.shadow != null) {
        canvas.save()
        canvas.clipOutPath(e.path)
        canvas.translate(0f, p.shadowOffset * density)
        canvas.light(e.shadow, over)
        canvas.restore()
      }
      canvas.save()
      canvas.clipPath(e.path)
      if (e.lens != null) {
        canvas.drawRect(box, paint)
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, e.lens.at.size, e.lens.at, 0, e.lens.from, 0, null, 0, e.lens.index, 0, e.lens.index.size, paint)
      } else {
        behind(canvas)
        for (i in e.clips.indices) {
          canvas.save()
          canvas.clipPath(e.clips[i])
          canvas.concat(e.maps[i])
          behind(canvas)
          canvas.restore()
        }
      }
      film.shader = null
      if (b.outline != null || b.rects.size == 1) {
        film.color = if (b.outline != null) b.tint else b.shapeTints[0]
        if (film.color ushr 24 != 0) canvas.drawRect(box, film)
      } else for ((path, ring, color) in tints) {
        film.color = color
        canvas.drawPath(path, film)
        canvas.light(ring, over)
      }
      fingerLight(finger)?.let {
        film.shader = it
        film.color = -1
        canvas.drawRect(box, film)
      }
      canvas.light(e.light, add)
      canvas.restore()
      canvas.light(e.hair, over)
    }
    if (fades) canvas.restore()
  }

  private fun behind(canvas: Canvas) {
    canvas.save()
    canvas.translate(floor(box.left), floor(box.top))
    canvas.scale(scale, scale)
    canvas.drawRenderNode(small)
    canvas.restore()
  }

  override fun release() {
    small.discardDisplayList()
    edges = emptyList()
    madeFor = null
    soft = null
    shader = null
  }

  private fun Canvas.light(m: LightMesh, paint: Paint) =
      drawVertices(Canvas.VertexMode.TRIANGLES, m.at.size, m.at, 0, null, 0, m.colors, 0, m.index, 0, m.index.size, paint)

  private fun edge(c: Pair<Contour, Contour>, most: Float, live: Boolean): Edge {
    val (fine, coarse) = c
    val pieces = if (live && p.refractionAmount * p.lensing != 0f && p.depth > 0f) GlassMeshes.pieces(coarse, p, density, most) else emptyList()
    return Edge(
        fine.path(),
        if (live) null else GlassMeshes.lens(fine, p, density, most),
        pieces,
        pieces.map { q ->
          Path().apply {
            moveTo(q.clip[0], q.clip[1])
            for (i in 1 until q.clip.size / 2) lineTo(q.clip[2 * i], q.clip[2 * i + 1])
            close()
          }
        },
        pieces.map { q -> Matrix().apply { setValues(floatArrayOf(q.map[0], q.map[2], q.map[4], q.map[1], q.map[3], q.map[5], 0f, 0f, 1f)) } },
        GlassMeshes.light(fine, p, density, most),
        GlassMeshes.hairline(fine, p, density),
        if (p.shadowOpacity * p.shadow > 0f) GlassMeshes.shadow(fine, p, density) else null)
  }

  /** Each outline of [b] twice: fine, and with few points where [live] content needs a call for each. */
  private fun contours(b: GlassBody, density: Float, live: Boolean): List<Pair<Contour, Contour>> {
    val o = b.outline
    if (o == null && b.rects.size == 1) return b.rects.map { r -> Contour.of(r).let { it to if (live) Contour.of(r, 4) else it } }
    val area = b.bounds().apply { inset(-b.melt, -b.melt) }
    val field =
        if (o != null) io.github.mrfruitdude.liquidglass.DepthField { x, y -> o.field.depth(x - o.left, y - o.top) } else GlassField(b.rects, b.melt)
    fun trace(cell: Float) = Contour.trace(field, area.left, area.top, area.right, area.bottom, cell)
    val fine = trace((if (o != null) 2f else 4f) * density)
    if (!live) return fine.map { it to it }
    val coarse = trace((if (o != null) 5f else 10f) * density)
    // Not the same outlines: then the fine ones have to do.
    return if (coarse.size == fine.size && fine.size == 1) listOf(fine[0] to coarse[0]) else fine.map { it to it }
  }
}

/** What the face of the glass makes of colours, as a matrix for a filter. */
internal fun faceOf(p: GlassParameters): FloatArray {
  val lum = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
  val k = p.faceWhite - p.faceBlack
  val m = FloatArray(20)
  for (r in 0..2) {
    for (c in 0..2) m[r * 5 + c] = k * ((1f - p.saturation) * lum[c] + if (r == c) p.saturation else 0f)
    m[r * 5 + 4] = (p.faceBlack + p.brightness) * 255f
  }
  m[18] = 1f
  return m
}
