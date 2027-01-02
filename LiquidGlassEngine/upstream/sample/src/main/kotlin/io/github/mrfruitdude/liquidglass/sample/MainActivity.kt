/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass.sample

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mrfruitdude.liquidglass.compose.Capsule
import io.github.mrfruitdude.liquidglass.compose.Circle
import io.github.mrfruitdude.liquidglass.compose.Edge
import io.github.mrfruitdude.liquidglass.compose.Glass
import io.github.mrfruitdude.liquidglass.compose.GlassButton
import io.github.mrfruitdude.liquidglass.compose.GlassButtonStyle
import io.github.mrfruitdude.liquidglass.compose.GlassEffectContainer
import io.github.mrfruitdude.liquidglass.compose.GlassEffectTransition
import io.github.mrfruitdude.liquidglass.compose.GlassScene
import io.github.mrfruitdude.liquidglass.compose.LocalGlassBackdrop
import io.github.mrfruitdude.liquidglass.compose.LocalGlassContentColor
import io.github.mrfruitdude.liquidglass.compose.ProvideGlassStyle
import io.github.mrfruitdude.liquidglass.compose.RoundedRectangle
import io.github.mrfruitdude.liquidglass.compose.ScrollEdgeEffectStyle
import io.github.mrfruitdude.liquidglass.compose.backgroundExtensionEffect
import io.github.mrfruitdude.liquidglass.compose.glassBackdrop
import io.github.mrfruitdude.liquidglass.compose.glassEffect
import io.github.mrfruitdude.liquidglass.compose.glassEffectID
import io.github.mrfruitdude.liquidglass.compose.glassEffectTransition
import io.github.mrfruitdude.liquidglass.compose.glassEffectUnion
import io.github.mrfruitdude.liquidglass.compose.glassInk
import io.github.mrfruitdude.liquidglass.compose.rememberGlassBackdrop
import io.github.mrfruitdude.liquidglass.compose.rememberGlassNamespace
import io.github.mrfruitdude.liquidglass.compose.scrollEdgeEffectStyle
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    @Suppress("DEPRECATION")
    if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    setContent { Sample() }
  }
}

enum class Page(val title: String) {
  Tune("Tune"),
  Melt("Melt"),
  Controls("Controls"),
  Panel("Panel"),
  Scroll("Scroll"),
  Extend("Extend"),
  Views("Views"),
}

@Composable
fun Sample(first: Page = Page.Tune) {
  var page by remember { mutableStateOf(first) }
  Box(Modifier.fillMaxSize().background(Color.Black)) {
    when (page) {
      Page.Tune -> Playground()
      Page.Melt -> Melt()
      Page.Controls -> Controls()
      Page.Panel -> Panel()
      Page.Scroll -> Scroll()
      Page.Extend -> Extend()
      Page.Views -> Views()
    }
    Row(
        Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      for (p in Page.entries) Chip(p.title, p == page) { page = p }
    }
  }
}

@Composable
fun Chip(title: String, chosen: Boolean, onClick: () -> Unit) =
    Words(
        title,
        Modifier.clip(Capsule).background(if (chosen) Color.White else Color(0x99000000)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        color = if (chosen) Color.Black else Color.White, size = 14.sp)

@Composable
fun Picture(scene: Scene, modifier: Modifier = Modifier.fillMaxSize()) {
  val image = remember(scene) { scene.picture(1200, 1200).asImageBitmap() }
  Image(image, null, modifier, contentScale = ContentScale.Crop)
}

// --- the playground ------------------------------------------------------------------------------

/** Every setting of the glass as a slider, over a picture, and the code for what is seen. */
@Composable
fun Playground(start: Preset = Preset.clear) {
  var preset by remember { mutableStateOf(start) }
  var glass by remember { mutableStateOf(start.glass.interactive()) }
  var scene by remember { mutableStateOf(Scene.Dunes) }
  var before by remember { mutableStateOf(false) }
  var copied by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val shown = if (before) preset.glass.interactive() else glass
  val code = codeOf(preset, glass)
  Column(Modifier.fillMaxSize()) {
    GlassScene({ Picture(scene) }, Modifier.fillMaxWidth().weight(1f)) { Specimens(shown) }
    Column(
        Modifier.fillMaxWidth().weight(1.15f).background(Color(0xFF16161A)).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp)) {
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in Preset.entries) Chip(p.name, p == preset) {
          preset = p
          glass = p.glass.interactive()
          copied = false
        }
      }
      Spacer(Modifier.height(8.dp))
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (s in Scene.entries) Chip(s.title, s == scene) { scene = s }
        Spacer(Modifier.width(6.dp))
        for (t in TINTS) {
          Box(
              Modifier.size(28.dp).clip(Circle).background(t?.copy(alpha = 1f) ?: Color(0xFF3A3A40)).clickable { glass = glass.tint(t) },
              contentAlignment = Alignment.Center) { if (t == null) Words("–", size = 14.sp) }
        }
      }
      Spacer(Modifier.height(6.dp))
      for (s in Setting.entries) {
        val v = s.read(glass.parameters)
        Knob(s.name, v, s.range, s.read(preset.glass.parameters), s.shown(v)) {
          glass = s.set(glass, it)
          copied = false
        }
      }
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Reset", false) { glass = preset.glass.interactive() }
        Chip(if (before) "Before" else "After", before) { before = !before }
        Chip(if (copied) "Copied" else "Copy Kotlin", copied) {
          (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Glass", code))
          copied = true
        }
      }
      Spacer(Modifier.height(10.dp))
      Words(code, color = Color(0xFFB9C7FF), size = 13.sp)
    }
  }
}

