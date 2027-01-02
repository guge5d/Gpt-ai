/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Path
import android.graphics.RuntimeShader
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.GlassRect
import io.github.mrfruitdude.liquidglass.GlassShaders
import io.github.mrfruitdude.liquidglass.GlassUniforms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class EngineTest {
  @Test
  @Config(sdk = [35])
  fun androidTakesTheShadersAndTheirValues() {
    for (n in listOf(1, 2, 4, 8, 16)) {
      val s = RuntimeShader(GlassShaders.agsl(n))
      val values = GlassUniforms.material(GlassParameters.Regular, 2f) + GlassUniforms.shapes(listOf(GlassRect(0f, 0f, 90f, 40f, 20f)), 10f, n, tints = listOf(0x802B6CF6.toInt()))
      for ((name, v) in values) s.setFloatUniform(name, v)
    }
    RuntimeShader(GlassShaders.agslPath()).setFloatUniform("uThere", 1f)
  }

  /** Robolectric's Android 13 and 14 do not know `eval` of any shader, which real ones do: all but that is checked. */
  @Test
  @Config(sdk = [33, 34])
  fun olderAndroidTakesTheRestOfTheShaders() {
    for (s in listOf(GlassShaders.agsl(1), GlassShaders.agsl(16), GlassShaders.agslPath())) {
      RuntimeShader(s.replace("content.eval(w)", "vec4(w, 0.0, 1.0)").replace("uField.eval(w).r", "w.x"))
    }
  }

  @Test
  @Config(sdk = [28, 33])
  fun anOutlineIsAsDeepAsItsPath() {
    val o = GlassOutline(Path().apply { addCircle(100f, 80f, 30f, Path.Direction.CW) })
    // The tip of a cone loses a little as its field is smoothed.
    assertEquals(60f, o.side, 4f)
    assertEquals(30f, o.field.depth(100f - o.left, 80f - o.top), 2f)
    val m = o.movedBy(7f, -3f)
    assertEquals(o.left + 7, m.left)
    assertEquals(o.top - 3, m.top)
    assertTrue(m.field === o.field)
  }

  @Test
  fun eachAndroidHasItsWay() {
    assertEquals(
        listOf(GlassTechnique.Plain, GlassTechnique.Plain, GlassTechnique.Mesh, GlassTechnique.Mesh, GlassTechnique.Shader, GlassTechnique.Shader),
        listOf(24, 28, 29, 32, 33, 36).map(GlassTechnique::of))
  }

  @Test
  fun aBlurredPictureKeepsItsMeanAndIsSmall() {
    val b = android.graphics.Bitmap.createBitmap(IntArray(400 * 200) { if (it % 400 < 200) 0xFF000000.toInt() else -1 }, 400, 200, android.graphics.Bitmap.Config.ARGB_8888)
    val s = SoftPictures.of(b, 400f, 200f, 10f)
    assertTrue(s.width in 80..120)
    assertEquals(127f, (s.getPixel(s.width / 2, s.height / 2) and 255).toFloat(), 40f)
    assertEquals(0, s.getPixel(2, 5) and 255)
    assertTrue(SoftPictures.of(b, 400f, 200f, 10f) === s)
  }
}
