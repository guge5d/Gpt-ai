/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** A side of a view. */
public enum class Edge {
  /** The upper one. */
  Top,

  /** The one where a line of words ends. */
  Trailing,

  /** The lower one. */
  Bottom,

  /** The one where a line of words begins. */
  Leading;

  /** Several at once. */
  public companion object {
    /** All four. */
    public val all: Set<Edge> = entries.toSet()

    /** The upper and the lower one. */
    public val vertical: Set<Edge> = setOf(Top, Bottom)

    /** Those at the sides. */
    public val horizontal: Set<Edge> = setOf(Leading, Trailing)
  }
}

/** How content that scrolls ends below what floats over it, see [Modifier.scrollEdgeEffectStyle]. */
public enum class ScrollEdgeEffectStyle {
  /** [soft] here. */
  automatic,

  /** It blurs and fades out little by little. */
  soft,

  /** It ends in a line, and beyond that hardly anything of it is seen. */
  hard,
}

/**
 * Lets content that scrolls go out of sight at its [edges], within [length] of them, so that glass and words over it stay
 * readable. Put it before the scroll:
 *
 *     Column(Modifier.scrollEdgeEffectStyle(ScrollEdgeEffectStyle.soft, Edge.vertical, 80.dp).verticalScroll(state))
 *
 * SwiftUI knows how far bars reach over the content; here [length] says it. Null for the [style] is no effect. The blur needs
 * Android 12; before that the content only fades.
 */
public fun Modifier.scrollEdgeEffectStyle(style: ScrollEdgeEffectStyle?, edges: Set<Edge> = Edge.vertical, length: Dp = 72.dp): Modifier =
    if (style == null || edges.isEmpty()) this else this then ScrollEdgeElement(style, edges, length)

private data class ScrollEdgeElement(val style: ScrollEdgeEffectStyle, val edges: Set<Edge>, val length: Dp) : ModifierNodeElement<ScrollEdgeNode>() {
  override fun create() = ScrollEdgeNode(this)

  override fun update(node: ScrollEdgeNode) = node.change(this)

  override fun InspectorInfo.inspectableProperties() {
    name = "scrollEdgeEffectStyle"
    properties["style"] = style
    properties["edges"] = edges
    properties["length"] = length
  }

  class Seen(val style: ScrollEdgeEffectStyle, val edges: Set<Edge>, val length: Dp)

  fun seen() = Seen(style, edges, length)
}

/** The content in a layer, and that once more, blurred. The blurred one is made again before each frame, see [BeforeFrames]. */
internal abstract class SoftCopyNode : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
  protected var sharp: GraphicsLayer? = null
  protected var soft: GraphicsLayer? = null
  private var drawn = false
  private val before = BeforeFrames { if (drawn) record() }

  override fun onAttach() {
    drawn = false
    sharp = requireGraphicsContext().createGraphicsLayer()
    soft = requireGraphicsContext().createGraphicsLayer()
    before.start(this)
  }

  override fun onDetach() {
    before.stop()
    val g = requireGraphicsContext()
    soft?.let(g::releaseGraphicsLayer)
    sharp?.let(g::releaseGraphicsLayer)
    soft = null
    sharp = null
  }

  /** Draws into [soft] what it should be, from [sharp]. */
  abstract fun record()

  protected fun ContentDrawScope.recordBoth() {
    sharp?.record { this@recordBoth.drawContent() }
    record()
    drawn = true
  }

  protected fun blurOf(sigma: Dp): BlurEffect {
    val px = with(requireDensity()) { sigma.toPx() }
    // From a standard deviation to what Android calls a radius.
    val r = ((px - 0.5f) / 0.57735f).coerceAtLeast(0.1f)
    return BlurEffect(r, r, TileMode.Clamp)
  }
}

private class ScrollEdgeNode(element: ScrollEdgeElement) : SoftCopyNode() {
  private var look = element.seen()
  private var size = IntSize.Zero

  fun change(to: ScrollEdgeElement) {
    look = to.seen()
    invalidateDraw()
  }

  override fun record() {
    val from = sharp ?: return
    val to = soft ?: return
    if (size.width <= 0 || size.height <= 0) return
    to.record(requireDensity(), requireLayoutDirection(), size) { drawLayer(from) }
  }

  override fun ContentDrawScope.draw() {
    val sharp = sharp ?: return drawContent()
    val soft = soft ?: return drawContent()
    this@ScrollEdgeNode.size = IntSize(ceil(this.size.width).toInt(), ceil(this.size.height).toInt())
    val hard = look.style == ScrollEdgeEffectStyle.hard
    val blurs = Build.VERSION.SDK_INT >= 31
    if (blurs) soft.renderEffect = blurOf(if (hard) 12.dp else 5.dp)
    recordBoth()
    val all = Rect(Offset.Zero, this.size)
    val bands = look.edges.map { band(it, look.length.toPx()) }

    // The content without its edges.
    drawContext.canvas.saveLayer(all, Paint())
    drawLayer(sharp)
    for (b in bands) {
      if (hard) drawRect(Color.Black, b.area.topLeft, b.area.size, blendMode = BlendMode.DstOut)
      else drawRect(b.fade(1f, 0f), b.area.topLeft, b.area.size, blendMode = BlendMode.DstOut)
    }
    drawContext.canvas.restore()
    if (!blurs && !hard) return

    // And at the edges the blurred one, which fades too: all the way if it is soft, hardly if it is hard.
    for (b in bands) {
      drawContext.canvas.saveLayer(b.area, Paint())
      clipRect(b.area.left, b.area.top, b.area.right, b.area.bottom) { drawLayer(if (blurs) soft else sharp) }
      drawRect(if (hard) b.fade(0.35f, 0.35f) else b.fade(0.15f, 0.85f), b.area.topLeft, b.area.size, blendMode = BlendMode.DstIn)
      if (!hard) drawRect(b.fade(1f, 0f), b.area.topLeft, b.area.size, blendMode = BlendMode.DstIn, alpha = 1f)
      drawContext.canvas.restore()
      if (hard) drawLine(Color.Black.copy(alpha = 0.12f), b.lineFrom, b.lineTo, 1f)
    }
  }

