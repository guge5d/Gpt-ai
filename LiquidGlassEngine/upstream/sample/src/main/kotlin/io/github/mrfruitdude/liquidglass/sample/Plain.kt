/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass.sample

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The few plain things that the sample needs beside the glass, so that it needs no design library.

@Composable
fun Words(text: String, modifier: Modifier = Modifier, color: Color = Color.White, size: TextUnit = 15.sp, weight: FontWeight = FontWeight.Medium, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align))

/** Signs, drawn by hand in a square of 24. */
enum class Sign(val fills: Boolean, val draw: Path.() -> Unit) {
  Play(true, { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }),
  Pause(false, { moveTo(9f, 6f); lineTo(9f, 18f); moveTo(15f, 6f); lineTo(15f, 18f) }),
  Next(true, { moveTo(5f, 6f); lineTo(14f, 12f); lineTo(5f, 18f); close(); moveTo(16f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(16f, 18f); close() }),
  Back(true, { moveTo(19f, 6f); lineTo(10f, 12f); lineTo(19f, 18f); close(); moveTo(8f, 6f); lineTo(6f, 6f); lineTo(6f, 18f); lineTo(8f, 18f); close() }),
  More(false, { for (x in listOf(6f, 12f, 18f)) { moveTo(x, 12f); lineTo(x + 0.01f, 12f) } }),
  Plus(false, { moveTo(12f, 6f); lineTo(12f, 18f); moveTo(6f, 12f); lineTo(18f, 12f) }),
}

@Composable
fun SignOf(sign: Sign, modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 26.dp) =
    Canvas(modifier.size(size)) {
      val k = this.size.minDimension / 24f
      val path = Path().apply(sign.draw).also { it.transform(androidx.compose.ui.graphics.Matrix().apply { scale(k, k) }) }
      if (sign.fills) drawPath(path, color) else drawPath(path, color, style = Stroke(2.6f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

/** A slider with its name and its value. */
@Composable
fun Knob(name: String, value: Float, range: ClosedFloatingPointRange<Float>, default: Float, shown: String, onChange: (Float) -> Unit) {
  val change by rememberUpdatedState(onChange)
  Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
    Words(name, Modifier.width(96.dp), size = 14.sp)
    Canvas(
        Modifier.weight(1f).height(40.dp).pointerInput(range) {
          awaitEachGesture {
            fun at(x: Float) = change(range.start + (x / size.width).coerceIn(0f, 1f) * (range.endInclusive - range.start))
            val down = awaitFirstDown()
            down.consume()
            at(down.position.x)
            while (true) {
              val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
              if (!c.pressed) break
              c.consume()
              at(c.position.x)
            }
          }
        }) {
          fun x(v: Float) = (v - range.start) / (range.endInclusive - range.start) * size.width
          val y = center.y
          val t = 4.dp.toPx()
          drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(0f, y - t / 2), Size(size.width, t), CornerRadius(t / 2))
          val from = x(0f.coerceIn(range))
          val to = x(value.coerceIn(range))
          drawRoundRect(Color.White, Offset(minOf(from, to), y - t / 2), Size(kotlin.math.abs(to - from), t), CornerRadius(t / 2))
          drawCircle(Color.White.copy(alpha = 0.7f), 3.dp.toPx(), Offset(x(default.coerceIn(range)), y - 10.dp.toPx()))
          drawCircle(Color.White, 9.dp.toPx(), Offset(to, y))
        }
    Spacer(Modifier.width(12.dp))
    Words(shown, Modifier.width(52.dp), size = 14.sp, align = TextAlign.End)
  }
}
