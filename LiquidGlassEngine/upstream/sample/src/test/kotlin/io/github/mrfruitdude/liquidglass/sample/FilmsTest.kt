/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.sample

import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mrfruitdude.liquidglass.compose.Circle
import io.github.mrfruitdude.liquidglass.compose.Edge
import io.github.mrfruitdude.liquidglass.compose.Glass
import io.github.mrfruitdude.liquidglass.compose.GlassEffectContainer
import io.github.mrfruitdude.liquidglass.compose.GlassScene
import io.github.mrfruitdude.liquidglass.compose.RoundedRectangle
import io.github.mrfruitdude.liquidglass.compose.ScrollEdgeEffectStyle
import io.github.mrfruitdude.liquidglass.compose.glassEffect
import io.github.mrfruitdude.liquidglass.compose.glassEffectID
import io.github.mrfruitdude.liquidglass.compose.rememberGlassNamespace
import io.github.mrfruitdude.liquidglass.compose.scrollEdgeEffectStyle
import java.io.BufferedOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Makes the films of the README, frame by frame, with this app's own code as Android 15 draws it: `./gradlew
 * :sample:testDebugUnitTest --tests '*FilmsTest*' -Pfilms=docs/films`, then
 * `scripts/films.sh` for the previews and the demo. Needs ffmpeg. Without `-Pfilms` it does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FilmsTest {
  private val folder = System.getProperty("films")?.takeIf { it.isNotEmpty() }?.let(::File)

  /** A film under way: [at] is its time in seconds, and a finger may be on it. */
  private inner class Film(private val stage: Stage, private val w: Int, private val h: Int, private val out: BufferedOutputStream) {
    private val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val px = IntArray(w * h)
    private val rgb = ByteArray(w * h * 3)
    var finger = Offset.Zero

    /** Lets [seconds] go by. [each] is told how far they are, from 0 to 1. */
    fun run(seconds: Double, each: (Float) -> Unit = {}) {
      val n = (seconds * RATE).toInt()
      for (i in 1..n) {
        each(i / n.toFloat())
        stage.frame(b, RATE)
        b.getPixels(px, 0, w, 0, 0, w, h)
        for (k in px.indices) for (c in 0..2) rgb[3 * k + c] = (px[k] shr (16 - 8 * c)).toByte()
        out.write(rgb)
      }
    }

    private fun touch(action: Int, at: Offset) {
      finger = at
      tip = if (action == MotionEvent.ACTION_UP) null else at
      stage.touch(action, at.x * 2f, at.y * 2f)
    }

    fun down(x: Float, y: Float) = touch(MotionEvent.ACTION_DOWN, Offset(x, y))

    fun up() = touch(MotionEvent.ACTION_UP, finger)

    fun tap(x: Float, y: Float) {
      down(x, y)
      run(0.1)
      up()
    }

    fun drag(x: Float, y: Float, seconds: Double) {
      val from = finger
      run(seconds) { touch(MotionEvent.ACTION_MOVE, from + (Offset(x, y) - from) * soft(it)) }
    }
  }

  /** Where the finger is, dp. */
  private var tip by mutableStateOf<Offset?>(null)

  private fun soft(t: Float) = (0.5f - 0.5f * cos(t * PI)).toFloat()

  private fun film(name: String, w: Int, h: Int, content: @Composable BoxScope.() -> Unit, act: Film.() -> Unit) {
    assumeTrue(folder != null)
    folder!!.mkdirs()
    RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-xhdpi")
    tip = null
    val stage = Stage {
      Box(Modifier.fillMaxSize()) {
        content()
        Canvas(Modifier.fillMaxSize()) {
          val at = tip ?: return@Canvas
          drawCircle(Color.White.copy(alpha = 0.35f), 15.dp.toPx(), at * density)
          drawCircle(Color.Black.copy(alpha = 0.25f), 15.dp.toPx(), at * density, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
      }
    }
    val log = File.createTempFile("ffmpeg", ".log")
    val p =
        ProcessBuilder(
                "ffmpeg", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "${2 * w}x${2 * h}", "-r", "$RATE", "-i", "-", "-an", "-c:v", "libx264",
                "-preset", "slow", "-crf", "16", "-pix_fmt", "yuv420p", "-movflags", "+faststart", File(folder, "$name.mp4").path)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
    BufferedOutputStream(p.outputStream, 1 shl 20).use { Film(stage, 2 * w, 2 * h, it).act() }
    assertEquals(log.readText().takeLast(600), 0, p.waitFor())
    stage.close()
  }

  /** Two buttons of other colours come together, become one and part again. */
  @Test
  fun merge() {
    var gap by mutableFloatStateOf(70f)
    film("merge", 640, 360, {
      GlassScene({ Picture(Scene.Dunes) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.align(Alignment.Center), spacing = 40.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
            Box(Modifier.glassEffect(Glass.clear.tint(Color(0x8CFF7A45)), Circle).size(112.dp), contentAlignment = Alignment.Center) { SignOf(Sign.Back, size = 40.dp) }
            Box(Modifier.glassEffect(Glass.clear.tint(Color(0x8C5B6CFF)), Circle).size(112.dp), contentAlignment = Alignment.Center) { SignOf(Sign.Next, size = 40.dp) }
          }
        }
      }
    }) {
      run(0.5)
      run(2.0) { gap = 70f - 70f * soft(it) }
      run(0.4)
      run(1.6) { gap = 70f * soft(it) }
      run(0.3)
    }
  }

  /** Buttons come out of a button and go back into it. */
  @Test
  fun morph() {
    var more by mutableStateOf(false)
    film("morph", 640, 360, {
      val names = rememberGlassNamespace()
      GlassScene({ Picture(Scene.City) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(86.dp, 132.dp), spacing = 40.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Box(Modifier.glassEffect(Glass.clear, Circle).glassEffectID("more", names).size(96.dp).clickable(null, null) { more = !more }, contentAlignment = Alignment.Center) {
              SignOf(if (more) Sign.More else Sign.Plus, size = 38.dp)
            }
            if (more) for (s in listOf(Sign.Back, Sign.Play, Sign.Next)) {
              Box(Modifier.glassEffect(Glass.clear, Circle).glassEffectID(s, names).size(96.dp), contentAlignment = Alignment.Center) { SignOf(s, size = 38.dp) }
            }
          }
        }
      }
    }) {
      for (i in 0..1) {
        run(0.4)
        tap(134f, 180f)
        run(1.5)
      }
    }
  }

  /** A lens of glass is dragged over lines of text, and pressed. */
  @Test
  fun lens() {
    var at by mutableStateOf(Offset(60f, 60f))
    film("lens", 640, 360, {
      GlassScene({ Picture(Scene.Letters) }, Modifier.fillMaxSize()) {
        Box(Modifier.offset(at.x.dp, at.y.dp).glassEffect(Glass.crystal.interactive(), RoundedRectangle(44.dp)).size(230.dp, 150.dp).clickable(null, null) {})
      }
    }) {
      run(0.3)
      val from = at
      down(175f, 135f)
      run(0.4)
      for (to in listOf(Offset(330f, 100f), Offset(200f, 90f), Offset(60f, 60f))) {
        val was = at
        run(1.1) { at = was + (to - was) * soft(it); tip = at - from + Offset(175f, 135f) }
      }
      finger = Offset(175f, 135f)
      up()
      run(0.6)
    }
  }

  /** Each setting goes there and back again. */
  @Test
  fun tune() {
    var glass by mutableStateOf(Glass.clear.frosting(1.dp))
    var name by mutableStateOf(Setting.lensing)
    film("tune", 640, 360, {
      GlassScene({ Picture(Scene.Orchard) }, Modifier.fillMaxSize()) {
        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.glassEffect(glass, RoundedRectangle(48.dp)).size(270.dp, 180.dp))
          Box(Modifier.width(250.dp).clip(RoundedRectangle(22.dp)).background(Color(0xB3141018)).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column {
              for (s in FILM) Box(Modifier.background(if (s == name) Color(0x24FFFFFF) else Color.Transparent, RoundedRectangle(12.dp)).padding(horizontal = 4.dp)) {
                val v = s.read(glass.parameters)
                Knob(s.name, v, s.range, s.read(Glass.clear.parameters), s.shown(v)) {}
              }
            }
          }
        }
      }
    }) {
      run(0.3)
      for ((s, to) in FILM.zip(listOf(2f, 30f, 0.4f, 14f, 2f))) {
        name = s
        val v = s.read(glass.parameters)
        run(0.8) { glass = s.set(glass, v + (to - v) * soft(it)) }
        run(0.15)
        run(0.6) { glass = s.set(glass, to + (v - to) * soft(it)) }
      }
      run(0.2)
    }
  }

  /** Glass over a list that scrolls, with a press on it. */
  @Test
  fun scroll() {
    lateinit var state: ScrollState
    film("scroll", 640, 360, {
      state = androidx.compose.foundation.rememberScrollState()
      GlassScene({
        Column(
            Modifier.fillMaxSize().background(Color(0xFF10131F)).scrollEdgeEffectStyle(ScrollEdgeEffectStyle.soft, setOf(Edge.Bottom), 120.dp).verticalScroll(state)
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 130.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
          for (i in 0..8) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (k in 0..1) {
              val scene = Scene.entries[(i * 2 + k + i / 2) % 4]
              Box(Modifier.weight(1f).height(170.dp).clip(RoundedRectangle(26.dp))) { Picture(scene) }
            }
          }
        }
      }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp), spacing = 24.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (s in listOf(Sign.Back, Sign.Play, Sign.Next)) {
              Box(Modifier.glassEffect(Glass.clear.interactive(), Circle).size(76.dp).clickable(null, null) {}, contentAlignment = Alignment.Center) { SignOf(s, size = 32.dp) }
            }
          }
        }
      }
    }) {
      run(0.3)
      var last = 0f
      fun roll(by: Float, seconds: Double) {
        last = 0f
        run(seconds) { val to = by * soft(it); state.dispatchRawDelta(to - last); last = to }
      }
      roll(1700f, 2.6)
      down(320f, 292f)
      run(0.55)
      drag(332f, 286f, 0.4)
      up()
      run(0.6)
      roll(-1700f, 2.2)
    }
  }

  private companion object {
    const val RATE = 60
    val FILM = listOf(Setting.lensing, Setting.depth, Setting.aberration, Setting.frosting, Setting.highlight)
  }
}
