/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass.sample

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.compose.Glass
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs

/** The looks to start from, by the names they have in code. */
enum class Preset(val glass: Glass) {
  regular(Glass.regular),
  clear(Glass.clear),
  control(Glass.control),
  frosted(Glass.frosted),
  crystal(Glass.crystal),
  prism(Glass.prism),
}

/** Everything that one can turn: its name, its range, and how to read, set and write it. */
enum class Setting(
    val range: ClosedFloatingPointRange<Float>,
    val unit: String,
    val read: (GlassParameters) -> Float,
    val set: Glass.(Float) -> Glass,
) {
  aberration(0f..0.5f, "", { it.aberration }, { aberration(it) }),
  lensing(0f..2f, "", { it.lensing }, { lensing(it) }),
  depth(0f..40f, ".dp", { it.depth }, { depth(it.dp) }),
  frosting(0f..30f, ".dp", { it.frosting }, { frosting(it.dp) }),
  highlight(0f..2f, "", { it.highlight }, { highlight(it) }),
  angle(0f..180f, "", { it.lightAngle * (180 / PI).toFloat() }, { highlight(parameters.highlight, it) }),
  brightness(-0.5f..0.5f, "", { it.brightness }, { brightness(it) }),
  saturation(0f..2f, "", { it.saturation }, { saturation(it) }),
  shadow(0f..2f, "", { it.shadow }, { shadow(it) }),
  pressGrowth(0f..2f, "", { it.pressGrowth }, { pressGrowth(it) });

  fun shown(v: Float): String = if (range.endInclusive >= 30f) "%.0f".format(Locale.ROOT, v) else "%.2f".format(Locale.ROOT, v)
}

/** The Kotlin code that makes [glass] out of [preset], with only what differs from it. */
fun codeOf(preset: Preset, glass: Glass): String {
  val from = preset.glass.parameters
  val to = glass.parameters
  val code = StringBuilder("Glass.${preset.name}")
  fun number(v: Float): String {
    val s = "%.2f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.')
    return if (s == "-0") "0" else s
  }
  fun differs(s: Setting) = abs(s.read(from) - s.read(to)) > 0.004f
  for (s in Setting.entries) {
    if (s == Setting.angle || (s != Setting.highlight && !differs(s))) continue
    val v = number(s.read(to))
    when {
      s != Setting.highlight -> code.append(".${s.name}($v${s.unit.ifEmpty { "f" }})")
      differs(Setting.angle) -> code.append(".highlight(${v}f, angle = ${number(Setting.angle.read(to))}f)")
      differs(s) -> code.append(".highlight(${v}f)")
    }
  }
  if (glass.tint.isSpecified) code.append(".tint(Color(0x%08X))".format(Locale.ROOT, glass.tint.toArgb()))
  if (glass.isInteractive) code.append(".interactive()")
  return code.toString()
}

/** Tints to try. */
val TINTS: List<Color?> = listOf(null, Color(0xB32B6CF6), Color(0xB3E5484D), Color(0xB330A46C), Color(0xB3F5A524))
