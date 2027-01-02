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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.toSize
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.engine.GlassBody
import io.github.mrfruitdude.liquidglass.engine.GlassPainter
import io.github.mrfruitdude.liquidglass.engine.GlassTechnique

/**
 * Puts glass behind this content, as large as it is where the modifier stands: put it after the padding of a surrounding, and
 * before the padding that is to be part of the glass.
 *
 *     Text("Hello", Modifier.glassEffect().padding(16.dp))
 *     Text("Hello", Modifier.glassEffect(Glass.regular.tint(Color.Blue).interactive(), RoundedRectangle(16.dp)).padding(16.dp))
 *
 * Without a [glass] it is the default of the app, see [ProvideGlassStyle], and without one of those [Glass.regular].
 *
 * (In SwiftUI modifiers wrap what comes before them, so there the padding is written first.) The second parameter is called
 * `in` there, which Kotlin keeps for itself. Any [Shape] will do; [Capsule], [Circle], [RoundedRectangle] and rounded rectangles
 * can melt with others in a [GlassEffectContainer], other outlines stand alone.
 */
public fun Modifier.glassEffect(glass: Glass? = null, shape: Shape = Capsule): Modifier = this then GlassEffectElement(glass, shape)

/**
 * Names the glass of this view, so that a [GlassEffectContainer] knows it again: glass that goes in the same moment in which
 * glass of the same name comes turns into it.
 */
public fun Modifier.glassEffectID(id: Any?, namespace: GlassNamespace): Modifier = this then NoteElement(Note.Id(id?.let { Name(it, namespace) }))

/** All glass of the same look with this name in a [GlassEffectContainer] is one piece, as large as all of it together. */
public fun Modifier.glassEffectUnion(id: Any?, namespace: GlassNamespace): Modifier = this then NoteElement(Note.Union(id?.let { Name(it, namespace) }))

/** How the glass of this view comes and goes in a [GlassEffectContainer]. */
public fun Modifier.glassEffectTransition(transition: GlassEffectTransition): Modifier = this then NoteElement(Note.Transition(transition))

/** How glass comes and goes, see [Modifier.glassEffectTransition]. */
public enum class GlassEffectTransition {
  /**
   * It grows out of the glass next to it, which swells and leans towards it, and goes back into it, if that is within the
   * spacing of the container. Else it comes like [materialize]. The default.
   */
  matchedGeometry,

  /** It appears in its place, a little larger at first: the light begins to bend, and the content fades in. */
  materialize,

  /** It is there, or it is not. */
  identity,
}

internal data class Name(val id: Any, val namespace: GlassNamespace)

/** What the small modifiers around a glass effect say about it. */
internal sealed interface Note {
  data class Id(val name: Name?) : Note

  data class Union(val name: Name?) : Note

  data class Transition(val transition: GlassEffectTransition) : Note
}

private data class NoteElement(val note: Note) : ModifierNodeElement<NoteNode>() {
  override fun create() = NoteNode(note)

  override fun update(node: NoteNode) {
    node.note = note
    node.tell()
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "glassEffect${note::class.simpleName}"
    properties["value"] = note
  }
}

/**
 * Counts for the glass that follows it, and also for glass right before it, so that it can be written after `glassEffect` as in
 * SwiftUI.
 */
internal class NoteNode(var note: Note) : Modifier.Node(), TraversableNode {
  override val traverseKey: Any
    get() = Key

  /** The glass right before it, if there is one. */
  var told: GlassEffectNode? = null
    private set

  override fun onAttach() = tell()

  fun tell() {
    val glass = findNearestAncestor(GlassEffectNode) as? GlassEffectNode ?: return
    // Not that of a view further out: both have to be on the same one.
    if (glass.requireLayoutCoordinates().parentLayoutCoordinates !== requireLayoutCoordinates().parentLayoutCoordinates) return
    told = glass
    glass.take(this)
  }

  override fun onDetach() {
    told?.forget(this)
    told = null
  }

