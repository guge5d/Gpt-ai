/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import io.github.mrfruitdude.liquidglass.DistanceField
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.GlassRect
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** How glass is drawn. What an app writes is the same for all of them. */
public enum class GlassTechnique {
  /** Android 13 and later: a shader over what lies behind the glass. All of the look. */
  Shader,

  /** Android 10 and later: the bent edge is made of triangles or, over live content, of pieces of layers. */
  Mesh,

  /** Any version: a translucent pane with a bright line. Nothing is bent or blurred. */
  Plain;

  /** Which one to take. */
  public companion object {
    /** The best that this version of Android can do. */
    public fun best(): GlassTechnique = of(Build.VERSION.SDK_INT)

    /** The best that Android [sdk] can do. */
    public fun of(sdk: Int): GlassTechnique = if (sdk >= 33) Shader else if (sdk >= 29) Mesh else Plain
  }
}

/** What lies behind the glass, in px of its own from 0, 0. */
public interface GlassSource {
  /** How wide it is. */
  public val width: Float

  /** How high it is. */
  public val height: Float

  /** Draws it into a canvas of the GPU. Called again whenever a frame is drawn. */
  public fun draw(canvas: Canvas)

  /** Set if it is one fixed picture that fills the whole of it, cut to its shape. That saves a good deal of work. */
  public val picture: Bitmap?
    get() = null
}

/** One picture over [width] x [height] px, scaled to fill them and cut evenly on both sides. */
public class PictureSource(override val picture: Bitmap, override val width: Float, override val height: Float) : GlassSource {
  private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
  private val place = placeOf(picture)

  override fun draw(canvas: Canvas) {
    canvas.save()
    canvas.clipRect(0f, 0f, width, height)
    canvas.drawBitmap(picture, place, paint)
    canvas.restore()
  }

  /** Takes px of [b], which is [picture] or a smaller copy of it, to px of this. */
  internal fun placeOf(b: Bitmap): Matrix {
    val k = maxOf(width / b.width, height / b.height)
    return Matrix().apply {
      setScale(k, k)
      postTranslate((width - k * b.width) / 2f, (height - k * b.height) / 2f)
    }
  }
}

/** Glass in the shape of any path, in px. Making one takes a while for a large path: keep it while the shape stays. */
public class GlassOutline private constructor(internal val path: Path, internal val left: Int, internal val top: Int, internal val field: DistanceField) {
  private constructor(path: Path, box: Rect, round: Float) : this(path, box.left, box.top, fieldOf(path, box, round))

  /** Glass in the shape of [path]. Corners that point outwards are rounded by [round] px, less than half its thinnest stroke. */
  public constructor(path: Path, round: Float = 0f) : this(Path(path), boxOf(path), round)

  /** The same shape elsewhere, by whole px. */
  public fun movedBy(x: Float, y: Float): GlassOutline {
    val dx = x.roundToInt()
    val dy = y.roundToInt()
    return GlassOutline(Path().also { path.offset(dx.toFloat(), dy.toFloat(), it) }, left + dx, top + dy, field)
  }

  /** The deepest it is anywhere, twice: what counts as its short side. */
  internal val side: Float = 2f * field.depths.max()

  internal val bounds: RectF
    get() = RectF(left.toFloat() + PAD, top.toFloat() + PAD, (left + this.field.width - PAD).toFloat(), (top + this.field.height - PAD).toFloat())

  private companion object {
    /** Empty px around the shape. Beyond them the shadow no longer falls off, so it is as wide as most shadows are. */
    const val PAD = 48

    fun boxOf(path: Path): Rect {
      val box = RectF()
      @Suppress("DEPRECATION") path.computeBounds(box, true)
      return Rect(floor(box.left).toInt() - PAD, floor(box.top).toInt() - PAD, ceil(box.right).toInt() + PAD, ceil(box.bottom).toInt() + PAD)
    }

    fun fieldOf(path: Path, box: Rect, round: Float): DistanceField {
      val w = box.width()
      val h = box.height()
      val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
      val c = Canvas(mask)
      c.translate(-box.left.toFloat(), -box.top.toFloat())
      c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG))
      val row = mask.rowBytes
      val bytes = ByteArray(row * h)
      mask.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
      mask.recycle()
      return DistanceField.of(FloatArray(w * h) { (bytes[it / w * row + it % w].toInt() and 255) / 255f }, w, h, round)
    }
  }
}

/**
 * A piece of glass: [rects], which melt together by [melt] px (see `GlassField`), or an [outline] in their place.
 *
 * @property parameters the look, in dp
 * @property tint an ARGB colour for all of it; 0 is none
 * @property tints one for each of [rects] in place of [tint], or empty: they stay apart where the shapes melt
 * @property presence of an [outline], 0 to 1; rectangles have their own
 */
public data class GlassBody(
    val rects: List<GlassRect>,
    val parameters: GlassParameters,
    val tint: Int = 0,
    val melt: Float = 0f,
    val outline: GlassOutline? = null,
    val presence: Float = 1f,
    val tints: List<Int> = emptyList(),
) {
  internal val shapeTints: List<Int>
    get() = tints.ifEmpty { rects.map { tint } }

  internal val visible: Boolean
    get() = if (outline != null) presence > 0f else rects.any { it.presence > 0f && it.width > 0f && it.height > 0f }

  /** The short side of the largest of its shapes, px. */
  internal val side: Float
    get() = outline?.side ?: rects.maxOf { it.side }

  internal fun bounds(): RectF =
      outline?.bounds ?: RectF(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom })

  /** How far anything of it reaches out of its shapes, px. */
  internal fun around(density: Float): Float {
    val p = parameters
    val shadow = if (p.shadowOpacity * p.shadow > 0f) p.shadowRadius * 1.5f + p.shadowOffset else 0f
    val ring = if (p.ringShadowOpacity * p.shadow > 0f) p.ringShadowStroke + p.ringShadowBlur + p.ringShadowOffset else 0f
    return maxOf(shadow, ring, 2f) * density + melt / 4f + 1f
  }
}
