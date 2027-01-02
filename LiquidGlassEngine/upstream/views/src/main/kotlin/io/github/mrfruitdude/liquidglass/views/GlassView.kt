/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.GlassShaders
import io.github.mrfruitdude.liquidglass.engine.GlassBody
import io.github.mrfruitdude.liquidglass.engine.GlassPainter
import io.github.mrfruitdude.liquidglass.engine.GlassSource
import io.github.mrfruitdude.liquidglass.engine.PictureSource
import java.util.WeakHashMap

/**
 * What the glass of a [GlassView] looks like, as `UIGlassEffect` says it.
 *
 * To tune it, change its [parameters]: `GlassEffect(GlassParameters.Regular.copy(aberration = 0.1f, frosting = 7f))`.
 *
 * @property parameters every number of the look; the first ones, from `lensing` to `pressGrowth`, are for tuning
 * @property tintColor an ARGB colour whose alpha says how strong it is, or null
 * @property isInteractive whether it grows and lights up under a finger
 */
public data class GlassEffect(val parameters: GlassParameters, val tintColor: Int? = null, val isInteractive: Boolean = false) {
  /** The two that are there. */
  public enum class Style(internal val parameters: GlassParameters) {
    /** Milky, for words on anything. */
    Regular(GlassParameters.Regular),

    /** Shows nearly all of what is behind it. */
    Clear(GlassParameters.Clear),

    /** The glass of a control panel, for a darkened screen. */
    Control(GlassParameters.Control),

    /** Only colours and light come through. */
    Frosted(GlassParameters.Frosted),

    /** Sharp, strongly bent, with a bright edge. */
    Crystal(GlassParameters.Crystal),

    /** Takes light apart into its colours at a wide edge. */
    Prism(GlassParameters.Prism),
  }

  /** Glass of a [style]. */
  public constructor(style: Style = Style.Regular, tintColor: Int? = null, isInteractive: Boolean = false) : this(style.parameters, tintColor, isInteractive)

  /** The default for a whole app. */
  public companion object {
    /** What a [GlassView] looks like that was not told otherwise, by [GlassView.effect] or [setGlassStyle]. */
    @JvmStatic public var standard: GlassEffect = GlassEffect()
  }
}

private val styles = WeakHashMap<View, GlassEffect>()

/** Makes [effect] the default for all glass in this view, a part of an app or all of it. Null takes that back. */
public fun ViewGroup.setGlassStyle(effect: GlassEffect?) {
  if (effect == null) styles.remove(this) else styles[this] = effect
  invalidate()
}

/** The corners of a [GlassView], in dp, as `UICornerConfiguration` says them. */
public class CornerConfiguration private constructor(private val radii: FloatArray?, private val most: Float) {
  internal fun rect(w: Float, h: Float, density: Float): GlassRect {
    val r = radii ?: return minOf(minOf(w, h) / 2f, most * density).let { GlassRect(0f, 0f, w, h, it, smoothing = 1f) }
    return GlassRect(0f, 0f, w, h, r[0] * density, r[1] * density, r[2] * density, r[3] * density, 1f)
  }

  /** The kinds there are. */
  public companion object {
    /** Half circles at the short sides, but no larger than [maximumRadius]. */
    public fun capsule(maximumRadius: Float = Float.MAX_VALUE): CornerConfiguration = CornerConfiguration(null, maximumRadius)

    /** All four alike. */
    public fun corners(radius: Float): CornerConfiguration = CornerConfiguration(FloatArray(4) { radius }, 0f)

    /** Each on its own. */
    public fun corners(topLeftRadius: Float, topRightRadius: Float, bottomLeftRadius: Float, bottomRightRadius: Float): CornerConfiguration =
        CornerConfiguration(floatArrayOf(topLeftRadius, topRightRadius, bottomRightRadius, bottomLeftRadius), 0f)
  }
}

/** What a view draws, for the glass over it. */
private class ViewSource(private val view: View) : GlassSource {
  override val width: Float
    get() = view.width.toFloat()

  override val height: Float
    get() = view.height.toFloat()

  override fun draw(canvas: Canvas) = view.draw(canvas)
}

