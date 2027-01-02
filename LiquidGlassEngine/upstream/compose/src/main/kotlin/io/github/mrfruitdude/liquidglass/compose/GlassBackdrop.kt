/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix as AndroidMatrix
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.setFrom
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import io.github.mrfruitdude.liquidglass.engine.GlassSource
import io.github.mrfruitdude.liquidglass.engine.PictureSource

/**
 * What is seen through glass. Android has no way to ask a window what lies behind something, so it has to be said once:
 * [Modifier.glassBackdrop] on what is to be seen through, and [LocalGlassBackdrop] (or [GlassScene], which does both) for the
 * glass over it. The glass itself must not be part of it.
 */
@Stable
public class GlassBackdrop internal constructor(internal val image: ImageBitmap?) {
  internal var layer: GraphicsLayer? = null
  internal var coordinates: LayoutCoordinates? = null
  private var source: PictureSource? = null

  /** The source for glass at [local], and into [matrix] what takes its px to those of [local]. Null if there is nothing yet. */
  internal fun sourceFor(local: LayoutCoordinates, matrix: AndroidMatrix, density: Density): GlassSource? {
    // A picture that was put nowhere fills the window.
    val from = coordinates?.takeIf { it.isAttached } ?: if (image != null) local.findRootCoordinates() else return null
    if (from.size.width == 0 || from.size.height == 0) return null
    val m = Matrix()
    local.transformFrom(from, m)
    matrix.setFrom(m)
    val size = from.size.toSize()
    if (image != null) {
      return source?.takeIf { it.width == size.width && it.height == size.height }
          ?: PictureSource(image.asAndroidBitmap(), size.width, size.height).also { source = it }
    }
    val content = layer ?: return null
    return LayerSource(content, size, density)
  }
}

/** The content under [Modifier.glassBackdrop], as it is at the moment of the drawing. */
private class LayerSource(private val layer: GraphicsLayer, private val size: Size, private val density: Density) : GlassSource {
  override val width: Float
    get() = size.width

  override val height: Float
    get() = size.height

  override fun draw(canvas: AndroidCanvas) {
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(canvas), size) { drawLayer(layer) }
  }
}

/** A backdrop for live content: whatever has [Modifier.glassBackdrop]. */
@Composable public fun rememberGlassBackdrop(): GlassBackdrop = remember { GlassBackdrop(null) }

/**
 * A backdrop that is one fixed [picture], such as a wallpaper. It fills what has [Modifier.glassBackdrop], or the window if
 * nothing has, cut evenly to its shape. That is much less work than live content, most of all before Android 13.
 */
@Composable public fun rememberGlassBackdrop(picture: ImageBitmap): GlassBackdrop = remember(picture) { GlassBackdrop(picture) }

/** What the glass in here is seen against. Without one, glass is a plain translucent pane. */
public val LocalGlassBackdrop: ProvidableCompositionLocal<GlassBackdrop?> = staticCompositionLocalOf { null }

/** [content] over [background], which is seen through all glass in the [content]. */
@Composable
public fun GlassScene(
    background: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop = rememberGlassBackdrop(),
    content: @Composable BoxScope.() -> Unit,
) {
  Box(modifier) {
    Box(Modifier.matchParentSize().glassBackdrop(backdrop), content = background)
    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) { content() }
  }
}

/** Lets glass that has [backdrop] see this content through it. Put it before a background or a scroll of this content. */
public fun Modifier.glassBackdrop(backdrop: GlassBackdrop): Modifier = this then BackdropElement(backdrop)

private data class BackdropElement(val backdrop: GlassBackdrop) : ModifierNodeElement<BackdropNode>() {
  override fun create() = BackdropNode(backdrop)

  override fun update(node: BackdropNode) = node.change(backdrop)

  override fun InspectorInfo.inspectableProperties() {
    name = "glassBackdrop"
    properties["backdrop"] = backdrop
  }
}

internal class BackdropNode(var backdrop: GlassBackdrop) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, TraversableNode {
  override val traverseKey: Any
    get() = Key

  private var layer: GraphicsLayer? = null
  private var at: LayoutCoordinates? = null

  override fun onAttach() {
    if (backdrop.image == null) layer = requireGraphicsContext().createGraphicsLayer()
    hand()
  }

  override fun onDetach() {
    take()
    layer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
    layer = null
    at = null
  }

  fun change(to: GlassBackdrop) {
    if (to === backdrop) return
    take()
    backdrop = to
    if (to.image == null && layer == null) layer = requireGraphicsContext().createGraphicsLayer()
    hand()
  }

  private fun hand() {
    backdrop.layer = layer
    backdrop.coordinates = at
  }

  private fun take() {
    if (backdrop.layer === layer) backdrop.layer = null
    if (backdrop.coordinates === at) backdrop.coordinates = null
  }

  override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
    at = coordinates
    backdrop.coordinates = coordinates
  }

  override fun ContentDrawScope.draw() {
    val l = layer
    if (backdrop.image != null || l == null) return drawContent()
    l.record { this@draw.drawContent() }
    drawLayer(l)
  }

  companion object Key
}

/**
 * Calls [act] just before each frame of the window that [node] is in. What lies behind glass can change without the glass being
 * told, a list that scrolls or a video for example, but not without a frame. Nothing here asks for a frame.
 */
internal class BeforeFrames(private val act: () -> Unit) : ViewTreeObserver.OnPreDrawListener {
  private var view: View? = null

  fun start(node: CompositionLocalConsumerModifierNode) {
    view = node.currentValueOf(LocalView).also { it.viewTreeObserver.addOnPreDrawListener(this) }
  }

  fun stop() {
    view?.viewTreeObserver?.removeOnPreDrawListener(this)
    view = null
  }

  override fun onPreDraw(): Boolean {
    act()
    return true
  }
}
