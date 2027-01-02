/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A closed outline as points, x and y in turn, with the outward normal at each. For ways of drawing that have no shader and
 * build the glass out of triangles.
 */
public class Contour private constructor(
    /** The points, x and y in turn. */
    public val points: FloatArray,
    /** The normals, x and y in turn. */
    public val normals: FloatArray,
    /** Up to this depth a point moves in along its normal, and beyond it along [inner]. */
    private val reach: FloatArray,
    private val inner: FloatArray,
    private val field: DepthField?,
    /** In a continuous corner: how much further out than a circle each point lies, as a share of [reach]. */
    private val bulge: FloatArray? = null,
) {
  /** How many points there are. */
  public val size: Int
    get() = points.size / 2

  /**
   * Every point moved in by each of [depths] px (rising, below 0 is outwards), one after the other: x and y of point i at
   * depth k are at 2 * (k * size + i). A point never crosses the middle of the glass.
   */
  public fun inset(depths: FloatArray): FloatArray {
    val out = FloatArray(points.size * depths.size)
    for (k in depths.indices) for (i in 0 until size) {
      // There the depth grows more slowly than the way inwards once that is past the circle.
      val more = bulge?.get(i) ?: 0f
      val circle = more * reach[i]
      val d = depths[k].let { if (it <= circle) it else circle + (it - circle) / (1f - more) }
      val along = min(d, reach[i])
      val further = d - along
      var x = points[2 * i] - normals[2 * i] * along + inner[2 * i] * further
      var y = points[2 * i + 1] - normals[2 * i + 1] * along + inner[2 * i + 1] * further
      val o = 2 * (k * size + i)
      if (k > 0 && d > 0f && field != null && field.depth(x, y) < 0.7f * d) {
        x = out[o - 2 * size]
        y = out[o - 2 * size + 1]
      }
      out[o] = x
      out[o + 1] = y
    }
    return out
  }

  /** Where outlines come from. */
  public companion object {
    /** The outline of [r], clockwise from its top left corner, with [steps] pieces to each corner. */
    public fun of(r: GlassRect, steps: Int = 12): Contour {
      val n = 4 * (steps + 1)
      val points = FloatArray(2 * n)
      val normals = FloatArray(2 * n)
      val reach = FloatArray(n)
      val bulge = FloatArray(n)
      val inner = FloatArray(2 * n)
      for (i in 0 until n) {
        val which = i / (steps + 1)
        val c = r.corner(which)
        // From the start of the corner to its end, clockwise.
        val a = (i % (steps + 1)) / steps.toFloat() * PI.toFloat() / 2f
        val sx = if (which == 0 || which == 3) -1f else 1f
        val sy = if (which < 2) -1f else 1f
        // Corners 0 and 2 start on the upright side, 1 and 3 on the level one.
        val ux = (if (which % 2 == 0) cos(a) else sin(a)).coerceIn(0f, 1f)
        val uy = (if (which % 2 == 0) sin(a) else cos(a)).coerceIn(0f, 1f)
        if (ux > 0f && uy > 0f) bulge[i] = c.bulge(2f * ux * uy)
        val rho = c.far * (1f + bulge[i])
        points[2 * i] = (if (sx < 0f) r.left + c.far else r.right - c.far) + sx * rho * ux
        points[2 * i + 1] = (if (sy < 0f) r.top + c.far else r.bottom - c.far) + sy * rho * uy
        normals[2 * i] = sx * ux
        normals[2 * i + 1] = sy * uy
        reach[i] = c.far
        inner[2 * i] = -sx
        inner[2 * i + 1] = -sy
      }
      return Contour(points, normals, reach, inner, null, bulge)
    }

    /**
     * The outlines of [field] within [left], [top], [right], [bottom], by marching over squares of [cell] px. Shapes must
     * end inside of that; holes come out as outlines of their own.
     */
    public fun trace(field: DepthField, left: Float, top: Float, right: Float, bottom: Float, cell: Float): List<Contour> {
      val x0 = left - cell
      val y0 = top - cell
      val w = ceil((right + cell - x0) / cell).toInt() + 1
      val h = ceil((bottom + cell - y0) / cell).toInt() + 1
      val d = FloatArray(w * h) { field.depth(x0 + it % w * cell, y0 + it / w * cell).let { v -> if (v == 0f) 1e-4f else v } }
      // A point on a side of a square is known by the side: 2 * corner for the level one, + 1 for the upright one.
      val next = HashMap<Int, Int>()
      for (y in 0 until h - 1) for (x in 0 until w - 1) {
        val i = y * w + x
        val tl = d[i] > 0f
        val tr = d[i + 1] > 0f
        val br = d[i + w + 1] > 0f
        val bl = d[i + w] > 0f
        val up = 2 * i
        val down = 2 * (i + w)
        val near = 2 * i + 1
        val far = 2 * (i + 1) + 1
        // With the inside on the right hand: clockwise, as y goes down.
        when ((if (tl) 8 else 0) + (if (tr) 4 else 0) + (if (br) 2 else 0) + (if (bl) 1 else 0)) {
          1 -> next[near] = down
          2 -> next[down] = far
          3 -> next[near] = far
          4 -> next[far] = up
          5 -> { next[near] = up; next[far] = down }
          6 -> next[down] = up
          7 -> next[near] = up
          8 -> next[up] = near
          9 -> next[up] = down
          10 -> { next[down] = near; next[up] = far }
          11 -> next[up] = far
          12 -> next[far] = near
          13 -> next[far] = down
          14 -> next[down] = near
        }
      }
      val out = ArrayList<Contour>()
      while (next.isNotEmpty()) {
        val start = next.keys.first()
        val points = ArrayList<Float>()
        var at = start
        while (true) {
          val to = next.remove(at) ?: break
          val i = at / 2
          val level = at % 2 == 0
          val a = d[i]
          val b = d[if (level) i + 1 else i + w]
          val t = a / (a - b)
          points += x0 + (i % w + if (level) t else 0f) * cell
          points += y0 + (i / w + if (level) 0f else t) * cell
          at = to
          if (at == start) break
        }
        if (points.size >= 6) out += traced(field, points.toFloatArray(), cell)
      }
      return out
    }

    private fun traced(field: DepthField, p: FloatArray, cell: Float): Contour {
      val n = p.size / 2
      val normals = FloatArray(p.size)
      val e = cell * 0.5f
      for (i in 0 until n) {
        // Twice onto the outline itself, as straight pieces between the sides of a square lie a little beside it.
        for (again in 0..1) {
          val x = p[2 * i]
          val y = p[2 * i + 1]
          val gx = (field.depth(x + e, y) - field.depth(x - e, y)) / (2f * e)
          val gy = (field.depth(x, y + e) - field.depth(x, y - e)) / (2f * e)
          val l = sqrt(gx * gx + gy * gy).coerceAtLeast(1e-4f)
          normals[2 * i] = -gx / l
          normals[2 * i + 1] = -gy / l
          if (again == 0) {
            val by = (field.depth(x, y) / l).coerceIn(-e, e)
            p[2 * i] -= gx / l * by
            p[2 * i + 1] -= gy / l * by
          }
        }
      }
      return Contour(p, normals, FloatArray(n) { Float.MAX_VALUE }, FloatArray(p.size), field)
    }
  }
}

