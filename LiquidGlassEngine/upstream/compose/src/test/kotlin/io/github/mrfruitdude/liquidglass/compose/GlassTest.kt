/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mrfruitdude.liquidglass.GlassParameters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTest {
  @Test
  fun settingsFollowEachOtherInAnyOrder() {
    val a = Glass.regular.tint(Color.Blue).interactive().aberration(0.14f).lensing(1f).frosting(7.dp).depth(18.dp).highlight(1f).saturation(1.25f)
    val b = Glass.regular.saturation(1.25f).depth(18.dp).frosting(7.dp).aberration(0.14f).interactive().tint(Color.Blue)
    assertEquals(a, b)
    assertTrue(a.isInteractive)
    assertFalse(a.interactive(false).isInteractive)
    assertEquals(0.14f, a.parameters.aberration, 0f)
    assertEquals(18f, a.parameters.depth, 0f)
    assertNotEquals(a, a.tint(null))
  }

  @Test
  fun presetsAreWhatTheySayAndNeverChange() {
    Glass.regular.frosting(20.dp)
    assertEquals(GlassParameters.Regular, Glass.regular.parameters)
    assertEquals(GlassParameters.Clear, Glass.clear.parameters)
    assertEquals(0.06f, Glass.regular.parameters.aberration, 0f)
  }

  @Test
  fun halfWayFromOneLookToAnother() {
    val m = lerp(Glass.clear, Glass.prism.tint(Color.Red), 0.5f)
    assertEquals((0.06f + 0.25f) / 2f, m.parameters.aberration, 1e-4f)
    assertEquals(0.5f, m.tint.alpha, 0.02f)
    assertEquals(Glass.clear, lerp(Glass.clear, Glass.prism, 0f))
  }
}
