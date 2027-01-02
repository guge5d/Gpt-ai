/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.sample

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Shows something in a window and takes a picture of it, as the GPU of a device would draw it. */
class Stage(content: @Composable () -> Unit) {
  private val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
  val activity: ComponentActivity = controller.get()

  // Compose keeps the frame clock of the first test of a process, which has stopped by the next. So there is one for each.
  private val clock = BroadcastFrameClock()
  private val scope = CoroutineScope(clock + Dispatchers.Unconfined)
  private val recomposer = Recomposer(scope.coroutineContext)
  private var now = 0L

  init {
    scope.launch { recomposer.runRecomposeAndApplyChanges() }
    activity.setContent(recomposer, content)
    controller.start().resume().visible()
    pass(100)
  }

  /** Lets [ms] of the clock go by, frame by frame. */
  fun pass(ms: Long) {
    repeat((ms / 16).toInt().coerceAtLeast(1)) {
      Snapshot.sendApplyNotifications()
      now += 16_000_000L
      clock.sendFrame(now)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }
  }

  /** A finger at [x], [y] px. */
  fun touch(action: Int, x: Float, y: Float) {
    val e = MotionEvent.obtain(now / 1_000_000, now / 1_000_000, action, x, y, 0)
    activity.dispatchTouchEvent(e)
    e.recycle()
  }

  /** One frame of a film with [rate] of them a second, into [b]: no other time goes by. */
  fun frame(b: Bitmap, rate: Int) {
    Snapshot.sendApplyNotifications()
    now += 1_000_000_000L / rate
    clock.sendFrame(now)
    Snapshot.sendApplyNotifications()
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos(1_000_000_000L / rate))
    var result = -1
    PixelCopy.request(activity.window, b, { result = it }, Handler(Looper.getMainLooper()))
    shadowOf(Looper.getMainLooper()).idle()
    assertEquals(PixelCopy.SUCCESS, result)
  }

  fun picture(): Bitmap {
    val v = activity.window.decorView
    val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    var result = -1
    PixelCopy.request(activity.window, b, { result = it }, Handler(Looper.getMainLooper()))
    pass(50)
    assertEquals(PixelCopy.SUCCESS, result)
    return b
  }

  fun close() {
    controller.pause().stop().destroy()
    recomposer.cancel()
    scope.cancel()
  }
}

/** How different two pictures are within a rectangle, 0 to 255. */
fun difference(a: Bitmap, b: Bitmap, l: Int, t: Int, r: Int, d: Int): Double {
  var sum = 0L
  for (y in t until d) for (x in l until r) {
    val p = a.getPixel(x, y)
    val q = b.getPixel(x, y)
    for (s in listOf(0, 8, 16)) sum += kotlin.math.abs((p shr s and 255) - (q shr s and 255))
  }
  return sum / (3.0 * (r - l) * (d - t))
}
