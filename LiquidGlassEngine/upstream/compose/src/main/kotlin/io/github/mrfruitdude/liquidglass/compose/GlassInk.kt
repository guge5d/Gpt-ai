/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import android.graphics.Matrix as AndroidMatrix
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.toSize
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.engine.GlassBody
import io.github.mrfruitdude.liquidglass.engine.GlassPainter
import io.github.mrfruitdude.liquidglass.engine.GlassTechnique

/**
 * Makes grey signs and words on glass out of the glass itself: where this content is opaque, the glass under it is seen
 * [lift] brighter and with more colour. It stays readable on any picture and never looks like paint. For what cannot be used
 * just now, or for the empty part of a bar:
 *
 *     Icon(Next, null, Modifier.glassInk(Glass.control))
 *
 * [glass] is that of the pane below, or the default of [ProvideGlassStyle]. Each of these is a drawing of its own of what lies
 * behind the glass: for a few signs, not for long texts. The colour of the content does not matter, only how opaque it is.
 */
public fun Modifier.glassInk(glass: Glass? = null, lift: Float = Glass.INK_LIFT): Modifier = this then GlassInkElement(glass, lift)

private data class GlassInkElement(val glass: Glass?, val lift: Float) : ModifierNodeElement<GlassInkNode>() {
  override fun create() = GlassInkNode(glass, lift)

  override fun update(node: GlassInkNode) {
    node.glass = glass
    node.lift = lift
    node.invalidateDraw()
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "glassInk"
    properties["glass"] = glass
    properties["lift"] = lift
  }
}

private class GlassInkNode(var glass: Glass?, var lift: Float) :
    Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
  private var painter: GlassPainter? = null
  private var coordinates: LayoutCoordinates? = null
  private var drawn = false
  private val matrix = AndroidMatrix()
  private val before = BeforeFrames { if (drawn) refresh() }

  override fun onAttach() {
    drawn = false
    painter = GlassPainter(GlassDebug.technique ?: GlassTechnique.best())
    before.start(this)
  }

  override fun onDetach() {
    before.stop()
    painter?.release()
    painter = null
    coordinates = null
  }

  override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
    this.coordinates = coordinates
    if (drawn) refresh()
  }

  private fun refresh() {
    val c = coordinates?.takeIf { it.isAttached } ?: return
    val size = c.size.toSize()
    if (size.minDimension <= 0f) return
    val density = requireDensity()
    val g = (glass ?: currentValueOf(LocalGlassStyle)).ink(lift)
    // A little larger than the content, whose edge is the only one to be seen.
    val more = 2f * density.density
    val all = GlassRect(-more, -more, size.width + 2 * more, size.height + 2 * more, 0f, smoothing = 0f)
    painter?.update(listOf(GlassBody(listOf(all), g.parameters, g.tintArgb)), density.density, currentValueOf(LocalGlassBackdrop)?.sourceFor(c, matrix, density), matrix)
  }

  override fun ContentDrawScope.draw() {
    refresh()
    drawn = true
    val all = Rect(Offset.Zero, size)
    val canvas = drawContext.canvas
    canvas.saveLayer(all, Paint())
    painter?.draw(canvas.nativeCanvas)
    canvas.saveLayer(all, Paint().apply { blendMode = BlendMode.DstIn })
    drawContent()
    canvas.restore()
    canvas.restore()
  }
}
