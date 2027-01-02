/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Bitmap
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Pictures, blurred once and kept as long as the picture is. A blurred picture has no fine detail, so it is a small one. */
internal object SoftPictures {
  private val made = WeakHashMap<Bitmap, HashMap<Int, Bitmap>>()

  /** Three passes over 5 pixels blur by this many of them. */
  private const val SIGMA = 2.45f

  /** [picture], blurred by [sigma] px of the [width] x [height] px that it fills. */
  @Synchronized
  fun of(picture: Bitmap, width: Float, height: Float, sigma: Float): Bitmap {
    // Px of the screen to one of the picture as it is shown.
    val shown = maxOf(width / picture.width, height / picture.height)
    val w = (picture.width * shown * SIGMA / sigma.coerceAtLeast(0.1f)).roundToInt().coerceIn(1, picture.width)
    if (w >= picture.width && sigma < 1f) return picture
    // Sizes close to each other share one.
    val step = (w + 7) / 8 * 8
    return made.getOrPut(picture) { HashMap() }.getOrPut(step) { soften(picture, step.coerceAtMost(picture.width), 2) }
  }

  /** [b] made [w] px wide and blurred by three passes of 2 x [reach] + 1 px. */
  fun soften(b: Bitmap, w: Int, reach: Int): Bitmap {
    val h = (w * b.height / b.width).coerceAtLeast(1)
    var s = if (b.config != Bitmap.Config.ARGB_8888) b.copy(Bitmap.Config.ARGB_8888, false) else b
    // Halved step by step: one large step would skip most of the pixels.
    while (s.width / 2 > w) s = Bitmap.createScaledBitmap(s, s.width / 2, (s.height / 2).coerceAtLeast(1), true)
    s = Bitmap.createScaledBitmap(s, w, h, true)
    val px = IntArray(w * h)
    s.getPixels(px, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    for (again in 0..2) {
      box(px, tmp, w, h, 1, w, reach)
      box(tmp, px, h, w, w, 1, reach)
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
  }

  /** The mean over 2 x [reach] + 1 pixels along lines of [n] pixels, [step] apart, for [lines] lines, [next] apart. */
  private fun box(from: IntArray, to: IntArray, n: Int, lines: Int, step: Int, next: Int, reach: Int) {
    val m = 2 * reach + 1
    for (l in 0 until lines) for (i in 0 until n) {
      var r = 0
      var g = 0
      var b = 0
      for (k in -reach..reach) {
        val c = from[l * next + (i + k).coerceIn(0, n - 1) * step]
        r += c shr 16 and 255
        g += c shr 8 and 255
        b += c and 255
      }
      to[l * next + i * step] = (0xFF shl 24) or (r / m shl 16) or (g / m shl 8) or b / m
    }
  }
}