/** A picture laid over triangles: [at] shows what lies at [from], both x and y in turn. */
public class GlassMesh(public val at: FloatArray, public val from: FloatArray, public val index: ShortArray)

/** Coloured triangles: [at] is x and y in turn, [colors] are ARGB and not premultiplied. */
public class LightMesh(public val at: FloatArray, public val colors: IntArray, public val index: ShortArray)

/**
 * A piece of the bent edge. [clip] is where it is seen, three or four points; [map] takes what lies behind the glass to where it is
 * seen: x' = map[0] x + map[2] y + map[4], y' = map[1] x + map[3] y + map[5].
 */
public class Piece(public val clip: FloatArray, public val map: FloatArray)

/** Glass without a shader: its edge as bands of triangles along the outline. Everything here is in px. */
public object GlassMeshes {
  /** Where the bend is cut, as shares of its height: close together where it changes most. */
  private val CUTS = floatArrayOf(0f, 0.015f, 0.05f, 0.11f, 0.2f, 0.32f, 0.48f, 0.7f, 1f)

  /**
   * The bent edge along [c], for the parameters [p] in dp and [density] px to one. Nothing is bent deeper than [most] px.
   * What lies further in is drawn as it is, and this over it.
   */
  public fun lens(c: Contour, p: GlassParameters, density: Float, most: Float, cuts: FloatArray = CUTS): GlassMesh {
    // It begins a px outside, where the outline itself cuts it off smoothly.
    val depths = FloatArray(cuts.size) { if (it == 0) -1f else min(cuts[it] * p.depth * density, most) }
    val at = c.inset(depths)
    val from = FloatArray(at.size)
    for (k in cuts.indices) {
      val bend = (p.source(cuts[k] * p.depth) - cuts[k] * p.depth) * density
      for (i in 0 until c.size) {
        val o = 2 * (k * c.size + i)
        from[o] = at[o] - c.normals[2 * i] * bend
        from[o + 1] = at[o + 1] - c.normals[2 * i + 1] * bend
      }
    }
    return GlassMesh(at, from, bands(c.size, cuts.size))
  }

