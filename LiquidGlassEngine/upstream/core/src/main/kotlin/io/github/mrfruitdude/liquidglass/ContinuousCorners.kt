/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass

/**
 * A rectangle whose corners bend in gradually, as a path of lines and curves: for clipping, or for a fill beside the glass.
 * The glass itself has its own outline, which is the same to within a px or so.
 */
public object ContinuousCorners {
  /** Takes the path, one call per piece. */
  public interface Sink {
    /** Starts at a point. */
    public fun moveTo(x: Float, y: Float)

    /** A straight line to a point. */
    public fun lineTo(x: Float, y: Float)

    /** A cubic curve with two control points. */
    public fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)

    /** Back to the start. */
    public fun close()
  }

  /** Where the curve of a corner begins, in radii from the corner. */
  public const val REACH: Float = 1.52866483f

  /** One corner as three curves, in radii: along the edge it starts on, and away from it. */
  private val CORNER =
      floatArrayOf(
          1.08849296f, 0f, 0.86840694f, 0f, 0.63149379f, 0.07491139f, //
          0.37282383f, 0.16905956f, 0.16905956f, 0.37282383f, 0.07491139f, 0.63149379f, //
          0f, 0.86840694f, 0f, 1.08849296f, 0f, REACH)

  /** A rectangle of [w] x [h] from 0, 0 with corners of [radius]. Where the corners would meet, they begin later. */
  public fun trace(w: Float, h: Float, radius: Float, to: Sink) {
    val r = minOf(radius, w / 2f, h / 2f).coerceAtLeast(0.01f)
    val room = minOf(REACH, minOf(w, h) / 2f / r)
    fun near(c: Float) = (if (c <= 1f) c else 1f + (c - 1f) * (room - 1f) / (REACH - 1f)) * r
    to.moveTo(near(REACH), 0f)
    for (corner in 0..3) {
      fun x(a: Float, b: Float) = when (corner) { 0 -> w - near(a); 1 -> w - near(b); 2 -> near(a); else -> near(b) }
      fun y(a: Float, b: Float) = when (corner) { 0 -> near(b); 1 -> h - near(a); 2 -> h - near(b); else -> near(a) }
      to.lineTo(x(REACH, 0f), y(REACH, 0f))
      for (i in CORNER.indices step 6) {
        to.cubicTo(
            x(CORNER[i], CORNER[i + 1]), y(CORNER[i], CORNER[i + 1]),
            x(CORNER[i + 2], CORNER[i + 3]), y(CORNER[i + 2], CORNER[i + 3]),
            x(CORNER[i + 4], CORNER[i + 5]), y(CORNER[i + 4], CORNER[i + 5]))
      }
    }
    to.close()
  }
}