/** What a [GlassView] and a [GlassContainerView] have in common: a backdrop, and drawing before each frame. */
public abstract class GlassDrawingView internal constructor(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
  private val painter = GlassPainter()
  private val matrix = Matrix()
  private var drawn = false
  private val before = ViewTreeObserver.OnPreDrawListener {
    if (drawn) refresh()
    true
  }

  init {
    setWillNotDraw(false)
  }

  /**
   * The view that is seen through the glass: one that lies behind this, such as the list or the picture next to it in the same
   * parent. It must not contain this view. Without one the glass is a plain translucent pane.
   */
  public var backdrop: View? = null
    set(value) {
      field = value
      source = null
      invalidate()
    }

  /** In place of a [backdrop], a fixed picture that fills the window, cut to its shape. Less work than a view. */
  public var picture: Bitmap? = null
    set(value) {
      field = value
      source = null
      invalidate()
    }

  private var source: GlassSource? = null

  /** The glass that this view draws, in its own px. */
  internal abstract fun bodies(density: Float): List<GlassBody>

  internal abstract fun finger(): GlassFinger

  internal open val draws: Boolean
    get() = true

  private fun sourceNow(): GlassSource? {
    if (Build.VERSION.SDK_INT < 29) return null
    val p = picture
    val root = rootView
    val from = if (p != null) root else backdrop ?: return null
    if (from.width == 0 || from.height == 0) return null
    if (p == null) {
      var up = parent
      while (up != null) {
        if (up === from) return null
        up = up.parent
      }
    }
    // From the px of what is behind to those of the window, and from there back to those of this view.
    val here = Matrix()
    transformMatrixToGlobal(here)
    if (!here.invert(here)) return null
    matrix.reset()
    from.transformMatrixToGlobal(matrix)
    matrix.postConcat(here)
    val s = source
    if (p != null) {
      if (s != null && s.width == from.width.toFloat() && s.height == from.height.toFloat()) return s
      return PictureSource(p, from.width.toFloat(), from.height.toFloat()).also { source = it }
    }
    return s ?: ViewSource(from).also { source = it }
  }

  private fun refresh() {
    val density = resources.displayMetrics.density
    if (draws) painter.update(bodies(density), density, sourceNow(), matrix, finger())
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    if (!draws) return
    refresh()
    painter.draw(canvas)
    drawn = true
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    viewTreeObserver.addOnPreDrawListener(before)
  }

  override fun onDetachedFromWindow() {
    viewTreeObserver.removeOnPreDrawListener(before)
    painter.release()
    drawn = false
    super.onDetachedFromWindow()
  }
}

/**
 * A frame with glass behind its children: `UIVisualEffectView` with a `UIGlassEffect`.
 *
 *     GlassView(context).apply {
 *       effect = GlassEffect(GlassEffect.Style.Regular, isInteractive = true)
 *       cornerConfiguration = CornerConfiguration.capsule()
 *       backdrop = list
 *     }
 *
 * A shadow reaches out of the view: its parent needs `clipChildren = false` to show it.
 */
public open class GlassView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : GlassDrawingView(context, attrs) {
  private var named = false

  /** The look. Null is no glass. Until it is set it is that of [setGlassStyle] further out, or [GlassEffect.standard]. */
  public var effect: GlassEffect? = null
    get() = if (named) field else usual()
    set(value) {
      field = value
      named = true
      changed()
    }

  private fun usual(): GlassEffect {
    if (styles.isNotEmpty()) {
      var up = parent
      while (up is View) {
        styles[up]?.let { return it }
        up = up.parent
      }
    }
    return GlassEffect.standard
  }

  /** The shape. */
  public var cornerConfiguration: CornerConfiguration = CornerConfiguration.capsule()
    set(value) {
      field = value
      changed()
    }

  private var host: GlassContainerView? = null
  private var press = 0f
  private var x0 = 0f
  private var y0 = 0f
  private var animator: ValueAnimator? = null

  override val draws: Boolean
    get() = host == null

  private fun changed() {
    invalidate()
    host?.invalidate()
  }

  internal fun rect(density: Float): GlassRect = cornerConfiguration.rect(width.toFloat(), height.toFloat(), density)

  override fun bodies(density: Float): List<GlassBody> {
    val e = effect ?: return emptyList()
    return listOf(GlassBody(listOf(rect(density)), e.parameters, e.tintColor ?: 0))
  }

