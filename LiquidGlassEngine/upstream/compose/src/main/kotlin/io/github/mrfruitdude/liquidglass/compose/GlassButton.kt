/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * How a [GlassButton] looks: [Glass], [Prominent], or one with glass of one's own. In SwiftUI they are `.glass`,
 * `.glassProminent` and `.glass(_:)`.
 */
@Immutable
public class GlassButtonStyle private constructor(internal val glass: io.github.mrfruitdude.liquidglass.compose.Glass?, internal val isProminent: Boolean) {
  /** A button of this [glass]. */
  public constructor(glass: io.github.mrfruitdude.liquidglass.compose.Glass) : this(glass, false)

  override fun equals(other: Any?): Boolean = other is GlassButtonStyle && glass == other.glass && isProminent == other.isProminent

  override fun hashCode(): Int = 31 * glass.hashCode() + isProminent.hashCode()

  /** The two that are there. */
  public companion object {
    /** The default glass, see [ProvideGlassStyle], for most buttons. */
    public val Glass: GlassButtonStyle = GlassButtonStyle(null, false)

    /** Glass filled with [LocalGlassTint], for the one button that matters most. */
    public val Prominent: GlassButtonStyle = GlassButtonStyle(null, true)
  }
}

/** The colour of [GlassButtonStyle.Prominent]. */
public val LocalGlassTint: ProvidableCompositionLocal<Color> = compositionLocalOf { Color(0xFF2B6CF6) }

/** The colour for words and signs on the glass around them, as a [GlassButton] sets it. Nothing takes it by itself. */
public val LocalGlassContentColor: ProvidableCompositionLocal<Color> = compositionLocalOf { Color.Black }

/** What [GlassButton] does unless it is told otherwise. */
public object GlassButtonDefaults {
  /** Around the content. */
  public val contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp)

  /** White on a prominent button and on clear glass, black on milky glass. */
  @Composable
  public fun contentColor(style: GlassButtonStyle): Color =
      if (style.isProminent || (style.glass ?: LocalGlassStyle.current).parameters.faceBlack < 0.3f) Color.White else Color.Black
}

/**
 * A button of glass that answers the finger. Its [content] should take [LocalGlassContentColor] for its colour.
 *
 *     GlassButton(onClick = ::play, style = GlassButtonStyle.Prominent) { Text("Play") }
 */
@Composable
public fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: GlassButtonStyle = GlassButtonStyle.Glass,
    enabled: Boolean = true,
    shape: Shape = Capsule,
    contentPadding: PaddingValues = GlassButtonDefaults.contentPadding,
    contentColor: Color = GlassButtonDefaults.contentColor(style),
    content: @Composable RowScope.() -> Unit,
) {
  val tint = LocalGlassTint.current
  val glass = (style.glass ?: LocalGlassStyle.current).let { if (style.isProminent) it.tint(tint.copy(alpha = 0.88f * tint.alpha)) else it }.interactive(enabled)
  CompositionLocalProvider(LocalGlassContentColor provides contentColor) {
    Row(
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .glassEffect(glass, shape)
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content)
  }
}
