/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import io.github.mrfruitdude.liquidglass.GlassParameters
import kotlin.math.PI

/**
 * What glass looks like and how it behaves. Start from [regular] or [clear] and go on from there:
 *
 *     Glass.regular.tint(Color.Blue).interactive()
 *     Glass.clear.aberration(0.1f).lensing(1.2f).frosting(7.dp).depth(18.dp).highlight(1f).saturation(1.25f)
 *
 * @property parameters every number of the look; see [GlassParameters]
 * @property tint [Color.Unspecified] for none
 * @property isInteractive whether it answers a finger
 */
@Immutable
public class Glass
private constructor(public val parameters: GlassParameters, public val tint: Color, public val isInteractive: Boolean, internal val isIdentity: Boolean) {
  /** Glass of one's own making. */
  public constructor(parameters: GlassParameters) : this(parameters, Color.Unspecified, false, false)

  /** The same glass with a colour in it. Its alpha says how strong it is; null takes it out. */
  public fun tint(color: Color?): Glass = Glass(parameters, color ?: Color.Unspecified, isInteractive, isIdentity)

  /** The same glass, which grows and lights up under a finger. */
  public fun interactive(isEnabled: Boolean = true): Glass = Glass(parameters, tint, isEnabled, isIdentity)

  // --- tuning --------------------------------------------------------------------------------------
  // Each is a plain number, 0 is off, and they can follow each other in any order. An animated number does as well.

  /**
   * How far red and blue part where the edge bends what is behind it, as a share of the bend: 0 to 0.5. [regular] and [clear]
   * have 0.06, which is seen as depth and not as a rainbow; [prism] has 0.25, [control] has none.
   */
  public fun aberration(amount: Float): Glass = with(parameters.copy(aberration = amount))

  /** How strongly the edge bends what is behind it: 0 to 2. 1 is as the preset does it. */
  public fun lensing(strength: Float): Glass = with(parameters.copy(lensing = strength))

  /** How far in the bent edge reaches: 0 to 40 dp. [regular] has 20 dp, [clear] too. */
  public fun depth(depth: Dp): Glass = with(parameters.copy(depth = depth.value))

  /** Blur of what is behind the glass, as a standard deviation: 0 to 30 dp. [regular] has 5 dp, [clear] 4.7 dp. */
  public fun frosting(radius: Dp): Glass = with(parameters.copy(frosting = radius.value))

  /** The bright rim, with the dark line beside it: 0 to 2. 1 is as the preset does it. */
  public fun highlight(strength: Float): Glass = with(parameters.copy(highlight = strength))

  /** The same, with the light coming from [angle] degrees: 90 is from above, 0 from the left, 180 from the right. */
  public fun highlight(strength: Float, angle: Float): Glass =
      with(parameters.copy(highlight = strength, lightAngle = angle * (PI / 180).toFloat()))

  /** Light added to all of the glass, or taken from it: -1 to 1, 0 is none. */
  public fun brightness(lift: Float): Glass = with(parameters.copy(brightness = lift))

  /** Strength of the colours behind the glass: 0 is grey, 1 leaves them as they are, up to 2. Presets are at 1.2 or so. */
  public fun saturation(amount: Float): Glass = with(parameters.copy(saturation = amount))

  /** The shadow around the glass: 0 to 2. [regular] has 1, [clear] has 0. */
  public fun shadow(strength: Float): Glass = with(parameters.copy(shadow = strength))

  /** How much [interactive] glass grows under a finger: 0 to 2. 1, some 8 dp each way, is the default. */
  public fun pressGrowth(amount: Float): Glass = with(parameters.copy(pressGrowth = amount))

  /** The same glass with any other of its numbers changed. */
  public fun parameters(change: GlassParameters.() -> GlassParameters): Glass = with(parameters.change())

  /**
   * What signs on this glass are made of, see [Modifier.glassInk]: the glass itself without its edge, brighter by [lift] and
   * with half as much colour again.
   */
  public fun ink(lift: Float = INK_LIFT): Glass =
      with(
          parameters.copy(
              lensing = 0f, aberration = 0f, highlight = 0f, shadow = 0f, bleedAmount = 0f, outsideShare = 0f, smallBlur = 1f,
              brightness = parameters.brightness + lift, saturation = parameters.saturation * 1.5f))

  private fun with(p: GlassParameters) = Glass(p, tint, isInteractive, isIdentity)

  internal val tintArgb: Int
    get() = if (tint.isSpecified) tint.toArgb() else 0

  override fun equals(other: Any?): Boolean =
      other is Glass && parameters == other.parameters && tint == other.tint && isInteractive == other.isInteractive && isIdentity == other.isIdentity

  override fun hashCode(): Int = 31 * (31 * parameters.hashCode() + tint.hashCode()) + (if (isInteractive) 2 else 0) + if (isIdentity) 1 else 0

  override fun toString(): String = "Glass(tint=$tint, isInteractive=$isInteractive, isIdentity=$isIdentity, parameters=$parameters)"

  /** The variants. */
  public companion object {
    /** How much brighter than the glass signs are that are made of it, as it was measured. */
    public const val INK_LIFT: Float = 32f / 255f

    /** Milky glass on which words are easy to read, whatever lies behind it. The default. */
    public val regular: Glass = Glass(GlassParameters.Regular)

    /** Glass that shows nearly all of what is behind it. Over bright pictures darken those a little for words on it. */
    public val clear: Glass = Glass(GlassParameters.Clear)

    /**
     * The glass of a control panel, by numbers measured px by px: strongly bent, even in colour, and calm enough for white
     * signs on it. It is made for a darkened screen, see `GlassParameters.Control`. For grey signs there is [Modifier.glassInk].
     */
    public val control: Glass = Glass(GlassParameters.Control)

    /** Like etched glass: only colours and light come through. */
    public val frosted: Glass = Glass(GlassParameters.Frosted)

    /** Like a thick block of polished glass: sharp, strongly bent, with a bright edge. */
    public val crystal: Glass = Glass(GlassParameters.Crystal)

    /** A wide edge that takes light apart into its colours. */
    public val prism: Glass = Glass(GlassParameters.Prism)

    /** No glass at all: the content is drawn as if there were no effect. */
    public val identity: Glass = Glass(GlassParameters(), Color.Unspecified, false, true)
  }
}

/** Between [start] (0) and [stop] (1), number by number, for an animation from one look to another. */
public fun lerp(start: Glass, stop: Glass, fraction: Float): Glass {
  val none = start.tint.isUnspecified && stop.tint.isUnspecified
  // A tint that is only on one side fades.
  val from = start.tint.takeOrElse { stop.tint.copy(alpha = 0f) }
  val to = stop.tint.takeOrElse { start.tint.copy(alpha = 0f) }
  val rest = if (fraction < 0.5f) start else stop
  return Glass(start.parameters.lerp(stop.parameters, fraction))
      .tint(if (none) null else lerp(from, to, fraction))
      .interactive(rest.isInteractive)
}

/** The glass that is meant where none is named, see [ProvideGlassStyle]. */
public val LocalGlassStyle: ProvidableCompositionLocal<Glass> = compositionLocalOf { Glass.regular }

/**
 * Makes [glass] the default in [content], for a whole app or a part of it: `glassEffect()` and [GlassButton] take it. What names
 * its own glass keeps that; `LocalGlassStyle.current.interactive()` goes on from the default.
 *
 *     ProvideGlassStyle(Glass.regular.aberration(0.1f).frosting(7.dp)) { App() }
 */
@Composable
public fun ProvideGlassStyle(glass: Glass, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalGlassStyle provides glass, content = content)
}
