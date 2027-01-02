/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isOutOfBounds
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// How interactive glass answers a finger. It grows, lights up from under the finger, leans the way it is dragged, and springs
// back once let go. All of it is read while drawing only, and nothing runs while nobody touches.

private const val GROW_MS = 125
private const val SPREAD_MS = 240
private const val FADE_MS = 280

/** Half of the light is gone after a third of the time. */
private val EASE = CubicBezierEasing(0.2f, 0.6f, 0.4f, 1f)

/** Overshoots by a twentieth of the way and rests after 0.4 s. */
private val BACK = spring<Float>(dampingRatio = 0.7f, stiffness = 380f)

/** How far glass moves towards the finger, and how much it stretches that way, in parts of its size. */
private const val LEAN = 0.07f
private const val STRETCH = 0.05f

/** Glass grows by this many dp each way, but never by more than this share: a button by a sixth, a card hardly. */
private const val GROWS_DP = 8f
private const val GROWS_MOST = 0.17f

private val AS_IT_IS = GlassTouch.Shape(1f, 1f, 0f, 0f)

/** One finger on one piece of glass. */
internal class GlassTouch(private val scope: CoroutineScope) {
  /** 1 is fully grown. A little under 0 while it springs back. */
  private val press = Animatable(0f)
  private val glow = Animatable(0f)

  /** Where the finger is, in px of what it touches. */
  private var at by mutableStateOf(Offset.Zero)

  /** Which way it was dragged: 1 is half the width or height. */
  private var lean by mutableStateOf(Offset.Zero)
  private var from = Offset.Zero

  /** The light had spread this far when the finger left: it fades where it is. */
  private var spread = 0f
  private var job: Job? = null

  val shine: Float
    get() = glow.value

  val pressed: Float
    get() = press.value

  val reached: Float
    get() = maxOf(glow.value, spread)

  val finger: Offset
    get() = at

  fun down(position: Offset) {
    from = position
    at = position
    lean = Offset.Zero
    spread = 0f
    job?.cancel()
    job =
        scope.launch {
          launch { glow.animateTo(1f, tween(SPREAD_MS, easing = EASE)) }
          press.animateTo(1f, tween(GROW_MS, easing = EASE))
        }
  }

  fun move(position: Offset, width: Int, height: Int) {
    at = position
    if (width <= 0 || height <= 0) return
    val by = position - from
    lean = Offset((2f * by.x / width).coerceIn(-1f, 1f), (2f * by.y / height).coerceIn(-1f, 1f))
  }

  /** The finger is gone. After a [tap], however quick, it still grows all the way first. */
  fun up(tap: Boolean) {
    job?.cancel()
    job =
        scope.launch {
          if (tap && press.value < 1f) {
            val left = (GROW_MS * (1f - press.value)).roundToInt().coerceIn(0, GROW_MS)
            val light = launch { glow.animateTo(maxOf(glow.value, 0.7f), tween(left)) }
            press.animateTo(1f, tween(left))
            light.join()
          }
          spread = glow.value
          launch { glow.animateTo(0f, tween(FADE_MS, easing = EASE)) }
          press.animateTo(0f, BACK)
        }
  }

  /** How something is scaled about its middle and moved right now. */
  class Shape(val sx: Float, val sy: Float, val x: Float, val y: Float)

  /** For something of [w] x [h] px that grows [growth] times as much as usual. */
  fun shape(w: Float, h: Float, density: Float, growth: Float): Shape {
    val p = press.value
    if (p == 0f || growth <= 0f || w <= 0f || h <= 0f) return AS_IT_IS
    val k = 1f + minOf(GROWS_MOST, 2f * GROWS_DP * density / maxOf(w, h)) * p * growth
    val l = lean
    return Shape(
        k + STRETCH * (abs(l.x) - abs(l.y)) * p, k + STRETCH * (abs(l.y) - abs(l.x)) * p, LEAN * l.x * p * w, LEAN * l.y * p * h)
  }
}

/**
 * Tells [touch] of a finger from the moment it lands until it lifts, leaves, or somebody else takes it. Takes nothing itself,
 * so a `clickable` further in works as ever.
 */
internal suspend fun PointerInputScope.feel(touch: GlassTouch) = awaitEachGesture {
  val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
  touch.down(down.position)
  var tap = false
  try {
    while (true) {
      val e = awaitPointerEvent(PointerEventPass.Final)
      if (e.changes.none { it.pressed }) {
        tap = true
        break
      }
      // The clickable takes the landing itself; anything taken later is a swipe or a hold further out.
      if (e.changes.any { it.changedToDownIgnoreConsumed() }) continue
      if (e.changes.any { it.isConsumed || it.isOutOfBounds(size, Size.Zero) }) break
      e.changes.firstOrNull { it.id == down.id }?.let { touch.move(it.position, size.width, size.height) }
    }
  } finally {
    touch.up(tap)
  }
}
