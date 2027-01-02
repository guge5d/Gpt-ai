/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How pieces of glass part and join, as functions of the seconds since. Fitted to the motion of the same thing on a current
 * desktop system: what comes grows out of the piece next to it, and what goes returns into that.
 *
 * If the piece next to it stays where it is, it first swells and leans towards the new one, which rides along inside as a
 * small seed, and lets go of it after [WAIT]. If it has to make room anyway, both part at once.
 */
public object GlassMotion {
  /** So long a piece that stays in its place holds on to what comes out of it. */
  public const val WAIT: Float = 0.305f

  /** Of several, each is let go of so much later than the one before. */
  public const val WAIT_BETWEEN: Float = 0.045f

  /** After this many seconds everything rests. */
  public const val LENGTH: Float = 1.1f

  /** What comes begins with this share of its size, and what goes ends with it. */
  public const val SEED: Float = 0.2f

  /** Glass that comes by itself is this many times as large at first. */
  public const val LOOSE: Float = 1.2f

  private const val DAMPING = 0.71f
  private const val STIFFNESS = 163f
  private const val STEP = 0.04f

  /** How far something has grown, 0 to 1 and a little beyond: a spring that overshoots by a twenty-fifth. */
  public fun grow(t: Float): Float {
    if (t <= 0f) return 0f
    val o = sqrt(STIFFNESS)
    val od = o * sqrt(1f - DAMPING * DAMPING)
    return 1f - exp(-DAMPING * o * t) * (cos(od * t) + DAMPING * o / od * sin(od * t))
  }

  /** How far something has settled that only moves or fades, 0 to 1: a spring that never overshoots. */
  public fun settle(t: Float): Float {
    if (t <= 0f) return 0f
    val o = 12.566f * t
    return 1f - (1f + o) * exp(-o)
  }

  /** By how much a side of [size] dp grows and swings back while something comes out of it or returns, dp. */
  public fun swell(t: Float, size: Float, level: Boolean): Float = 0.25f * min(size, 80f) * at(if (level) WIDTH else HEIGHT, t)

  /** How far a piece that stays leans towards what comes out of it, whose middle will be [distance] dp away, dp. */
  public fun lean(t: Float, distance: Float): Float = at(LEAN, t) + distance * at(LEAN_PER_DP, t)

  /** How far a piece has made room, 0 to 1. */
  public fun makeRoom(t: Float): Float = at(ROOM, t)

  /** How far the middle of what comes has got, 0 to 1, if the piece it comes out of makes room. */
  public fun part(t: Float): Float = at(PART, t)

  private fun at(table: FloatArray, t: Float): Float {
    val x = (t / STEP).coerceIn(0f, table.size - 1f)
    val i = min(x.toInt(), table.size - 2)
    val f = x - i
    // Through all points without a corner at any.
    val p = table[max(i - 1, 0)]
    val q = table[i]
    val r = table[i + 1]
    val v = table[min(i + 2, table.size - 1)]
    return q + 0.5f * f * (r - p + f * (2f * p - 5f * q + 4f * r - v + f * (3f * (q - r) + v - p)))
  }

  // Every 0.04 s. The first two are shares of the most that a side grows by.
  private val WIDTH =
      floatArrayOf(
          0.000f, 0.108f, 0.417f, 0.730f, 0.947f, 0.972f, 0.757f, 0.446f, 0.147f,
          -0.069f, -0.191f, -0.227f, -0.196f, -0.133f, -0.070f, -0.014f, 0.022f, 0.040f,
          0.052f, 0.044f, 0.033f, 0.014f, 0.005f, 0f, 0f, 0f)
  private val HEIGHT =
      floatArrayOf(
          0.000f, 0.108f, 0.417f, 0.730f, 0.933f, 0.842f, 0.584f, 0.295f, 0.057f,
          -0.092f, -0.156f, -0.152f, -0.116f, -0.073f, -0.032f, -0.004f, 0.013f, 0.019f,
          0.020f, 0.020f, 0.013f, 0.007f, 0.000f, 0f, 0f, 0f)
  private val LEAN =
      floatArrayOf(
          0.000f, 0.613f, 2.217f, 4.775f, 6.200f, 7.200f, 6.304f, 4.392f, 2.038f,
          0.300f, -0.829f, -1.238f, -1.358f, -1.123f, -0.500f, -0.200f, 0.300f, 0.200f,
          0.200f, 0.338f, 0.192f, 0.023f, 0.131f, 0f, 0f, 0f)
  private val LEAN_PER_DP =
      floatArrayOf(
          0.000f, 0.003f, 0.015f, 0.059f, 0.108f, 0.129f, 0.122f, 0.102f, 0.081f,
          0.059f, 0.042f, 0.027f, 0.018f, 0.012f, 0.005f, 0.003f, -0.002f, 0.000f,
          0.000f, -0.002f, -0.001f, -0.000f, -0.002f, 0f, 0f, 0f)
  private val ROOM =
      floatArrayOf(
          0.000f, 0.051f, 0.169f, 0.290f, 0.409f, 0.529f, 0.660f, 0.783f, 0.883f,
          0.952f, 0.993f, 1.012f, 1.015f, 1.012f, 1.004f, 1.003f, 0.995f, 0.992f,
          0.990f, 0.992f, 0.995f, 0.998f, 1.000f, 1f, 1f, 1f)
  private val PART =
      floatArrayOf(
          0.000f, 0.107f, 0.387f, 0.668f, 0.899f, 1.042f, 1.096f, 1.089f, 1.059f,
          1.025f, 0.999f, 0.985f, 0.983f, 0.986f, 0.990f, 0.997f, 1.005f, 1.008f,
          1.010f, 1.008f, 1.005f, 1.003f, 1.000f, 1f, 1f, 1f)
}
