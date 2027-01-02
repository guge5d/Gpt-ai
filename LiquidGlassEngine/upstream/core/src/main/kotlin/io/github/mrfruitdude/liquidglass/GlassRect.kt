/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Something whose depth can be asked for: how far inside its outline a point lies, in px, and negative outside. */
public fun interface DepthField {
  /** The depth at [x], [y]. */
  public fun depth(x: Float, y: Float): Float
}

/**
 * A rectangle of glass, in px with y downwards. A capsule has corners of half its short side.
 *
 * @property smoothing how gradually the corners bend in: 0 is a quarter circle, 1 a continuous corner
 * @property presence how much there is of the glass, 0 to 1, while it comes or goes
 */
public data class GlassRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val topLeft: Float,
    val topRight: Float = topLeft,
    val bottomRight: Float = topLeft,
    val bottomLeft: Float = topLeft,
    val smoothing: Float = 1f,
    val presence: Float = 1f,
) : DepthField {
  /** Its short side. */
  public val side: Float
    get() = min(width, height)

  /** The right edge. */
  public val right: Float
    get() = left + width

  /** The lower edge. */
  public val bottom: Float
    get() = top + height

  override fun depth(x: Float, y: Float): Float = outline(x, y, FloatArray(2))

  /** The depth at [x], [y], and which way the edge next to it faces, as x and y, into [normal]. As in shapes.glsl. */
  public fun outline(x: Float, y: Float, normal: FloatArray): Float {
    val hw = width / 2f
    val hh = height / 2f
    val px = x - left - hw
    val py = y - top - hh
    val c = corner(if (px < 0f) (if (py < 0f) 0 else 3) else if (py < 0f) 1 else 2)
    val sx = if (px < 0f) -1f else 1f
    val sy = if (py < 0f) -1f else 1f
    val qx = abs(px) - (hw - c.far)
    val qy = abs(py) - (hh - c.far)
    if (min(qx, qy) <= 0f) {
      normal[0] = if (qx > qy) sx else 0f
      normal[1] = if (qx > qy) 0f else sy
      return c.far - max(qx, qy)
    }
    val rho = max(sqrt(qx * qx + qy * qy), 1e-4f)
    normal[0] = qx / rho * sx
    normal[1] = qy / rho * sy
    return c.far - rho + c.bulge(2f * qx * qy / (rho * rho)) * min(rho, c.far)
  }

  /** The point that all of a corner is measured from lies [far] in from both sides. */
  internal class Corner(val far: Float, private val more: Float) {
    /** How much further out than a circle the outline lies, as a share of [far], for the sine [s] of twice the angle. */
    fun bulge(s: Float): Float = more * s.coerceIn(1e-4f, 1f).pow(2.549f) * (1f + 0.267f * (1f - s * s))
  }

  /** [i] counts clockwise from the top left. */
  internal fun corner(i: Int): Corner {
    val room = max(side / 2f, 0.01f)
    val r = (when (i) { 0 -> topLeft; 1 -> topRight; 2 -> bottomRight; else -> bottomLeft }).coerceIn(0.01f, room)
    val far = min(r * (1f + 0.527f * smoothing), room)
    return Corner(far, 0.418f * (1f - r / far))
  }

  /** Between this one (0) and [to] (1), or a little beyond either. */
  public fun lerp(to: GlassRect, t: Float): GlassRect {
    fun mix(a: Float, b: Float) = a + (b - a) * t
    return GlassRect(
        mix(left, to.left), mix(top, to.top), max(mix(width, to.width), 0f), max(mix(height, to.height), 0f),
        max(mix(topLeft, to.topLeft), 0f), max(mix(topRight, to.topRight), 0f),
        max(mix(bottomRight, to.bottomRight), 0f), max(mix(bottomLeft, to.bottomLeft), 0f),
        mix(smoothing, to.smoothing).coerceIn(0f, 1f), mix(presence, to.presence).coerceIn(0f, 1f))
  }

  /** How far apart the two are; 0 where they touch or overlap. */
  public fun gap(other: GlassRect): Float {
    val dx = max(max(other.left - right, left - other.right), 0f)
    val dy = max(max(other.top - bottom, top - other.bottom), 0f)
    return sqrt(dx * dx + dy * dy)
  }
}

/**
 * Several rectangles that melt together where they come close, as shapes.glsl works them out: joined one after the other by a
 * smooth union that is as wide as their edges face each other. Shapes that lie over each other do not swell.
 *
 * [melt] is the spacing of the container in px. Edges that lie opposite reach out for each other when they are closer than
 * that, and touch at half of it.
 */
public class GlassField(public val rects: List<GlassRect>, public val melt: Float) : DepthField {
  override fun depth(x: Float, y: Float): Float = outline(x, y, FloatArray(2))

  /** The depth at [x], [y], and the mix of the ways the edges face, into [normal]: shorter than 1 between two shapes. */
  public fun outline(x: Float, y: Float, normal: FloatArray): Float {
    val h = FloatArray(2)
    var gx = 0f
    var gy = 0f
    var d = -1e5f
    for (r in rects) {
      val e = r.outline(x, y, h)
      val k = max(melt * (0.5f - 0.5f * (gx * h[0] + gy * h[1])).coerceIn(0f, 1f), 1e-3f)
      val t = max(k - abs(d - e), 0f)
      val part = t / (2f * k)
      val share = if (d > e) part else 1f - part
      gx += (h[0] - gx) * share
      gy += (h[1] - gy) * share
      d = max(d, e) + t * t / (4f * k)
    }
    normal[0] = gx
    normal[1] = gy
    return d
  }
}
