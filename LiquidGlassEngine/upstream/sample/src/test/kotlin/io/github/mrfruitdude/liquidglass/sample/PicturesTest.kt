/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.sample

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mrfruitdude.liquidglass.compose.Glass
import io.github.mrfruitdude.liquidglass.compose.GlassDebug
import io.github.mrfruitdude.liquidglass.compose.GlassScene
import io.github.mrfruitdude.liquidglass.compose.RoundedRectangle
import io.github.mrfruitdude.liquidglass.compose.ScrollEdgeEffectStyle
import io.github.mrfruitdude.liquidglass.compose.glassEffect
import io.github.mrfruitdude.liquidglass.engine.GlassTechnique
import java.io.File
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Takes the pictures of the README: of this app's own code, drawn as Android 15 draws it. Writes them to docs/images. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PicturesTest {
  private val folder = File(System.getProperty("pictures") ?: "build/pictures").apply { mkdirs() }

  @After
  fun tidy() {
    GlassDebug.technique = null
  }

  private fun take(name: String, w: Int, h: Int, ms: Long = 100, content: @Composable () -> Unit) {
    RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-xhdpi")
    val s = Stage(content)
    s.pass(ms)
    File(folder, "$name.png").outputStream().use { s.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    s.close()
  }

  /** Three panes beside each other over the same piece of a picture, with what they were given below. */
  @Composable
  private fun Three(scene: Scene, all: List<Pair<String, Glass>>) =
      Row {
        for ((label, glass) in all) {
          GlassScene({ Picture(scene) }, Modifier.size(220.dp, 200.dp).clipToBounds()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Box(Modifier.glassEffect(glass, RoundedRectangle(30.dp)).size(180.dp, 120.dp))
              Words(label, Modifier.background(Color(0xCC000000), RoundedRectangle(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp), size = 13.sp)
            }
          }
        }
      }

  @Test
  fun settings() {
    fun strip(s: Setting, low: Float, high: Float, scene: Scene = Scene.Letters, g: Glass = Glass.clear) {
      val d = s.read(g.parameters)
      take("tune-${s.name}", 660, 200) {
        Three(scene, listOf("${s.name} ${s.shown(low)}" to s.set(g, low), "${s.shown(d)} (default)" to g, s.shown(high) to s.set(g, high)))
      }
    }
    // Little frosting, or what the edge does is hard to see.
    val sharp = Glass.clear.frosting(1.dp)
    strip(Setting.aberration, 0f, 0.4f, g = sharp)
    strip(Setting.lensing, 0f, 2f, g = sharp)
    strip(Setting.depth, 4f, 36f, g = sharp)
    strip(Setting.frosting, 0f, 16f)
    strip(Setting.highlight, 0f, 2f, Scene.Dunes)
    strip(Setting.angle, 0f, 135f, Scene.Dunes)
    strip(Setting.brightness, -0.3f, 0.3f, Scene.Orchard)
    strip(Setting.saturation, 0f, 2f, Scene.Orchard)
    strip(Setting.shadow, 0f, 2f, Scene.Letters, Glass.regular)
  }

  @Test
  fun presets() =
      take("presets", 660, 540) {
        GlassScene({ Picture(Scene.Dunes) }, Modifier.fillMaxSize()) {
          Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            for (row in Preset.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
              for (p in row) Box(Modifier.glassEffect(p.glass, RoundedRectangle(34.dp)).size(280.dp, 140.dp).padding(22.dp)) {
                Words("Glass.${p.name}", size = 20.sp, weight = FontWeight.SemiBold, color = if (p == Preset.regular) Color.Black else Color.White)
              }
            }
          }
        }
      }

  @Test
  fun pages() {
    take("playground", 411, 891) { Sample(Page.Tune) }
    take("melt", 411, 560, 1200) { Melt(expandedAtFirst = true) }
    take("controls", 411, 460) { Controls() }
    take("panel", 411, 460) { Panel() }
    take("scroll-soft", 411, 560) { Scroll() }
    take("scroll-hard", 411, 560) { Scroll(ScrollEdgeEffectStyle.hard) }
    take("extend", 411, 560) { Extend() }
    take("views", 411, 560) { Views() }
  }

  /** The three ways of drawing, one below the other. */
  @Test
  fun techniques() {
    for (t in GlassTechnique.entries) {
      GlassDebug.technique = t
      take("technique-${t.name.lowercase()}", 660, 200) {
        Three(Scene.Letters, listOf("Glass.clear" to Glass.clear, "Glass.regular" to Glass.regular, "Glass.prism" to Glass.prism))
      }
    }
  }
}
