/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import io.github.mrfruitdude.liquidglass.ContinuousCorners
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.engine.GlassOutline

/** A rectangle whose short sides are half circles. What glass is shaped like unless it is told otherwise. */
public val Capsule: CornerBasedShape = RoundedCornerShape(CornerSize(50))

/** The largest circle that fits, in the middle. */
public val Circle: Shape = object : Shape {
  override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
    val d = size.minDimension
    return Outline.Rounded(
        RoundRect((size.width - d) / 2, (size.height - d) / 2, (size.width + d) / 2, (size.height + d) / 2, CornerRadius(d / 2)))
  }

  override fun toString() = "Circle"
}

/** A rectangle with corners of [cornerRadius] that bend in gradually, as on current devices, and not as quarter circles. */
@Immutable
public data class RoundedRectangle(val cornerRadius: Dp) : Shape {
  override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
    val path = Path()
    val r = with(density) { cornerRadius.toPx() }
    ContinuousCorners.trace(size.width, size.height, r, object : ContinuousCorners.Sink {
      override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)
      override fun lineTo(x: Float, y: Float) = path.lineTo(x, y)
      override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = path.cubicTo(x1, y1, x2, y2, x3, y3)
      override fun close() = path.close()
    })
    return Outline.Generic(path)
  }
}

/** What a [Shape] is to the glass: a rectangle with some corners, which can melt with others, or any other outline. */
internal class ShapeOf(val rect: GlassRect?, val outline: GlassOutline?)

internal fun shapeOf(shape: Shape, size: Size, layoutDirection: LayoutDirection, density: Density): ShapeOf {
  if (shape is RoundedRectangle) {
    return ShapeOf(GlassRect(0f, 0f, size.width, size.height, with(density) { shape.cornerRadius.toPx() }, smoothing = 1f), null)
  }
  return when (val o = shape.createOutline(size, layoutDirection, density)) {
    is Outline.Rectangle -> ShapeOf(o.rect.run { GlassRect(left, top, width, height, 0f, smoothing = 0f) }, null)
    is Outline.Rounded ->
        ShapeOf(
            o.roundRect.run {
              GlassRect(left, top, width, height, topLeftCornerRadius.x, topRightCornerRadius.x, bottomRightCornerRadius.x, bottomLeftCornerRadius.x, 0f)
            },
            null)
    is Outline.Generic -> ShapeOf(null, GlassOutline(o.path.asAndroidPath()))
  }
}