/** A card that can be dragged, a capsule and a circle. */
@Composable
private fun BoxScope.Specimens(glass: Glass) {
  var at by remember { mutableStateOf(Offset.Zero) }
  Column(
      Modifier.align(Alignment.Center).padding(top = 48.dp),
      horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Box(
        Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
            .pointerInput(Unit) { detectDragGestures { change, by -> change.consume(); at += by } }
            .glassEffect(glass, RoundedRectangle(32.dp)).size(250.dp, 130.dp).padding(20.dp)) {
      Words("Drag me", size = 22.sp, weight = FontWeight.SemiBold)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
      Words("Press me", Modifier.glassEffect(glass).padding(horizontal = 26.dp, vertical = 18.dp), size = 18.sp)
      Box(Modifier.glassEffect(glass, Circle).size(60.dp), contentAlignment = Alignment.Center) { SignOf(Sign.Play) }
    }
  }
}

// --- the other pages -----------------------------------------------------------------------------

/** Shapes that melt, come and go, and unions. */
@Composable
fun Melt(expandedAtFirst: Boolean = false) {
  var more by remember { mutableStateOf(expandedAtFirst) }
  var near by remember { mutableStateOf(false) }
  val gap by animateDpAsState(if (near) 8.dp else 44.dp, label = "gap")
  val names = rememberGlassNamespace()
  val glass = Glass.clear.interactive()
  GlassScene({ Picture(Scene.Orchard) }, Modifier.fillMaxSize()) {
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(36.dp)) {
      GlassEffectContainer(spacing = 36.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
          for (s in listOf(Sign.Back, Sign.Next)) {
            Box(Modifier.glassEffect(glass, Circle).size(84.dp).clickable(null, null) { near = !near }, contentAlignment = Alignment.Center) { SignOf(s) }
          }
        }
      }
      GlassEffectContainer(spacing = 36.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Box(Modifier.glassEffect(glass, Circle).glassEffectID("toggle", names).size(64.dp).clickable(null, null) { more = !more }, contentAlignment = Alignment.Center) {
            SignOf(if (more) Sign.More else Sign.Plus)
          }
          if (more) for (s in listOf(Sign.Play, Sign.Pause)) {
            Box(
                Modifier.glassEffect(glass, Circle).glassEffectID(s, names).glassEffectTransition(GlassEffectTransition.matchedGeometry).size(64.dp),
                contentAlignment = Alignment.Center) { SignOf(s) }
          }
        }
      }
      GlassEffectContainer(spacing = 36.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          Sign.entries.take(4).forEachIndexed { i, s ->
            Box(Modifier.glassEffect(glass).glassEffectUnion(i / 2, names).size(64.dp), contentAlignment = Alignment.Center) { SignOf(s) }
          }
        }
      }
    }
  }
}

/** The buttons, and a default for a part of an app. */
@Composable
fun Controls() {
  GlassScene({ Picture(Scene.City) }, Modifier.fillMaxSize()) {
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
      Buttons()
      ProvideGlassStyle(Glass.clear.lensing(1.4f).highlight(1.4f)) { Buttons() }
      ProvideGlassStyle(Glass.frosted) { Buttons() }
    }
  }
}

