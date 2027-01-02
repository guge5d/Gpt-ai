/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import android.graphics.Matrix as AndroidMatrix
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassMotion
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.GlassShaders
import io.github.mrfruitdude.liquidglass.engine.GlassBody
import io.github.mrfruitdude.liquidglass.engine.GlassOutline
import io.github.mrfruitdude.liquidglass.engine.GlassPainter
import io.github.mrfruitdude.liquidglass.engine.GlassTechnique
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Where the names of [Modifier.glassEffectID] and [Modifier.glassEffectUnion] count. Make one with [rememberGlassNamespace]. */
@Stable public class GlassNamespace internal constructor()

/** A namespace for as long as this is in the composition: what `@Namespace` is in SwiftUI. */
@Composable public fun rememberGlassNamespace(): GlassNamespace = remember { GlassNamespace() }

/** What [GlassEffectContainer] does unless it is told otherwise. */
public object GlassEffectContainerDefaults {
  /** Edges that lie opposite reach out for each other when they are closer than this, and touch at half of it. */
  public val spacing: Dp = 8.dp
}

/**
 * Draws all glass in [content] together, behind it. That is less work than each on its own; pieces of the same kind
 * of [Glass] melt into one where they come close, each keeping its tint; and they turn into one another as they come and go, see
 * [Modifier.glassEffectID], [Modifier.glassEffectUnion] and [Modifier.glassEffectTransition].
 *
 *     GlassEffectContainer(spacing = 20.dp) {
 *       Row {
 *         Icon(Modifier.glassEffect().glassEffectID("play", namespace))
 *         if (more) Icon(Modifier.glassEffect().glassEffectID("next", namespace))
 *       }
 *     }
 *
 * Edges that lie opposite reach out for each other when they are closer than [spacing], and touch at half of it. Glass with
 * other [Glass.parameters] never melts with this: regular glass stays apart from clear glass.
 *
 * What comes grows out of the piece next to it, which swells and leans towards it, and what goes returns into that. No
 * `withAnimation` is needed for this, nor for the pieces that make room. Give an [animationSpec] for a plain motion without
 * swelling.
 */
@Composable
public fun GlassEffectContainer(
    modifier: Modifier = Modifier,
    spacing: Dp = GlassEffectContainerDefaults.spacing,
    animationSpec: FiniteAnimationSpec<Float>? = null,
    content: @Composable BoxScope.() -> Unit,
) {
  Box(modifier then GlassContainerElement(spacing, animationSpec), content = content)
}

private data class GlassContainerElement(val spacing: Dp, val animationSpec: FiniteAnimationSpec<Float>?) : ModifierNodeElement<GlassContainerNode>() {
  override fun create() = GlassContainerNode(spacing, animationSpec)

  override fun update(node: GlassContainerNode) {
    node.spacing = spacing
    node.animationSpec = animationSpec
    node.invalidateDraw()
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "glassEffectContainer"
    properties["spacing"] = spacing
  }
}

