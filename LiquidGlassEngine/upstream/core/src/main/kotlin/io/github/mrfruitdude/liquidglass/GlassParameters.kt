/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Every number of the glass. Lengths are dp, angles are radians, strengths are shares of 1.
 *
 * The first ones, down to [pressGrowth], are what one turns to make a look one's own; 0 is off for each of them. The rest is
 * what a preset is made of. Start from a preset and `copy` it. The shaders have the same settings by the same names.
 *
 * Not every way of drawing uses every field: without shaders (before Android 13) colours part at the bright line only and
 * not in what is bent, and there is no bleed.
 *
 * @property lensing how strongly the edge bends what is behind it: 0 to 2, 1 is by [refractionAmount]
 * @property depth how far in the bent edge reaches, 0 to 40 dp
 * @property aberration by this share of the bend red falls short of green and blue goes beyond it, 0 to 0.5
 * @property frosting blur of what is behind the glass, as a standard deviation: 0 to 30 dp
 * @property highlight light and dark along the edge: 0 to 2, 1 is by the rim, the glow and the hairline below
 * @property lightAngle where the light comes from: a quarter turn (the default) is straight above
 * @property brightness added to all of the glass, -1 to 1
 * @property saturation of the colours behind the glass: 0 is grey, 1 leaves them as they are, up to 2
 * @property shadow around the glass: 0 to 2, 1 is by the two shadows below
 * @property pressGrowth how much interactive glass grows under a finger: 0 to 2, 1 is about 8 dp each way
 * @property refractionAmount at its very edge the glass shows what lies this much further in
 * @property outsideAmount in its outermost part the glass also catches light from this far outside
 * @property outsideShare how much of its light that is at the very edge
 * @property outsideFade how deep that share has gone down to a third
 * @property faceWhite what white behind the glass becomes, before any light; may be above 1
 * @property faceBlack what black behind the glass becomes: the higher, the milkier
 * @property glowTop soft light along the edge where it faces the light; it multiplies what is there
 * @property glowBottom the same where the edge faces away from the light
 * @property glowSide the same where the edge faces sideways
 * @property glowWidth how far in the glow reaches
 * @property glowPower the higher, the sooner the glow falls off towards the sides
 * @property rimTop the bright line where the edge faces the light (the key light)
 * @property rimBottom the same where it faces away (the fill light)
 * @property rimSide the same where it faces sideways
 * @property rimDepth how deep the line lies
 * @property rimWidth half its width
 * @property rimPower the higher, the sooner the line falls off towards the sides
 * @property rimAberration how far apart the red, the green and the blue line would lie if [aberration] were 1
 * @property rimSpread how evenly the line goes round: 0 is by [rimPower] alone, 1 by the angle alone
 * @property rimTint how much of the glass's own colour the line and the sheen take on; 0 is plain white
 * @property sheen soft light below the line, added where the edge faces the light or away from it
 * @property sheenWidth how deep it reaches
 * @property hairline strength of the dark line on the outline
 * @property hairlineDepth how deep it lies; below 0 it is outside and does not darken the glass
 * @property hairlineWidth half its width
 * @property hairlineFacing share that it loses where the edge faces the light
 * @property bleedAmount near the edge the colour from this much further in shines through; 0 is none
 * @property bleedHeight depth down to which it is seen
 * @property bleedSaturation its saturation
 * @property bleedLighten how much of it lightens what is there
 * @property bleedNormal how much of it is laid over what is there
 * @property shadowOpacity of the soft shadow around the glass
 * @property shadowRadius how far that reaches
 * @property shadowOffset how far below the glass it lies
 * @property ringShadowOpacity of a second shadow in the shape of a ring
 * @property ringShadowOffset how far below the glass that lies
 * @property ringShadowStroke how wide it is
 * @property ringShadowBlur how soft
 * @property smallSize a pane whose short side is this (or less) bends by [smallRefraction] and blurs by [smallBlur]
 * @property fullSize from this short side on bend and blur are as given
 * @property smallRefraction see [smallSize]; a share of the bend
 * @property smallBlur see [smallSize]; a share of [frosting]
 */