@Composable
private fun Buttons() =
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      GlassButton(onClick = {}) { Words("Default", color = LocalGlassContentColor.current) }
      GlassButton(onClick = {}, style = GlassButtonStyle.Prominent) { Words("Prominent", color = LocalGlassContentColor.current) }
      GlassButton(onClick = {}, enabled = false) { Words("Off", color = LocalGlassContentColor.current) }
    }

/** A control panel over a darkened picture. What is seen through the glass is the picture as it was, not the darkened one. */
@Composable
fun Panel(scene: Scene = Scene.Dunes) {
  val backdrop = rememberGlassBackdrop()
  Box(Modifier.fillMaxSize()) {
    Picture(scene, Modifier.fillMaxSize().glassBackdrop(backdrop))
    Box(Modifier.fillMaxSize().background(Color(0xA6000000)))
    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
      ProvideGlassStyle(Glass.control) {
        Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(17.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(17.dp)) {
            Column(Modifier.glassEffect(shape = RoundedRectangle(34.dp)).size(230.dp, 169.dp).padding(22.dp), verticalArrangement = Arrangement.SpaceBetween) {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Words("Evening walk", size = 20.sp, weight = FontWeight.SemiBold)
                Words("Field recording", Modifier.glassInk(lift = 0.3f), size = 15.sp)
              }
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SignOf(Sign.Back, Modifier.glassInk(), size = 38.dp)
                SignOf(Sign.Play, size = 38.dp)
                SignOf(Sign.Next, size = 38.dp)
              }
            }
            Box(Modifier.glassEffect().size(76.dp, 169.dp), contentAlignment = Alignment.BottomCenter) {
              Box(Modifier.padding(bottom = 26.dp)) { SignOf(Sign.Plus, size = 30.dp) }
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(17.dp)) {
            for (s in listOf(Sign.Pause, Sign.More, Sign.Plus)) {
              Box(Modifier.glassEffect(Glass.control.interactive(), Circle).size(76.dp), contentAlignment = Alignment.Center) { SignOf(s, size = 32.dp) }
            }
          }
        }
      }
    }
  }
}

/** A list that goes out of sight below glass, which sees it move. */
@Composable
fun Scroll(style: ScrollEdgeEffectStyle = ScrollEdgeEffectStyle.soft) {
  var chosen by remember { mutableStateOf(style) }
  GlassScene({
    Column(
        Modifier.fillMaxSize().background(Color(0xFFF3EFE8)).scrollEdgeEffectStyle(chosen, Edge.vertical, 110.dp).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 120.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
      for (i in 0..30) {
        val c = Color.hsv(i * 37f % 360f, 0.62f, 0.9f)
        Box(Modifier.fillMaxWidth().height(84.dp).clip(RoundedRectangle(22.dp)).background(c).padding(18.dp)) { Words("Row ${i + 1}", size = 20.sp, weight = FontWeight.Bold) }
      }
    }
  }, Modifier.fillMaxSize()) {
    GlassEffectContainer(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 24.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (s in listOf(ScrollEdgeEffectStyle.soft, ScrollEdgeEffectStyle.hard)) {
          GlassButton(onClick = { chosen = s }, style = if (s == chosen) GlassButtonStyle.Prominent else GlassButtonStyle.Glass) { Words(s.name, color = LocalGlassContentColor.current) }
        }
      }
    }
  }
}

/** A picture that goes on below the bars and a panel at its side. */
@Composable
fun Extend() {
  GlassScene({
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      Picture(Scene.Dunes, Modifier.align(Alignment.Center).padding(horizontal = 60.dp).fillMaxWidth().height(320.dp).backgroundExtensionEffect(PaddingValues(horizontal = 60.dp, vertical = 160.dp)))
    }
  }, Modifier.fillMaxSize()) {
    Box(Modifier.align(Alignment.BottomCenter).padding(24.dp).glassEffect(Glass.regular, RoundedRectangle(28.dp)).fillMaxWidth().height(110.dp).padding(20.dp)) {
      Words("The picture ends 60 dp from the sides", color = Color.Black)
    }
  }
}

/** The same without Compose. */
@Composable
fun Views() = AndroidView({ ViewsSample(it) }, Modifier.fillMaxSize())
