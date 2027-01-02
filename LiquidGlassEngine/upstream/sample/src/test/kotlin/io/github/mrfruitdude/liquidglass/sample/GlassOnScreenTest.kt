/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.sample

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.mrfruitdude.liquidglass.compose.Glass
import io.github.mrfruitdude.liquidglass.compose.Circle
import io.github.mrfruitdude.liquidglass.compose.GlassDebug
import io.github.mrfruitdude.liquidglass.compose.GlassEffectContainer
import io.github.mrfruitdude.liquidglass.compose.GlassScene
import io.github.mrfruitdude.liquidglass.compose.ProvideGlassStyle
import io.github.mrfruitdude.liquidglass.compose.RoundedRectangle
import io.github.mrfruitdude.liquidglass.compose.glassEffect
import io.github.mrfruitdude.liquidglass.compose.glassEffectID
import io.github.mrfruitdude.liquidglass.compose.glassInk
import io.github.mrfruitdude.liquidglass.compose.rememberGlassBackdrop
import io.github.mrfruitdude.liquidglass.compose.rememberGlassNamespace
import io.github.mrfruitdude.liquidglass.engine.GlassTechnique
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real windows, drawn as a device draws them, on several versions of Android. 1 dp is 2 px here. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h320dp-xhdpi", sdk = [31, 33, 35])
class GlassOnScreenTest {
  @After
  fun tidy() {
    GlassDebug.technique = null
  }

  /** The glass lies from 60 to 260 dp across and from 100 to 220 dp down. */
  @Composable
  private fun Pane(glass: Glass?, live: Boolean = true) {
    val picture = remember { Scene.Letters.picture(640, 640).asImageBitmap() }
    val backdrop = if (live) rememberGlassBackdrop() else rememberGlassBackdrop(picture)
    GlassScene({ Picture(Scene.Letters) }, Modifier.fillMaxSize(), backdrop) {
      Box(Modifier.offset(60.dp, 100.dp).glassEffect(glass, RoundedRectangle(30.dp)).size(200.dp, 120.dp))
    }
  }

  private fun picture(content: @Composable () -> Unit) = Stage(content).run { picture().also { close() } }

  @Test
  fun glassChangesWhatIsBehindItAndNothingElse() {
    val none = picture { Pane(Glass.identity) }
    for (live in listOf(true, false)) for (glass in listOf(Glass.clear, Glass.regular, Glass.crystal)) {
      val seen = picture { Pane(glass.shadow(0f), live) }
      assertTrue("$live", difference(none, seen, 140, 220, 500, 420) > 6)
      assertEquals(0.0, difference(none, seen, 0, 0, 640, 180), 0.2)
      assertEquals(0.0, difference(none, seen, 0, 470, 640, 640), 0.2)
    }
  }

  @Test
  fun withEverythingOffClearGlassIsHardlySeen() {
    val none = picture { Pane(Glass.identity) }
    val off = Glass.clear.lensing(0f).frosting(0.dp).aberration(0f).highlight(0f).saturation(1f).shadow(0f).parameters { copy(faceWhite = 1f, faceBlack = 0f) }
    assertEquals(0.0, difference(none, picture { Pane(off) }, 130, 210, 510, 430), 3.0)
  }

  @Test
  fun theDefaultCanBeSetFromOutside() {
    val named = picture { Pane(Glass.frosted) }
    val usual = picture { ProvideGlassStyle(Glass.frosted) { Pane(null) } }
    assertEquals(0.0, difference(named, usual, 0, 0, 640, 640), 0.01)
  }