  /**
   * The same edge in pieces, for content that is no picture but can be drawn again and again: each piece is all of it, moved
   * and stretched by [Piece.map] and seen only within [Piece.clip]. Every piece costs a call, so [c] should be coarse.
   */
  public fun pieces(c: Contour, p: GlassParameters, density: Float, most: Float): List<Piece> {
    val m = lens(c, p, density, most, FEW_CUTS)
    val n = c.size
    val out = ArrayList<Piece>()
    for (k in 0 until FEW_CUTS.size - 1) for (i in 0 until n) {
      val j = (i + 1) % n
      val a = k * n + i
      val b = k * n + j
      // Along a straight side one piece is exact. Round a corner only triangles meet without a step.
      val straight = abs(c.normals[2 * i] - c.normals[2 * j]) + abs(c.normals[2 * i + 1] - c.normals[2 * j + 1]) < 0.02f
      val parts = if (straight) listOf(intArrayOf(a, b, b + n, a + n)) else listOf(intArrayOf(a, b, a + n), intArrayOf(b, b + n, a + n))
      for (q in parts) {
        val at = FloatArray(2 * q.size) { m.at[2 * q[it / 2] + it % 2] }
        val from = FloatArray(2 * q.size) { m.from[2 * q[it / 2] + it % 2] }
        val area = areaOf(at)
        // Too small to be seen, or a line drawn out over an area.
        if (area < 0.5f || areaOf(from) < 0.01f * area) continue
        val map = affine(from, at) ?: continue
        out += Piece(grown(at), map)
      }
    }
    return out
  }

  private val FEW_CUTS = floatArrayOf(0f, 0.06f, 0.2f, 0.48f, 1f)

  /** How far a piece reaches over its neighbours, px, so no seam shows between them. */
  private const val OVER = 0.75f

  private fun areaOf(q: FloatArray): Float {
    val n = q.size / 2
    var a = 0f
    for (i in 0 until n) {
      val j = (i + 1) % n
      a += q[2 * i] * q[2 * j + 1] - q[2 * j] * q[2 * i + 1]
    }
    return abs(a) / 2f
  }

  private fun middle(q: FloatArray, axis: Int): Float {
    var sum = 0f
    for (i in axis until q.size step 2) sum += q[i]
    return sum / (q.size / 2)
  }

  private fun grown(q: FloatArray): FloatArray {
    val x = middle(q, 0)
    val y = middle(q, 1)
    return FloatArray(q.size) {
      val dx = q[it / 2 * 2] - x
      val dy = q[it / 2 * 2 + 1] - y
      val far = sqrt(dx * dx + dy * dy).coerceAtLeast(0.01f)
      q[it] + (if (it % 2 == 0) dx else dy) / far * 2f * OVER
    }
  }

  /** What takes the points of [from] to [to]: exactly for three, as near as it gets for four. Null where they lie on a line. */
  private fun affine(from: FloatArray, to: FloatArray): FloatArray? {
    val mid = floatArrayOf(middle(from, 0), middle(from, 1), middle(to, 0), middle(to, 1))
    var xx = 0f
    var xy = 0f
    var yy = 0f
    val u = FloatArray(2)
    val v = FloatArray(2)
    for (i in 0 until from.size / 2) {
      val x = from[2 * i] - mid[0]
      val y = from[2 * i + 1] - mid[1]
      xx += x * x
      xy += x * y
      yy += y * y
      for (k in 0..1) {
        u[k] += (to[2 * i + k] - mid[2 + k]) * x
        v[k] += (to[2 * i + k] - mid[2 + k]) * y
      }
    }
    val det = xx * yy - xy * xy
    if (det < 1e-3f) return null
    val m = FloatArray(6)
    for (k in 0..1) {
      m[k] = (u[k] * yy - v[k] * xy) / det
      m[k + 2] = (v[k] * xx - u[k] * xy) / det
      m[k + 4] = mid[2 + k] - m[k] * mid[0] - m[k + 2] * mid[1]
    }
    return m
  }