  override fun finger(): GlassFinger =
      if (press <= 0f) GlassFinger.None else GlassFinger(x0, y0, 0.55f * maxOf(width, height) * (0.35f + 0.85f * press), press.coerceAtMost(1f), press.coerceAtMost(1f))

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    val taken = super.dispatchTouchEvent(event)
    if (effect?.isInteractive != true) return taken
    x0 = event.x
    y0 = event.y
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> to(1f, 125)
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> to(0f, 280)
      else -> changed()
    }
    // Nobody wants the rest of it, so it will not come.
    if (!taken && event.actionMasked == MotionEvent.ACTION_DOWN) to(0f, 280)
    return taken
  }

  private fun to(target: Float, ms: Long) {
    animator?.cancel()
    animator =
        ValueAnimator.ofFloat(press, target).apply {
          duration = ms
          interpolator = PathInterpolator(0.2f, 0.6f, 0.4f, 1f)
          addUpdateListener {
            press = it.animatedValue as Float
            // As much for a button as for a card, in dp.
            val k = 1f + minOf(0.17f, 16f * resources.displayMetrics.density / maxOf(width, height, 1)) * press * (effect?.parameters?.pressGrowth ?: 0f)
            scaleX = k
            scaleY = k
            changed()
          }
          start()
        }
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    var up = parent
    while (up != null && up !is GlassContainerView) up = up.parent
    host = up as? GlassContainerView
    host?.add(this)
  }

  override fun onDetachedFromWindow() {
    animator?.cancel()
    press = 0f
    scaleX = 1f
    scaleY = 1f
    host?.remove(this)
    host = null
    super.onDetachedFromWindow()
  }
}

/**
 * Draws the glass of every [GlassView] in it together, behind all of them, and melts what is close to each other:
 * `UIVisualEffectView` with a `UIGlassContainerEffect`. The [backdrop] is set on this view alone.
 */
public open class GlassContainerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : GlassDrawingView(context, attrs) {
  /**
   * Edges that lie opposite reach out for each other when they are closer than this, and touch at half of it, dp. Pieces of the
   * same look melt, whatever their tints.
   */
  public var spacing: Float = 8f
    set(value) {
      field = value
      invalidate()
    }

  private val members = ArrayList<GlassView>()

  internal fun add(v: GlassView) {
    members += v
    invalidate()
  }

  internal fun remove(v: GlassView) {
    members -= v
    invalidate()
  }

  private val at = Matrix()

  /** Where [v] is in here, and how much larger than itself, as left, top, scale. */
  private fun place(v: View): FloatArray {
    at.reset()
    var c: View = v
    while (c !== this) {
      at.postConcat(c.matrix)
      at.postTranslate(c.left.toFloat(), c.top.toFloat())
      val up = c.parent as? View ?: break
      at.postTranslate(-up.scrollX.toFloat(), -up.scrollY.toFloat())
      c = up
    }
    val p = floatArrayOf(0f, 0f)
    at.mapPoints(p)
    return floatArrayOf(p[0], p[1], at.mapRadius(1f))
  }

  override fun bodies(density: Float): List<GlassBody> {
    val looks = LinkedHashMap<GlassParameters, ArrayList<Pair<GlassRect, Int>>>()
    for (v in members) {
      val e = v.effect ?: continue
      if (v.width == 0 || v.height == 0 || !v.isShown) continue
      val (x, y, k) = place(v)
      looks.getOrPut(e.parameters) { ArrayList() } +=
          v.rect(density).run { GlassRect(x, y, width * k, height * k, topLeft * k, topRight * k, bottomRight * k, bottomLeft * k, smoothing, v.alpha) } to (e.tintColor ?: 0)
    }
    return looks.flatMap { (p, all) ->
      all.chunked(GlassShaders.MOST_SHAPES).map { some -> GlassBody(some.map { it.first }, p, melt = spacing * density, tints = some.map { it.second }) }
    }
  }

  override fun finger(): GlassFinger {
    val v = members.maxByOrNull { it.finger().strength } ?: return GlassFinger.None
    val f = v.finger()
    if (f.strength <= 0f) return GlassFinger.None
    val (x, y, k) = place(v)
    return f.copy(x = x + f.x * k, y = y + f.y * k)
  }
}
