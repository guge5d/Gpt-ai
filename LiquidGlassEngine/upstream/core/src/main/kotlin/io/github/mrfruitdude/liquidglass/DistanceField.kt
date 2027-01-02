/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How deep each pixel lies inside any outline, worked out from a picture of it: glass in the shape of letters, or of
 * whatever a path can draw.
 *
 * @property width in px
 * @property height in px
 * @property depths row by row, in px, positive inside and negative outside
 */
public class DistanceField(public val width: Int, public val height: Int, public val depths: FloatArray) : DepthField {
  /** The depth at [x], [y], with a pixel's own value in its middle, and smooth between them. */
  override fun depth(x: Float, y: Float): Float {
    val px = (x - 0.5f).coerceIn(0f, width - 1f)
    val py = (y - 0.5f).coerceIn(0f, height - 1f)
    val x0 = px.toInt()
    val y0 = py.toInt()
    val x1 = min(x0 + 1, width - 1)
    val y1 = min(y0 + 1, height - 1)
    val tx = px - x0
    val ty = py - y0
    val a = depths[y0 * width + x0] * (1 - tx) + depths[y0 * width + x1] * tx
    val b = depths[y1 * width + x0] * (1 - tx) + depths[y1 * width + x1] * tx
    return a * (1 - ty) + b * ty
  }

  /** Makes them. */
  public companion object {
    private const val FAR = 1e10f

    /**
     * The field of what [cover] fills, row by row, 0 is not at all and 1 a whole pixel. Leave a few empty pixels around
     * it. Corners that point outwards are rounded by [round] px, which must be less than half of the thinnest stroke.
     */
    public fun of(cover: FloatArray, width: Int, height: Int, round: Float = 0f): DistanceField {
      require(cover.size == width * height) { "${cover.size} is not $width x $height" }
      var deep = depth(cover, width, height)
      if (round > 0f) {
        // What a disc of this size reaches inside the shape: that rounds the corners and leaves the notches sharp.
        for (i in deep.indices) deep[i] = (deep[i] - round + 0.5f).coerceIn(0f, 1f)
        deep = depth(deep, width, height)
        for (i in deep.indices) deep[i] += round
      }
      for (i in deep.indices) deep[i] = deep[i].coerceIn(-500f, 500f)
      return DistanceField(width, height, smooth(deep, width, height))
    }

    /**
     * The distance to the edge of what [cover] fills, positive inside. Each pixel looks for the nearest one that the edge
     * runs through; how much of that is covered says where in it.
     */
    private fun depth(cover: FloatArray, w: Int, h: Int): FloatArray {
      val far = FloatArray(cover.size)
      for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x
        val a = cover[i]
        val edge =
            if (a >= 1f)
                (x > 0 && cover[i - 1] <= 0f) || (x < w - 1 && cover[i + 1] <= 0f) ||
                    (y > 0 && cover[i - w] <= 0f) || (y < h - 1 && cover[i + w] <= 0f)
            else a > 0f
        far[i] = if (edge) 0f else FAR
      }
      val near = nearest(far, w, h)
      return FloatArray(cover.size) {
        val e = cover[near[it]] - 0.5f
        val d = sqrt(far[it])
        if (cover[it] >= 0.5f) d + e else e - d
      }
    }

    /**
     * Turns [g], 0 at the pixels looked for and [FAR] elsewhere, into squared distances to them, and returns which one it
     * is. After Felzenszwalb and Huttenlocher: first down, then across.
     */
    private fun nearest(g: FloatArray, w: Int, h: Int): IntArray {
      val n = max(w, h)
      val f = FloatArray(n)
      val v = IntArray(n)
      val z = FloatArray(n + 1)
      val at = IntArray(n)
      val row = IntArray(w)
      val near = IntArray(g.size)
      for (x in 0 until w) {
        line(g, x, w, h, f, v, z, at)
        for (y in 0 until h) near[y * w + x] = at[y]
      }
      for (y in 0 until h) {
        line(g, y * w, 1, w, f, v, z, at)
        near.copyInto(row, 0, y * w, y * w + w)
        for (x in 0 until w) near[y * w + x] = row[at[x]] * w + at[x]
      }
      return near
    }

    private fun line(g: FloatArray, from: Int, step: Int, n: Int, f: FloatArray, v: IntArray, z: FloatArray, at: IntArray) {
      for (q in 0 until n) f[q] = g[from + q * step]
      var k = 0
      v[0] = 0
      z[0] = -1e20f
      z[1] = 1e20f
      for (q in 1 until n) {
        var s: Float
        while (true) {
          val r = v[k]
          s = (f[q] - f[r] + (q * q - r * r)) / (2 * (q - r))
          // The first one starts below anything s can be, so k stays in range.
          if (s > z[k]) break
          k--
        }
        k++
        v[k] = q
        z[k] = s
        z[k + 1] = 1e20f
      }
      k = 0
      for (q in 0 until n) {
        while (z[k + 1] < q) k++
        val d = q - v[k]
        g[from + q * step] = d * d + f[v[k]]
        at[q] = v[k]
      }
    }

    /** Takes the last ripple out of slanted edges: 1 4 6 4 1, both ways. */
    private fun smooth(g: FloatArray, w: Int, h: Int): FloatArray {
      val t = FloatArray(g.size)
      for (y in 0 until h) for (x in 0 until w) {
        val o = y * w
        t[o + x] =
            (g[o + max(x - 2, 0)] + g[o + min(x + 2, w - 1)] + 4f * (g[o + max(x - 1, 0)] + g[o + min(x + 1, w - 1)]) +
                6f * g[o + x]) / 16f
      }
      for (y in 0 until h) for (x in 0 until w) {
        g[y * w + x] =
            (t[max(y - 2, 0) * w + x] + t[min(y + 2, h - 1) * w + x] +
                4f * (t[max(y - 1, 0) * w + x] + t[min(y + 1, h - 1) * w + x]) + 6f * t[y * w + x]) / 16f
      }
      return g
    }
  }
}