public data class GlassParameters(
    val lensing: Float = 1f,
    val depth: Float = 20f,
    val aberration: Float = 0f,
    val frosting: Float = 0f,
    val highlight: Float = 1f,
    val lightAngle: Float = (PI / 2).toFloat(),
    val brightness: Float = 0f,
    val saturation: Float = 1f,
    val shadow: Float = 1f,
    val pressGrowth: Float = 1f,
    val refractionAmount: Float = 0f,
    val outsideAmount: Float = 0f,
    val outsideShare: Float = 0f,
    val outsideFade: Float = 0.5f,
    val faceWhite: Float = 1f,
    val faceBlack: Float = 0f,
    val glowTop: Float = 0f,
    val glowBottom: Float = 0f,
    val glowSide: Float = 0f,
    val glowWidth: Float = 13f,
    val glowPower: Float = 3f,
    val rimTop: Float = 0f,
    val rimBottom: Float = 0f,
    val rimSide: Float = 0f,
    val rimDepth: Float = 1f,
    val rimWidth: Float = 1f,
    val rimPower: Float = 2.4f,
    val rimAberration: Float = 0f,
    val rimSpread: Float = 0f,
    val rimTint: Float = 0f,
    val sheen: Float = 0f,
    val sheenWidth: Float = 8f,
    val hairline: Float = 0f,
    val hairlineDepth: Float = 0f,
    val hairlineWidth: Float = 0.7f,
    val hairlineFacing: Float = 0f,
    val bleedAmount: Float = 0f,
    val bleedHeight: Float = 0f,
    val bleedSaturation: Float = 1f,
    val bleedLighten: Float = 0f,
    val bleedNormal: Float = 0f,
    val shadowOpacity: Float = 0f,
    val shadowRadius: Float = 0f,
    val shadowOffset: Float = 0f,
    val ringShadowOpacity: Float = 0f,
    val ringShadowOffset: Float = 0f,
    val ringShadowStroke: Float = 0f,
    val ringShadowBlur: Float = 0f,
    val smallSize: Float = 60f,
    val fullSize: Float = 150f,
    val smallRefraction: Float = 1f,
    val smallBlur: Float = 1f,
) {
  /** The same glass, [k] times as large: every length is multiplied, every strength stays. */
  public fun scaled(k: Float): GlassParameters =
      copy(
          refractionAmount = refractionAmount * k,
          outsideAmount = outsideAmount * k,
          outsideFade = outsideFade * k,
          sheenWidth = sheenWidth * k,
          depth = depth * k,
          frosting = frosting * k,
          glowWidth = glowWidth * k,
          rimDepth = rimDepth * k,
          rimWidth = rimWidth * k,
          rimAberration = rimAberration * k,
          hairlineDepth = hairlineDepth * k,
          hairlineWidth = hairlineWidth * k,
          bleedAmount = bleedAmount * k,
          bleedHeight = bleedHeight * k,
          shadowRadius = shadowRadius * k,
          shadowOffset = shadowOffset * k,
          ringShadowOffset = ringShadowOffset * k,
          ringShadowStroke = ringShadowStroke * k,
          ringShadowBlur = ringShadowBlur * k,
          smallSize = smallSize * k,
          fullSize = fullSize * k)

  /**
   * What a pane with a short side of [side] dp is drawn with: bend and blur grow with the size between [smallSize] and
   * [fullSize].
   */
  public fun forSize(side: Float): GlassParameters {
    val t = if (fullSize > smallSize) ((side - smallSize) / (fullSize - smallSize)).coerceIn(0f, 1f) else 1f
    val bend = refractionAmount * (smallRefraction + (1f - smallRefraction) * t)
    val bleed = if (bleedHeight > 0f) (side * 0.45f / bleedHeight).coerceAtMost(1f) else 1f
    return copy(
        bleedAmount = bleedAmount * bleed, bleedHeight = bleedHeight * bleed,
        refractionAmount = bend, frosting = frosting * (smallBlur + (1f - smallBlur) * t))
  }

  /** Between this glass (0) and [to] (1), number by number: for a look that changes little by little. */
  public fun lerp(to: GlassParameters, t: Float): GlassParameters {
    val a = numbers()
    val b = to.numbers()
    return of(FloatArray(a.size) { a[it] + (b[it] - a[it]) * t })
  }

  private fun numbers(): FloatArray =
      floatArrayOf(
          lensing, depth, aberration, frosting, highlight, lightAngle, brightness, saturation, shadow, pressGrowth,
          refractionAmount, outsideAmount, outsideShare, outsideFade, faceWhite, faceBlack, glowTop, glowBottom,
          glowSide, glowWidth, glowPower, rimTop, rimBottom, rimSide, rimDepth, rimWidth, rimPower, rimAberration,
          rimSpread, rimTint, sheen, sheenWidth, hairline, hairlineDepth, hairlineWidth, hairlineFacing, bleedAmount,
          bleedHeight, bleedSaturation, bleedLighten, bleedNormal, shadowOpacity, shadowRadius, shadowOffset,
          ringShadowOpacity, ringShadowOffset, ringShadowStroke, ringShadowBlur, smallSize, fullSize, smallRefraction,
          smallBlur)

  /** How much the edge bends at depth [d], 0 to 1: the profile of a quarter circle, which all glass that was measured has. */
  public fun lens(d: Float): Float {
    val t = (1f - max(d, 0f) / max(depth, 1e-3f)).coerceIn(0f, 1f)
    return 1f - sqrt(max(1f - t * t, 0f))
  }

  /** The depth that is seen at depth [d]. */
  public fun source(d: Float): Float = d + refractionAmount * lensing * lens(d)

  /** How far the edge faces the light, for its outward normal: -1 is straight at it, 1 straight away. */
  public fun facing(nx: Float, ny: Float): Float = nx * lightX + ny * lightY

  /** The bright line at depth [d] where the edge faces by [facing]. [way] is -1 for red, 0 for green, 1 for blue. */
  public fun rim(d: Float, facing: Float, way: Int = 0): Float {
    val x = abs(d - rimDepth - way * rimAberration * aberration) / rimWidth.coerceAtLeast(1e-3f)
    val up = min(abs(facing), 1f)
    val way = max(up, 1e-4f).pow(rimPower) * (1f - rimSpread) + (1f - sqrt(1f - up * up)) * rimSpread
    return highlight * (rimSide + ((if (facing < 0f) rimTop else rimBottom) - rimSide) * way) * (1f - x).coerceAtLeast(0f)
  }

  /** The glow at depth [d] where the edge faces by [facing]. */
  public fun glow(d: Float, facing: Float): Float =
      highlight * by(facing, glowTop, glowBottom, glowSide, glowPower) * (1f - smooth(0f, glowWidth.coerceAtLeast(0.01f), d.coerceAtLeast(0f)))

  /** The sheen at depth [d] where the edge faces by [facing]. */
  public fun sheen(d: Float, facing: Float): Float {
    if (sheen <= 0f || d >= sheenWidth) return 0f
    val up = ((min(abs(facing), 1f) - 0.19f) / 0.81f).coerceIn(1e-4f, 1f)
    val begins = ((d - 0.0622f * sheenWidth) / (0.0645f * sheenWidth)).coerceIn(0f, 1f)
    return highlight * sheen * (1f - max(d, 0f) / sheenWidth).pow(2.34f) * up.pow(5.165f) * begins
  }

  /** How much light the dark line takes at depth [d] where the edge faces by [facing]. */
  public fun hair(d: Float, facing: Float = 0f): Float =
      (hairline * highlight * (1f - abs(d - hairlineDepth) / hairlineWidth.coerceAtLeast(1e-3f))).coerceIn(0f, 1f) *
          (1f - hairlineFacing * min(abs(facing), 1f).coerceAtLeast(1e-4f).pow(1.18f))

  /** The unit vector [lightAngle] stands for, with y downwards. */
  public val lightX: Float
    get() = cos(lightAngle)

  /** See [lightX]. */
  public val lightY: Float
    get() = sin(lightAngle)

  private fun by(f: Float, t: Float, b: Float, s: Float, p: Float) =
      s + ((if (f < 0f) t else b) - s) * min(abs(f), 1f).coerceAtLeast(1e-4f).pow(p)

  /** The presets. */
  public companion object {
    /** The unit most of [Clear] was measured in, in dp: px of a picture 811 px wide of a screen taken to be 544 dp wide. */
    public const val CLEAR_UNIT: Float = 544f / 811f

    /**
     * Clear glass, fitted by hand to pictures of glass on a home screen: hardly blurred, a little lifted, with a strong bend
     * along the edge and a bright line above and below. Colours part at the edge just enough to give it depth. No shadow.
     */
    public val Clear: GlassParameters =
        GlassParameters(
                aberration = 0.06f,
                frosting = 7f,
                saturation = 1.25f,
                shadow = 0f,
                faceWhite = 1.048f,
                faceBlack = 0.078f,
                glowTop = 0.155f,
                glowBottom = 0.148f,
                glowSide = 0.036f,
                glowWidth = 20f,
                glowPower = 3.12f,
                rimTop = 0.356f,
                rimBottom = 0.409f,
                rimSide = 0.045f,
                rimDepth = 2.12f,
                rimWidth = 1.46f,
                rimPower = 2.42f,
                rimAberration = 3.33f,
                hairline = 0.49f,
                hairlineDepth = 0.10f,
                hairlineWidth = 1.075f)
            .scaled(CLEAR_UNIT)
            // Not measured there: how much less a small pane bends, as [FrostedClear], and the shadow it has if one is wanted.
            // The bend in that picture, on the curve of the glass that could be measured.
            .copy(
                refractionAmount = 35f, depth = 20f,
                smallSize = 60f, fullSize = 150f, smallRefraction = 0.65f, smallBlur = 0.583f,
                shadowOpacity = 0.12f, shadowRadius = 14f, shadowOffset = 5f)

    /**
     * The regular glass: milky enough to read on anything. Bend, blur, face, bleed and the ring of the shadow follow the
     * values measured on a running system; how they are put together, and the strength of the shadows, is this library's.
     */
    public val Regular: GlassParameters =
        GlassParameters(
            depth = 20f,
            aberration = 0.06f,
            frosting = 5f,
            saturation = 1.2f,
            refractionAmount = 60f,
            faceWhite = 0.96f,
            faceBlack = 0.4f,
            rimTop = 0.5f,
            rimBottom = 0.4f,
            rimSide = 0.1f,
            rimDepth = 0.6f,
            rimWidth = 0.8f,
            rimPower = 1.4f,
            rimAberration = 2f,
            bleedAmount = 52.5f,
            bleedHeight = 52.5f,
            bleedSaturation = 1.2f,
            bleedLighten = 0.867f,
            bleedNormal = 0.426f,
            shadowOpacity = 0.12f,
            shadowRadius = 14f,
            shadowOffset = 5f,
            ringShadowOpacity = 0.05f,
            ringShadowOffset = 8f,
            ringShadowStroke = 4f,
            ringShadowBlur = 5f,
            smallRefraction = 0.65f,
            smallBlur = 0.583f)

    /** Clear glass by values measured on a running system: more blur and a greyer face than [Clear]. */
    public val FrostedClear: GlassParameters =
        GlassParameters(
            depth = 20f,
            frosting = 10f,
            shadow = 0f,
            refractionAmount = 60f,
            faceWhite = 0.95f,
            faceBlack = 0.2f,
            rimTop = 0.4f,
            rimBottom = 0.4f,
            rimSide = 0.05f,
            rimDepth = 0.5f,
            rimWidth = 0.75f,
            rimPower = 2.4f,
            rimAberration = 2f,
            shadowOpacity = 0.12f,
            shadowRadius = 14f,
            shadowOffset = 5f,
            ringShadowOpacity = 0.05f,
            ringShadowOffset = 8f,
            ringShadowStroke = 4f,
            ringShadowBlur = 5f,
            smallRefraction = 0.65f,
            smallBlur = 0.583f)

    /**
     * The glass of a control panel, by numbers measured px by px on a running system: 60 dp of bend over 20 dp whatever the
     * size, no parting of colours, a rim in the glass's own colour with a nearly black line beside it at the sides. It is made for
     * a darkened screen: darken what is around it, not what is seen through it.
     */
    public val Control: GlassParameters =
        GlassParameters(
            depth = 20f,
            frosting = 6.1f,
            // On top of the face, which keeps a third of the contrast: 0.64 of the colour.
            saturation = 1.973f,
            refractionAmount = 60f,
            outsideAmount = 29f,
            outsideShare = 0.225f,
            outsideFade = 0.476f,
            faceWhite = 0.56f,
            faceBlack = 0.236f,
            rimTop = 0.385f,
            rimBottom = 0.385f,
            rimDepth = 0.188f,
            rimWidth = 0.87f,
            rimPower = 0.562f,
            rimSpread = 0.856f,
            rimTint = 1.306f,
            sheen = 0.0796f,
            sheenWidth = 7.75f,
            hairline = 1.144f,
            hairlineDepth = -0.25f,
            hairlineWidth = 0.25f,
            hairlineFacing = 1f,
            shadow = 0f,
            shadowOpacity = 0.12f,
            shadowRadius = 14f,
            shadowOffset = 5f)

    /** Like a pane of etched glass: only colours and light come through, hardly bent. */
    public val Frosted: GlassParameters =
        Regular.copy(lensing = 0.35f, depth = 14f, aberration = 0f, frosting = 18f, highlight = 0.7f, faceBlack = 0.25f, faceWhite = 0.94f, bleedAmount = 0f)

    /** Like a thick block of polished glass: nothing is blurred, much is bent, and the edge shines. */
    public val Crystal: GlassParameters = Clear.copy(lensing = 1.5f, depth = 26f, aberration = 0.08f, frosting = 0.8f, highlight = 1.5f, shadow = 1f)

    /** Like a prism: a wide edge that takes light apart into its colours. */
    public val Prism: GlassParameters = Clear.copy(lensing = 1.4f, depth = 30f, aberration = 0.25f, frosting = 1.5f, highlight = 1.2f, shadow = 1f)

    private fun of(v: FloatArray) =
        GlassParameters(
            v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14], v[15], v[16],
            v[17], v[18], v[19], v[20], v[21], v[22], v[23], v[24], v[25], v[26], v[27], v[28], v[29], v[30], v[31],
            v[32], v[33], v[34], v[35], v[36], v[37], v[38], v[39], v[40], v[41], v[42], v[43], v[44], v[45], v[46],
            v[47], v[48], v[49], v[50], v[51])

    /** 0 up to [a], 1 from [b] on, and a smooth way between them. */
    internal fun smooth(a: Float, b: Float, x: Float): Float {
      if (b <= a) return if (x < a) 0f else 1f
      val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
      return t * t * (3f - 2f * t)
    }
  }
}