  companion object Key
}

private data class GlassEffectElement(val glass: Glass?, val shape: Shape) : ModifierNodeElement<GlassEffectNode>() {
  override fun create() = GlassEffectNode(glass, shape)

  override fun update(node: GlassEffectNode) = node.change(glass, shape)

  override fun InspectorInfo.inspectableProperties() {
    name = "glassEffect"
    properties["glass"] = glass
    properties["shape"] = shape
  }
}

/** Only for tests and the sample: draws all glass that is made from now on in another way than the best. */
public object GlassDebug {
  /** Null is the best that the device can do. Better than that does not work. */
  public var technique: GlassTechnique? = null
}

/** The glass of one view: draws it, or lets the container around it do that. */
internal class GlassEffectNode(private var named: Glass?, var shape: Shape) :
    DelegatingNode(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode, ObserverModifierNode, TraversableNode {
  override val traverseKey: Any
    get() = Key

  /** What it looks like: as it was told, or as is usual here. */
  var glass: Glass = named ?: Glass.regular
    private set

  /** Not the coordinates of what is around it but its own. */
  var coordinates: LayoutCoordinates? = null
    private set

  private var host: GlassContainerNode? = null
  private var painter: GlassPainter? = null
  private val before = BeforeFrames { if (drawn) refresh() }
  private var drawn = false
  private var pointer: DelegatableNode? = null
  private var inside = false
  var touch: GlassTouch? = null
    private set

  private val notes = ArrayList<NoteNode>()

  /** The default may change without anybody calling [change]. */
  override fun onObservedReadsChanged() {
    look()
    feelIfWanted()
    changed()
  }

  private fun look() = observeReads { glass = named ?: currentValueOf(LocalGlassStyle) }

  override fun onAttach() {
    drawn = false
    look()
    // Glass that sees itself would never be done.
    val backdrop = currentValueOf(LocalGlassBackdrop)
    inside = false
    traverseAncestors(BackdropNode) {
      if ((it as BackdropNode).backdrop === backdrop) inside = true
      !inside
    }
    host = findNearestAncestor(GlassContainerNode) as? GlassContainerNode
    val h = host
    if (h != null) h.add(this)
    else {
      painter = GlassPainter(GlassDebug.technique ?: GlassTechnique.best())
      before.start(this)
    }
    feelIfWanted()
  }

  override fun onDetach() {
    before.stop()
    host?.remove(this)
    host = null
    painter?.release()
    painter = null
    coordinates = null
    pointer?.let { undelegate(it) }
    pointer = null
    touch = null
  }

  fun change(glass: Glass?, shape: Shape) {
    named = glass
    look()
    if (this.shape != shape) made = null
    this.shape = shape
    feelIfWanted()
    changed()
  }

  private fun feelIfWanted() {
    val wanted = glass.isInteractive && !glass.isIdentity
    if (wanted == (pointer != null)) return
    if (wanted) {
      val t = GlassTouch(coroutineScope)
      touch = t
      pointer = delegate(SuspendingPointerInputModifierNode { feel(t) })
    } else {
      pointer?.let { undelegate(it) }
      pointer = null
      touch = null
    }
  }

  // --- what is said about it ---------------------------------------------------------------------

  fun take(n: NoteNode) {
    if (n !in notes) notes += n
    changed()
  }

  fun forget(n: NoteNode) {
    notes -= n
  }

  private inline fun <reified T : Note> note(): T? {
    notes.firstNotNullOfOrNull { it.note as? T }?.let { return it }
    var found: T? = null
    traverseAncestors(NoteNode) {
      val n = it as NoteNode
      // One that belongs to the glass of a view further out says nothing about this one.
      if (n.told == null || n.told === this) found = n.note as? T
      found == null
    }
    return found
  }

  val name: Name?
    get() = note<Note.Id>()?.name

  val union: Name?
    get() = note<Note.Union>()?.name

  val transition: GlassEffectTransition
    get() = note<Note.Transition>()?.transition ?: GlassEffectTransition.matchedGeometry

  private fun changed() {
    if (!isAttached) return
    invalidateDraw()
    host?.invalidateDraw()
  }

  // --- its shape ---------------------------------------------------------------------------------

  private var made: ShapeOf? = null
  private var madeFor = Size.Unspecified

  fun shapeAt(size: Size): ShapeOf {
    made?.let { if (madeFor == size) return it }
    return shapeOf(shape, size, requireLayoutDirection(), requireDensity()).also {
      made = it
      madeFor = size
    }
  }

  /** The shape under the finger right now, [r] being the shape at rest. */
  fun grown(r: GlassRect, size: Size): GlassRect {
    val s = touch?.shape(size.width, size.height, requireDensity().density, glass.parameters.pressGrowth) ?: return r
    if (s.sx == 1f && s.sy == 1f && s.x == 0f && s.y == 0f) return r
    val k = minOf(s.sx, s.sy)
    val capsule = r.topLeft * 2f >= r.side - 0.5f
    val w = r.width * s.sx
    val h = r.height * s.sy
    fun corner(c: Float) = if (capsule) minOf(w, h) / 2f else c * k
    return r.copy(
        left = size.width / 2f + (r.left - size.width / 2f) * s.sx + s.x,
        top = size.height / 2f + (r.top - size.height / 2f) * s.sy + s.y,
        width = w, height = h,
        topLeft = corner(r.topLeft), topRight = corner(r.topRight), bottomRight = corner(r.bottomRight), bottomLeft = corner(r.bottomLeft))
  }

  /** The finger on it, with its place moved by [by]. */
  fun finger(size: Size, by: Offset): GlassFinger {
    val t = touch ?: return GlassFinger.None
    if (t.shine <= 0f && t.pressed <= 0f) return GlassFinger.None
    val reach = 0.55f * size.maxDimension * (0.35f + 0.85f * t.reached)
    return GlassFinger(t.finger.x + by.x, t.finger.y + by.y, reach, t.shine, t.pressed.coerceIn(0f, 1f))
  }

  // --- drawing -----------------------------------------------------------------------------------

  override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
    this.coordinates = coordinates
    if (host != null) host?.invalidateDraw() else if (drawn) refresh()
  }

  private val matrix = AndroidMatrix()

  private fun refresh() {
    val c = coordinates?.takeIf { it.isAttached } ?: return
    val p = painter ?: return
    val size = c.size.toSize()
    if (glass.isIdentity || size.minDimension <= 0f) return p.update(emptyList(), 1f, null, matrix)
    val density = requireDensity()
    val s = shapeAt(size)
    val body =
        GlassBody(listOfNotNull(s.rect?.let { grown(it, size) }), glass.parameters, glass.tintArgb, outline = s.outline)
    val source = if (inside) null else currentValueOf(LocalGlassBackdrop)?.sourceFor(c, matrix, density)
    p.update(listOf(body), density.density, source, matrix, finger(size, Offset.Zero))
  }

  override fun ContentDrawScope.draw() {
    val h = host
    if (h != null) return h.content(this@GlassEffectNode, this) { this@draw.touched() }
    refresh()
    drawn = true
    drawIntoCanvas { painter?.draw(it.nativeCanvas) }
    touched()
  }

  /** The content, moved and stretched with the glass under a finger. */
  private fun ContentDrawScope.touched() {
    // Other outlines do not grow, so what is on them does not either. The density is not asked of this scope: while it is
    // recorded into a layer, it would ask itself without end.
    val t = if (glass.isInteractive && made?.outline == null) touch?.shape(size.width, size.height, requireDensity().density, glass.parameters.pressGrowth) else null
    if (t == null || (t.sx == 1f && t.sy == 1f && t.x == 0f && t.y == 0f)) drawContent()
    else withTransform({ translate(t.x, t.y); scale(t.sx, t.sy) }) { this@touched.drawContent() }
  }

  companion object Key
}