/** Draws the glass of every [GlassEffectNode] in it. */
internal class GlassContainerNode(var spacing: Dp, var animationSpec: FiniteAnimationSpec<Float>?) :
    Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode, TraversableNode {
  override val traverseKey: Any
    get() = Key

  /** Something that began and runs its time: seconds since, or how far it is if the app gave its own animation. */
  private inner class Clock {
    private val spec = animationSpec
    private val value = Animatable(0f)
    var done = false
      private set

    /** The seconds, or -1 with an animation of the app's own. */
    val seconds: Float
      get() = if (spec == null) value.value * GlassMotion.LENGTH else -1f

    /** 0 to 1 for something that only moves or fades. */
    val settled: Float
      get() = if (spec == null) GlassMotion.settle(seconds) else value.value

    /** 0 to 1 for something that grows, after [wait] seconds. */
    fun grown(wait: Float = 0f): Float = if (spec == null) GlassMotion.grow(seconds - wait) else value.value

    init {
      coroutineScope.launch {
        value.animateTo(1f, spec ?: tween((GlassMotion.LENGTH * 1000).roundToInt(), easing = LinearEasing))
        done = true
        invalidateDraw()
      }
    }
  }

  /** On its way in. [out] is the piece it grows out of, whose middle was at [x], [y]; null if it comes by itself. */
  private class Arrival(val clock: Clock, val out: Member?, val x: Float, val y: Float) {
    /** Whether [out] stays in its place, and how long it then holds on to this one. */
    var waits = false
    var wait = 0f
  }

  /** On its way from another place: by this much it is off at first. */
  private class Shift(val clock: Clock, val x: Float, val y: Float, val w: Float, val h: Float)

  /** Something comes out of it or returns into it. [x], [y] is the way to the middle of what comes, or 0. */
  private class Swell(val clock: Clock, val x: Float, val y: Float)

  /** How the content of a piece is drawn: moved, scaled about its middle, and how much of it there is. */
  class Pose(val x: Float, val y: Float, val scale: Float, val alpha: Float)

  /** A piece of glass in here. */
  private class Member(val node: GlassEffectNode) {
    /** Not yet asked where it comes from. */
    var fresh = true
    /** Its place in the layout, in here. */
    var rest: GlassRect? = null
    /** Where it was last drawn, from the corner of the window: in its place, and as it was seen. */
    var lastRest: GlassRect? = null
    var lastSeen: GlassRect? = null
    var seen: GlassRect? = null
    var arrival: Arrival? = null
    var shift: Shift? = null
    var swell: Swell? = null
    var pose: Pose? = null
    var parameters: GlassParameters? = null
    var tint = 0
    var name: Name? = null
    var transition = GlassEffectTransition.matchedGeometry
    /** Its content, for when it is gone, and where that lies, from the corner of the window. */
    var content: GraphicsLayer? = null
    var at = Offset.Zero
  }

  /** Glass that is gone but still seen. [was] is where, from the corner of the window. */
  private class Ghost(val was: GlassRect, val member: Member) {
    var clock: Clock? = null
    var into: Member? = null
    var seen = was
    var pose: Pose? = null
    /** Less if it was still coming. */
    val alpha = member.pose?.alpha ?: 1f
  }

  private val members = ArrayList<Member>()
  private val ghosts = ArrayList<Ghost>()
  private var painter: GlassPainter? = null
  private var coordinates: LayoutCoordinates? = null
  private var drawn = false
  private val before = BeforeFrames { if (drawn) refresh() }
  private val matrix = AndroidMatrix()

  override fun onAttach() {
    drawn = false
    painter = GlassPainter(GlassDebug.technique ?: GlassTechnique.best())
    before.start(this)
  }

  override fun onDetach() {
    before.stop()
    painter?.release()
    painter = null
    members.forEach(::release)
    ghosts.forEach { release(it.member) }
    members.clear()
    ghosts.clear()
    coordinates = null
  }

  fun add(n: GlassEffectNode) {
    members += Member(n)
    if (isAttached) invalidateDraw()
  }

  fun remove(n: GlassEffectNode) {
    val i = members.indexOfFirst { it.node === n }
    if (i < 0) return
    val m = members.removeAt(i)
    val r = m.lastSeen
    if (r != null && drawn && isAttached && m.transition != GlassEffectTransition.identity) ghosts += Ghost(r, m) else release(m)
    if (isAttached) invalidateDraw()
  }

  private fun release(m: Member) {
    m.content?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
    m.content = null
  }

  /** Draws the content of [n], which is [draw], as its glass is just now. */
  fun content(n: GlassEffectNode, scope: ContentDrawScope, draw: DrawScope.() -> Unit) {
    val m = members.firstOrNull { it.node === n } ?: return scope.draw()
    val layer = m.content ?: requireGraphicsContext().createGraphicsLayer().also { m.content = it }
    with(scope) {
      layer.record { draw() }
      // Asked for here, so that this is drawn again as they run.
      m.arrival?.clock?.settled
      m.shift?.clock?.settled
      m.swell?.clock?.settled
      if (m.fresh && this@GlassContainerNode.drawn) return
      val p = m.pose
      if (p == null) {
        layer.alpha = 1f
        drawLayer(layer)
      } else pose(layer, p)
    }
  }

  private fun DrawScope.pose(layer: GraphicsLayer, p: Pose, at: Offset = Offset.Zero) {
    if (p.alpha <= 0.004f) return
    layer.alpha = p.alpha.coerceAtMost(1f)
    withTransform({
      translate(at.x + p.x, at.y + p.y)
      scale(p.scale, p.scale, Offset(layer.size.width / 2f, layer.size.height / 2f))
    }) { drawLayer(layer) }
  }

  override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
    this.coordinates = coordinates
    if (drawn) refresh()
  }

  override fun ContentDrawScope.draw() {
    refresh(drawing = true)
    drawIntoCanvas { painter?.draw(it.nativeCanvas) }
    drawn = true
    val corner = coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero
    for (g in ghosts) {
      val p = g.pose ?: continue
      g.member.content?.let { pose(it, p, g.member.at - corner) }
    }
    drawContent()
  }

  // --- one frame ---------------------------------------------------------------------------------

  /** Only [drawing] decides what comes and goes, as only then everything has its place. */
  private fun refresh(drawing: Boolean = false) {
    val here = coordinates?.takeIf { it.isAttached } ?: return
    val p = painter ?: return
    val density = requireDensity()
    val near = with(density) { spacing.toPx() }
    val corner = here.positionInRoot()
    var finger = GlassFinger.None

    val placed = ArrayList<Member>()
    val alone = ArrayList<GlassBody>()
    for (m in members) {
      val n = m.node
      val c = n.coordinates?.takeIf { it.isAttached } ?: continue
      val size = c.size.toSize()
      if (n.glass.isIdentity || size.minDimension <= 0f) {
        m.rest = null
        m.lastSeen = null
        continue
      }
      val box = here.localBoundingBoxOf(c, clipBounds = false)
      val s = n.shapeAt(size)
      val f = n.finger(size, box.topLeft)
      if (f.strength > finger.strength || finger === GlassFinger.None) finger = f
      m.name = n.name
      m.transition = n.transition
      m.parameters = n.glass.parameters
      m.tint = n.glass.tintArgb
      if (drawing) m.at = box.topLeft + corner
      val r = s.rect
      if (r == null) {
        // Any other outline is drawn by itself, and does not move.
        m.rest = null
        m.fresh = false
        s.outline?.let { alone += GlassBody(emptyList(), n.glass.parameters, n.glass.tintArgb, outline = moved(m, it, box)) }
        continue
      }
      m.rest = n.grown(r, size).placed(box, size)
      placed += m
    }

    if (!drawn) for (m in placed) m.fresh = false else if (drawing) comeAndGo(placed, near, corner)
    pose(placed, corner, density.density)
    if (drawing) for (m in placed) {
      m.lastRest = m.rest?.movedBy(corner)
      m.lastSeen = m.seen?.movedBy(corner)
    }

    // One body for each kind of glass, and in it one shape for each piece or union, each with its own tint.
    val kinds = LinkedHashMap<GlassParameters, ArrayList<Pair<GlassRect, Int>>>()
    val unions = LinkedHashMap<Triple<Name, GlassParameters, Int>, ArrayList<Pair<Member, GlassRect>>>()
    for (m in placed) {
      val look = m.parameters ?: continue
      val r = m.seen ?: continue
      val u = m.node.union
      // A new one waits for the drawing that says where it comes from.
      if (m.fresh) continue
      if (u != null) unions.getOrPut(Triple(u, look, m.tint)) { ArrayList() } += m to r else kinds.getOrPut(look) { ArrayList() } += r to m.tint
    }
    for ((key, all) in unions) kinds.getOrPut(key.second) { ArrayList() } += united(all) to key.third
    for (g in ghosts) g.member.parameters?.let { kinds.getOrPut(it) { ArrayList() } += g.seen to g.member.tint }
    val bodies =
        kinds.flatMap { (look, all) ->
          all.chunked(GlassShaders.MOST_SHAPES).map { some -> GlassBody(some.map { it.first }, look, melt = near, tints = some.map { it.second }) }
        }
    val source = if (inBackdrop()) null else currentValueOf(LocalGlassBackdrop)?.sourceFor(here, matrix, density)
    p.update(bodies + alone, density.density, source, matrix, finger)
  }

  private fun GlassRect.movedBy(o: Offset) = copy(left = left + o.x, top = top + o.y)

  /** A shape of a view of [size] where the view is: in [box], which may be larger or smaller if a layer scales it. */
  private fun GlassRect.placed(box: Rect, size: Size): GlassRect {
    val kx = box.width / size.width
    val ky = box.height / size.height
    val k = minOf(kx, ky)
    return copy(
        left = box.left + left * kx, top = box.top + top * ky, width = width * kx, height = height * ky,
        topLeft = topLeft * k, topRight = topRight * k, bottomRight = bottomRight * k, bottomLeft = bottomLeft * k)
  }

  private fun inBackdrop(): Boolean {
    val b = currentValueOf(LocalGlassBackdrop)?.coordinates ?: return false
    var c: LayoutCoordinates? = coordinates
    while (c != null) {
      if (c === b) return true
      c = c.parentCoordinates
    }
    return false
  }

  /** All shapes of one union as one: around all of them, with the corners that a shape of that size has. */
  private fun united(all: List<Pair<Member, GlassRect>>): GlassRect {
    if (all.size == 1) return all[0].second
    val box = all.map { (_, r) -> Rect(r.left, r.top, r.right, r.bottom) }.reduce { a, b ->
      Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
    val n = all[0].first.node
    val r = shapeOf(n.shape, box.size, LayoutDirection.Ltr, requireDensity()).rect ?: all[0].second
    return r.copy(left = r.left + box.left, top = r.top + box.top, presence = all.maxOf { it.second.presence })
  }

  /**
   * Decides for what is new and what is gone where it comes from and where it goes, once each, and lets what has another
   * place now move there. Distances count from where the others were before.
   */
  private fun comeAndGo(placed: List<Member>, near: Float, corner: Offset) {
    val fresh = placed.filter { it.fresh }
    val gone = ghosts.filter { it.clock == null }
    if (fresh.isEmpty() && gone.isEmpty()) return
    val stay = placed.filter { !it.fresh && it.lastRest != null }
    /** What [r] is next to, or next to by way of [others], which come or go with it: a whole row grows out of one piece. */
    fun next(r: GlassRect, others: List<GlassRect>): Member? {
      val reached = arrayListOf(r)
      val left = others.toMutableList()
      while (true) {
        stay.filter { it.arrival == null }
            .map { m -> m to reached.minOf { m.lastRest!!.gap(it) } }
            .filter { it.second <= near + 1f }
            .minByOrNull { it.second }
            ?.let { return it.first }
        val more = left.filter { o -> reached.any { it.gap(o) <= near + 1f } }
        if (more.isEmpty()) return null
        reached += more
        left -= more.toSet()
      }
    }
    val coming = fresh.filter { it.transition == GlassEffectTransition.matchedGeometry }.mapNotNull { it.rest?.movedBy(corner) }
    val going = gone.filter { it.member.transition == GlassEffectTransition.matchedGeometry }.map { it.member.lastRest ?: it.was }

    val moves = HashSet<Member>()
    for (m in stay) {
      val r = m.rest?.movedBy(corner) ?: continue
      val was = m.lastSeen ?: continue
      if (m.lastRest!!.near(r)) continue
      moves += m
      m.shift = shiftOf(was, r)
    }
    val towards = HashMap<Member, ArrayList<Member>>()
    for (m in fresh) {
      m.fresh = false
      val r = m.rest?.movedBy(corner) ?: continue
      val same = ghosts.firstOrNull { it.member.name != null && it.member.name == m.name }
      if (same != null) {
        // It has only changed its place.
        ghosts -= same
        release(same.member)
        m.shift = shiftOf(if (same.clock == null) same.was else same.seen.movedBy(corner), r)
        continue
      }
      if (m.transition == GlassEffectTransition.identity) continue
      val other = if (m.transition == GlassEffectTransition.matchedGeometry) next(r, coming) else null
      val was = other?.lastSeen
      m.arrival = Arrival(Clock(), other, was?.midX ?: 0f, was?.midY ?: 0f)
      if (other != null) towards.getOrPut(other) { ArrayList() } += m
    }
    for ((m, new) in towards) {
      val r = m.rest?.movedBy(corner) ?: continue
      val all = new.map { it.rest!!.movedBy(corner) }
      // The last one is let go of last.
      new.forEachIndexed { i, n ->
        n.arrival?.waits = m !in moves
        n.arrival?.wait = maxOf(GlassMotion.WAIT - GlassMotion.WAIT_BETWEEN * (new.size - 1 - i), 0.1f)
      }
      // If it makes room anyway, how it does that has the leaning in it already.
      val leans = m !in moves
      goOn(m, r, moves)
      m.swell = Swell(Clock(), if (leans) all.map { it.midX }.average().toFloat() - r.midX else 0f, if (leans) all.map { it.midY }.average().toFloat() - r.midY else 0f)
    }
    for (g in gone) {
      if (g !in ghosts) continue
      g.clock = Clock()
      if (g.member.transition == GlassEffectTransition.matchedGeometry) g.into = next(g.member.lastRest ?: g.was, going)
      g.into?.let {
        if (it in towards) return@let
        goOn(it, it.rest!!.movedBy(corner), moves)
        it.swell = Swell(Clock(), 0f, 0f)
      }
    }
  }

  /** What is still in motion when something new begins goes on from where it is seen. */
  private fun goOn(m: Member, r: GlassRect, moves: Set<Member>) {
    val was = m.lastSeen ?: return
    if (m !in moves && (m.swell != null || m.shift != null)) m.shift = shiftOf(was, r)
  }

  private fun shiftOf(from: GlassRect, to: GlassRect) = Shift(Clock(), from.midX - to.midX, from.midY - to.midY, from.width - to.width, from.height - to.height)

  private val GlassRect.midX: Float
    get() = left + width / 2f

  private val GlassRect.midY: Float
    get() = top + height / 2f

  private fun GlassRect.near(o: GlassRect) =
      abs(left - o.left) < 1f && abs(top - o.top) < 1f && abs(width - o.width) < 1f && abs(height - o.height) < 1f

  /** The same about [x], [y] with another size. Corners stay as round as they are, if there is room, and half circles stay that. */
  private fun GlassRect.about(x: Float, y: Float, w: Float, h: Float): GlassRect {
    val most = minOf(w, h) / 2f
    val round = side / 2f - 0.5f
    fun corner(c: Float) = if (c >= round) most else minOf(c, most)
    return copy(
        left = x - w / 2f, top = y - h / 2f, width = w, height = h,
        topLeft = corner(topLeft), topRight = corner(topRight), bottomRight = corner(bottomRight), bottomLeft = corner(bottomLeft))
  }

  /** Where everything is seen right now, given its place. */
  private fun pose(placed: List<Member>, corner: Offset, density: Float) {
    // What others grow out of comes first.
    for (m in placed) if (m.arrival?.clock?.done == true) m.arrival = null
    for (m in placed.sortedBy { if (it.arrival?.out != null) 1 else 0 }) {
      val r = m.rest ?: continue
      if (m.shift?.clock?.done == true) m.shift = null
      if (m.swell?.clock?.done == true) m.swell = null
      var x = r.midX
      var y = r.midY
      var w = r.width
      var h = r.height
      val swell = m.swell
      m.shift?.let {
        val t = it.clock.seconds
        val left = 1f - if (swell != null && t >= 0f) GlassMotion.makeRoom(t) else it.clock.settled
        x += it.x * left
        y += it.y * left
        w = maxOf(w + it.w * left, 1f)
        h = maxOf(h + it.h * left, 1f)
      }
      if (swell != null && swell.clock.seconds >= 0f) {
        val t = swell.clock.seconds
        w += GlassMotion.swell(t, w / density, true) * density
        h += GlassMotion.swell(t, h / density, false) * density
        val far = hypot(swell.x, swell.y)
        if (far > 1f) {
          val by = GlassMotion.lean(t, far / density) * density / far
          x += swell.x * by
          y += swell.y * by
        }
      }
      var alpha = 1f
      var presence = r.presence
      val a = m.arrival
      if (a != null) {
        val nest = a.out?.takeIf { it in placed }?.seen
        val rest = a.out?.rest
        if (nest != null && rest != null) {
          val u = a.clock.grown(if (a.waits) a.wait else 0f)
          val k = GlassMotion.SEED + (1f - GlassMotion.SEED) * u
          val sw = minOf(rest.width, r.width)
          val sh = minOf(rest.height, r.height)
          w = (sw + (r.width - sw) * u) * k * nest.width / rest.width
          h = (sh + (r.height - sh) * u) * k * nest.height / rest.height
          // It starts where the other one is nearest to its place.
          fun start(mid: Float, side: Float, own: Float, to: Float) = to.coerceIn(mid - (side - own) / 2f, mid + (side - own) / 2f)
          if (a.waits && a.clock.seconds >= 0f) {
            x = start(nest.midX, rest.width, sw, r.midX).let { it + (r.midX - it) * u }
            y = start(nest.midY, rest.height, sh, r.midY).let { it + (r.midY - it) * u }
          } else {
            val part = if (a.clock.seconds >= 0f) GlassMotion.part(a.clock.seconds) else u
            x = start(a.x - corner.x, rest.width, sw, r.midX).let { it + (r.midX - it) * part }
            y = start(a.y - corner.y, rest.height, sh, r.midY).let { it + (r.midY - it) * part }
          }
          alpha = u.coerceIn(0f, 1f)
        } else {
          val u = a.clock.settled
          val k = GlassMotion.LOOSE + (1f - GlassMotion.LOOSE) * u
          w *= k
          h *= k
          alpha = u.coerceIn(0f, 1f)
          presence *= alpha
        }
      }
      val still = m.shift == null && swell == null && a == null
      m.seen = if (still) r else r.about(x, y, maxOf(w, 0f), maxOf(h, 0f)).copy(presence = presence)
      m.pose = if (still) null else Pose(x - r.midX, y - r.midY, h / r.height, alpha)
    }

    val done = ArrayList<Ghost>()
    for (g in ghosts) {
      val c = g.clock
      if (c == null) {
        g.seen = g.was.movedBy(-corner)
        continue
      }
      if (c.done) {
        done += g
        continue
      }
      val r = g.was.movedBy(-corner)
      val into = g.into?.takeIf { it in placed }?.rest
      if (into != null) {
        val u = c.grown()
        val k = 1f + (GlassMotion.SEED - 1f) * u
        val sw = minOf(into.width, r.width)
        val sh = minOf(into.height, r.height)
        val tx = r.midX.coerceIn(into.midX - (into.width - sw) / 2f, into.midX + (into.width - sw) / 2f)
        val ty = r.midY.coerceIn(into.midY - (into.height - sh) / 2f, into.midY + (into.height - sh) / 2f)
        val w = maxOf((r.width + (sw - r.width) * u) * k, 0f)
        val h = maxOf((r.height + (sh - r.height) * u) * k, 0f)
        val x = r.midX + (tx - r.midX) * u
        val y = r.midY + (ty - r.midY) * u
        g.seen = r.about(x, y, w, h)
        g.pose = Pose(x - r.midX, y - r.midY, h / r.height, (1f - u).coerceIn(0f, 1f) * g.alpha)
      } else {
        val u = c.settled.coerceIn(0f, 1f)
        val k = 1f + (GlassMotion.LOOSE - 1f) * u
        g.seen = r.about(r.midX, r.midY, r.width * k, r.height * k).copy(presence = r.presence * (1f - u))
        g.pose = Pose(0f, 0f, k, (1f - u) * (1f - u) * g.alpha)
      }
    }
    for (g in done) {
      ghosts -= g
      release(g.member)
    }
  }

  private class Moved(val of: Any, val at: Offset, val outline: GlassOutline)

  private val outlines = HashMap<Member, Moved>()

  /** [o] where [m] is in the container. */
  private fun moved(m: Member, o: GlassOutline, box: Rect): GlassOutline {
    outlines.keys.retainAll(members.toSet())
    outlines[m]?.let { if (it.of === o && it.at == box.topLeft) return it.outline }
    return o.movedBy(box.left, box.top).also { outlines[m] = Moved(o, box.topLeft, it) }
  }

  companion object Key
}