  @Test
  fun glassSeesAListMove() {
    lateinit var scroll: ScrollState
    val stage = Stage {
      scroll = rememberScrollState()
      GlassScene({
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
          for (i in 0..9) Box(Modifier.width(320.dp).height(100.dp).background(if (i % 2 == 0) Color.Red else Color.Blue))
        }
      }, Modifier.fillMaxSize()) { Box(Modifier.offset(60.dp, 110.dp).glassEffect(Glass.clear).size(200.dp, 80.dp)) }
    }
    val before = stage.picture()
    assertTrue(Color(before.getPixel(320, 300)).blue > 0.7f)
    scroll.dispatchRawDelta(200f)
    stage.pass(50)
    val after = stage.picture()
    assertTrue(Color(after.getPixel(320, 300)).red > 0.7f)
    stage.close()
  }

  @Test
  fun closeShapesMelt() {
    fun between(spacing: Int) = picture {
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF204080))) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(60.dp, 100.dp), spacing = spacing.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in 0..1) Box(Modifier.glassEffect(Glass.clear, Circle).size(80.dp)) }
        }
      }
    }.getPixel(2 * 145, 2 * 140)
    val none = Color(0xFF204080)
    assertEquals(none.green, Color(between(0)).green, 0.03f)
    assertTrue(Color(between(30)).green > none.green + 0.04f)
  }

  @Test
  fun tintsStayApartWhereGlassMeltsAndOtherGlassStaysApart() {
    fun two(a: Glass, b: Glass) = picture {
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF808080))) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(60.dp, 100.dp), spacing = 40.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (g in listOf(a, b)) Box(Modifier.glassEffect(g, Circle).size(80.dp)) }
        }
      }
    }
    val plain = Glass.regular.shadow(0f)
    val tinted = two(plain.tint(Color(0xCCFF0000)), plain.tint(Color(0xCC0000FF)))
    val left = Color(tinted.getPixel(2 * 100, 2 * 140))
    val right = Color(tinted.getPixel(2 * 188, 2 * 140))
    assertTrue(left.red > left.blue + 0.3f && right.blue > right.red + 0.3f)
    // Between the two there is glass, though not beside it.
    fun Bitmap.between() = Color(getPixel(2 * 144, 2 * 140)).green
    assertTrue(tinted.between() != Color(0xFF808080).green)
    assertEquals(Color(0xFF808080).green, two(plain, Glass.clear.shadow(0f)).between(), 0.01f)
  }

  /** The second new one is far from the old one, but next to the first: both come out of the old one, not out of nothing. */
  @Test
  fun aWholeRowGrowsOutOfOnePiece() {
    var more by mutableStateOf(false)
    val stage = Stage {
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF204080))) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(20.dp, 100.dp), spacing = 30.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            for (i in 0..if (more) 2 else 0) Box(Modifier.glassEffect(Glass.clear.interactive(), Circle).size(70.dp))
          }
        }
      }
    }
    stage.picture()
    more = true
    stage.pass(16)
    stage.picture()
    stage.pass(150)
    fun there() = Color(stage.picture().getPixel(2 * 235, 2 * 135)).green - Color(0xFF204080).green
    // Still inside the first, and later in its place.
    assertEquals(0f, there(), 0.01f)
    stage.pass(1000)
    assertTrue(there() > 0.04f)
    stage.close()
  }

  /** Over an even colour the glass and the signs on it can be worked out: 0.236 and 0.32 of the grey, and 32 of 255 more. */
  @Test
  fun signsOfGlassAreTheGlassOnlyBrighter() {
    val b = picture {
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF808080))) }, Modifier.fillMaxSize()) {
        Box(Modifier.offset(60.dp, 60.dp).glassEffect(Glass.control, RoundedRectangle(30.dp)).size(200.dp)) {
          Box(Modifier.offset(80.dp, 80.dp).glassInk(Glass.control).size(40.dp).background(Color.Black))
        }
      }
    }
    val glass = Color(b.getPixel(2 * 120, 2 * 160)).green
    assertEquals(0.236f + 0.324f * 0.502f, glass, 0.01f)
    assertEquals(glass + Glass.INK_LIFT, Color(b.getPixel(2 * 160, 2 * 160)).green, 0.012f)
  }

  /** What is on glass goes with it: seen half way, then gone. */
  @Test
  fun contentLeavesWithItsGlass() {
    var more by mutableStateOf(true)
    val stage = Stage {
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF204080))) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(40.dp, 100.dp), spacing = 30.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.glassEffect(Glass.clear, Circle).size(80.dp))
            if (more) Box(Modifier.glassEffect(Glass.clear, Circle).size(80.dp).background(Color.Red))
          }
        }
      }
    }
    fun red() = stage.picture().let { b -> (0 until b.width step 4).maxOf { Color(b.getPixel(it, 2 * 140)).run { red - blue } } }
    assertTrue(red() > 0.9f)
    more = false
    stage.pass(16)
    val soon = red()
    assertTrue("$soon", soon > 0.3f)
    stage.pass(1200)
    assertTrue(red() < 0.1f)
    stage.close()
  }

  @Test
  fun newGlassGrowsOutOfTheOldAndGoesBack() {
    var more by mutableStateOf(false)
    val stage = Stage {
      val names = rememberGlassNamespace()
      GlassScene({ Box(Modifier.fillMaxSize().background(Color(0xFF204080))) }, Modifier.fillMaxSize()) {
        GlassEffectContainer(Modifier.offset(40.dp, 100.dp), spacing = 30.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.glassEffect(Glass.clear, Circle).glassEffectID("a", names).size(80.dp))
            if (more) Box(Modifier.glassEffect(Glass.clear, Circle).glassEffectID("b", names).size(80.dp))
          }
        }
      }
    }
    // The middle of where the second one will be.
    fun lifted() = stage.picture().let { Color(it.getPixel(2 * 180, 2 * 140)).green - Color(0xFF204080).green }
    assertEquals(0f, lifted(), 0.01f)
    // Only what is drawn moves, and here a frame is drawn only for a picture.
    more = true
    stage.pass(16)
    val first = stage.picture()
    // The old one does not jump: just outside of it nothing has changed.
    assertEquals(Color(0xFF204080).green, Color(first.getPixel(2 * 36, 2 * 140)).green, 0.01f)
    stage.pass(900)
    assertTrue(lifted() > 0.04f)
    more = false
    stage.pass(16)
    stage.picture()
    stage.pass(1200)
    assertEquals(0f, lifted(), 0.01f)
    stage.close()
  }

  @Test
  fun theOtherWaysLookMuchAlike() {
    val best = picture { Pane(Glass.clear) }
    GlassDebug.technique = GlassTechnique.Mesh
    for (live in listOf(true, false)) assertTrue(difference(best, picture { Pane(Glass.clear, live) }, 120, 200, 520, 440) < 22)
    GlassDebug.technique = GlassTechnique.Plain
    assertTrue(difference(best, picture { Pane(Glass.clear) }, 0, 0, 640, 180) < 0.2)
  }

  @Test
  fun everyPageOpens() {
    for (p in Page.entries) Stage { Sample(p) }.run {
      picture()
      close()
    }
  }
}

/** Before Android 10 there is only the plain pane; it has to come up at all. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h480dp-xhdpi", sdk = [26, 28, 29])
class OldAndroidTest {
  @Test
  fun everyPageOpens() {
    for (p in Page.entries) Stage { Sample(p) }.close()
  }
}

class LookTest {
  @Test
  fun theCodeSaysWhatDiffers() {
    assertEquals("Glass.clear", codeOf(Preset.clear, Glass.clear))
    val g = Glass.regular.aberration(0.14f).frosting(7.dp).shadow(0f).tint(Color(0x802B6CF6)).interactive()
    assertEquals("Glass.regular.aberration(0.14f).frosting(7.dp).shadow(0f).tint(Color(0x802B6CF6)).interactive()", codeOf(Preset.regular, g))
    assertEquals("Glass.clear.highlight(1f, angle = 45f)", codeOf(Preset.clear, Glass.clear.highlight(1f, 45f)))
  }
}