  /** The light along [c], to be added: rim and glow, red, green and blue a little apart. */
  public fun light(c: Contour, p: GlassParameters, density: Float, most: Float): LightMesh {
    val depths =
        (listOf(0f, p.glowWidth * 0.25f, p.glowWidth * 0.5f, p.glowWidth) +
                (if (p.sheen > 0f) listOf(0.0622f, 0.127f, 0.25f, 0.5f, 1f).map { it * p.sheenWidth } else emptyList()) +
                (-1..1).flatMap { w -> (-1..1).map { p.rimDepth + w * p.rimAberration * p.aberration + it * p.rimWidth } })
            .filter { it >= 0f && it * density <= max(most, 1f) }
            .distinct()
            .sorted()
            .toFloatArray()
    return colored(c, p, depths, density) { d, f ->
      // The glow multiplies in the shader. Over what is not known here it adds as much as over a middle grey.
      val glow = 0.6f * p.glow(d, f)
      // Nor is the colour of the glass, which the light takes on.
      val own = 1f + 0.45f * p.rimTint
      val parts = FloatArray(3) { (p.rim(d, f, it - 1) + p.sheen(d, f)) * own + glow }
      val a = parts.max().coerceIn(0f, 1f)
      if (a <= 0f) 0 else argb(a, parts[0] / a, parts[1] / a, parts[2] / a)
    }
  }

  /** The dark line on the outline along [c]. */
  public fun hairline(c: Contour, p: GlassParameters, density: Float): LightMesh {
    val w = max(p.hairlineWidth, 0.5f / density)
    val q = p.copy(hairlineWidth = w)
    val strength = p.hairlineWidth / w
    return colored(c, p, floatArrayOf(p.hairlineDepth - w, p.hairlineDepth, p.hairlineDepth + w), density) { d, f -> argb(q.hair(d, f) * strength, 0f, 0f, 0f) }
  }

  /** The soft shadow around [c], to be drawn moved down and only outside of the glass. */
  public fun shadow(c: Contour, p: GlassParameters, density: Float): LightMesh {
    // As far inwards as it is moved down, so that it begins at the glass there too.
    val depths = FloatArray(8) { if (it == 7) p.shadowOffset + 1f else -p.shadowRadius * 1.5f * (6 - it) / 6f }
    return colored(c, p, depths, density) { d, _ ->
      val o = -min(d, 0f) / max(p.shadowRadius, 0.01f)
      val a = if (d <= depths[0]) 0f else p.shadowOpacity * p.shadow * exp(-2f * o * o)
      argb(a, 0f, 0f, 0f)
    }
  }

  /** The colour of one shape around it, [c] being its own outline: it fades out within [fade] px. ARGB. */
  public fun tint(c: Contour, argb: Int, fade: Float): LightMesh {
    val steps = 8
    val a = (argb ushr 24) / 255f
    val depths = FloatArray(steps + 1) { -fade * (steps - it) / steps }
    val colors = IntArray(c.size * depths.size) {
      val s = ((steps - it / c.size) / steps.toFloat()).pow(1.1f)
      val on = a * (1f - s * s * s * (s * (s * 6f - 15f) + 10f))
      ((on * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (argb and 0xFFFFFF)
    }
    return LightMesh(c.inset(depths), colors, bands(c.size, depths.size))
  }

  private inline fun colored(
      c: Contour,
      p: GlassParameters,
      depths: FloatArray,
      density: Float,
      color: (Float, Float) -> Int,
  ): LightMesh {
    val at = c.inset(FloatArray(depths.size) { depths[it] * density })
    val colors = IntArray(at.size / 2)
    for (k in depths.indices) for (i in 0 until c.size) {
      colors[k * c.size + i] = color(depths[k], p.facing(c.normals[2 * i], c.normals[2 * i + 1]))
    }
    return LightMesh(at, colors, bands(c.size, depths.size))
  }

  private fun argb(a: Float, r: Float, g: Float, b: Float): Int {
    fun byte(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (byte(a) shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
  }

  /** Two triangles between each two points and each two depths. */
  private fun bands(n: Int, rows: Int): ShortArray {
    require(n * rows <= 65536) { "too many points" }
    val index = ShortArray(6 * n * (rows - 1))
    var q = 0
    for (k in 0 until rows - 1) for (i in 0 until n) {
      val a = k * n + i
      val b = k * n + (i + 1) % n
      for (v in intArrayOf(a, b, a + n, b, b + n, a + n)) index[q++] = v.toShort()
    }
    return index
  }
}