  /** The [area] of an edge; [outer] is on the edge itself and [inner] where the effect ends. */
  private class Band(val area: Rect, val outer: Offset, val inner: Offset, val lineFrom: Offset, val lineTo: Offset) {
    fun fade(atEdge: Float, inside: Float): Brush =
        Brush.linearGradient(listOf(Color.Black.copy(alpha = atEdge), Color.Black.copy(alpha = inside)), outer, inner)
  }

  private fun DrawScope.band(edge: Edge, length: Float): Band {
    val w = size.width
    val h = size.height
    val left = (edge == Edge.Leading) == (layoutDirection == LayoutDirection.Ltr)
    return when (edge) {
      Edge.Top -> length.coerceAtMost(h).let { Band(Rect(0f, 0f, w, it), Offset.Zero, Offset(0f, it), Offset(0f, it), Offset(w, it)) }
      Edge.Bottom -> (h - length).coerceAtLeast(0f).let { Band(Rect(0f, it, w, h), Offset(0f, h), Offset(0f, it), Offset(0f, it), Offset(w, it)) }
      else ->
          if (left) length.coerceAtMost(w).let { Band(Rect(0f, 0f, it, h), Offset.Zero, Offset(it, 0f), Offset(it, 0f), Offset(it, h)) }
          else (w - length).coerceAtLeast(0f).let { Band(Rect(it, 0f, w, h), Offset(w, 0f), Offset(it, 0f), Offset(it, 0f), Offset(it, h)) }
    }
  }
}

/**
 * Lets a picture go on beyond its sides, mirrored and blurred, below bars and panels that lie there: as far as the safe area
 * of the window reaches in. For one picture on a screen, not for many. Nothing around it may cut it off.
 */
@Composable public fun Modifier.backgroundExtensionEffect(): Modifier = backgroundExtensionEffect(WindowInsets.safeDrawing.asPaddingValues())

/** The same, as far as [extension] says on each side. The blur needs Android 12; before that the copies are sharp. */
public fun Modifier.backgroundExtensionEffect(extension: PaddingValues): Modifier = this then BackgroundExtensionElement(extension)

private data class BackgroundExtensionElement(val extension: PaddingValues) : ModifierNodeElement<BackgroundExtensionNode>() {
  override fun create() = BackgroundExtensionNode(extension)

  override fun update(node: BackgroundExtensionNode) {
    node.extension = extension
    node.invalidateDraw()
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "backgroundExtensionEffect"
    properties["extension"] = extension
  }
}

private class BackgroundExtensionNode(var extension: PaddingValues) : SoftCopyNode() {
  private var size = Size.Zero
  private var left = 0f
  private var top = 0f
  private var right = 0f
  private var bottom = 0f

  override fun record() {
    val from = sharp ?: return
    val to = soft ?: return
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    to.record(requireDensity(), requireLayoutDirection(), IntSize(ceil(w + left + right).toInt(), ceil(h + top + bottom).toInt())) {
      translate(left, top) {
        // Itself in the middle, so that the blur has the right neighbours, and mirrored about each side and corner.
        for (j in -1..1) for (i in -1..1) {
          if ((i < 0 && left <= 0f) || (i > 0 && right <= 0f) || (j < 0 && top <= 0f) || (j > 0 && bottom <= 0f)) continue
          clipRect(i * w, j * h, (i + 1) * w, (j + 1) * h) {
            withTransform({
              if (i != 0) scale(-1f, 1f, Offset(if (i < 0) 0f else w, 0f))
              if (j != 0) scale(1f, -1f, Offset(0f, if (j < 0) 0f else h))
            }) {
              drawLayer(from)
            }
          }
        }
      }
    }
  }

  override fun ContentDrawScope.draw() {
    val sharp = sharp ?: return drawContent()
    val soft = soft ?: return drawContent()
    this@BackgroundExtensionNode.size = this.size
    // No further than one mirrored copy reaches.
    left = extension.calculateLeftPadding(layoutDirection).toPx().coerceIn(0f, size.width)
    right = extension.calculateRightPadding(layoutDirection).toPx().coerceIn(0f, size.width)
    top = extension.calculateTopPadding().toPx().coerceIn(0f, size.height)
    bottom = extension.calculateBottomPadding().toPx().coerceIn(0f, size.height)
    if (Build.VERSION.SDK_INT >= 31) soft.renderEffect = blurOf(10.dp)
    recordBoth()
    translate(-left, -top) { drawLayer(soft) }
    drawLayer(sharp)
  }
}
