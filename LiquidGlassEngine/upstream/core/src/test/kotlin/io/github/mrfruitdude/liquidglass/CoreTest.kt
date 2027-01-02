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
import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassParametersTest {
  /** In px of 0.5 dp: depth, and how much further in lies what was seen there. */
  @Test
  fun theLensIsTheOneThatWasMeasured() {
    val p = GlassParameters.Control
    for ((d, s) in listOf(0.5f to 101f, 1.5f to 87.5f, 3.5f to 71.1f, 6.5f to 54.7f, 10.5f to 38.8f, 16.5f to 22.9f, 24.5f to 9.4f, 32.5f to 2.2f, 40.5f to 0f)) {
      assertEquals(s, 2f * (p.source(d / 2f) - d / 2f), 0.5f)
    }
    // It turns where it looks least deep.
    assertEquals(33.5f, (0..40).minOf { 2f * p.source(it / 2f) }, 0.5f)
  }

  /** Light added over black, of 255, by the way the edge faces. */
  @Test
  fun theRimIsTheOneThatWasMeasured() {
    val p = GlassParameters.Control
    fun added(d: Float, degrees: Float) = kotlin.math.sin(degrees * PI.toFloat() / 180f).let { up -> 255f * (p.rim(d / 2f, up) + p.sheen(d / 2f, up)) }
    // Without the colour of the glass, 60 of 255 there, which adds 1.3 times that share.
    for ((d, light) in listOf(1.5f to 58f, 3.5f to 14f, 5.5f to 9f, 8.5f to 4f, 12.5f to 2f)) assertEquals(light / 1.31f, added(d, 90f), 4f)
    assertEquals(24f / 70f, added(1.5f, 45f) / added(1.5f, 90f), 0.05f)
    assertEquals(0f, added(1.5f, 0f), 0.1f)
    assertTrue(p.hair(p.hairlineDepth, 0f) > 0.8f && p.hair(p.hairlineDepth, 1f) < 0.01f)
  }

  @Test
  fun scalingKeepsTheLook() {
    val p = GlassParameters.Regular
    val q = p.scaled(2f)
    assertEquals(2f * p.source(7f), q.source(14f), 1e-3f)
    assertEquals(p.rim(0.7f, -1f), q.rim(1.4f, -1f), 1e-4f)
    assertEquals(p.saturation, q.saturation, 0f)
  }

  @Test
  fun aSmallPaneBendsAndBlursLess() {
    val p = GlassParameters.FrostedClear
    assertEquals(39f, p.forSize(60f).refractionAmount, 0.1f)
    assertEquals(5.83f, p.forSize(60f).frosting, 0.01f)
    assertEquals(60f, p.forSize(150f).refractionAmount, 0f)
    assertEquals(60f, GlassParameters.Control.forSize(20f).refractionAmount, 0f)
  }

  @Test
  fun zeroIsOff() {
    val p = GlassParameters.Regular.copy(lensing = 0f, highlight = 0f)
    assertEquals(3f, p.source(3f), 0f)
    assertEquals(0f, p.rim(p.rimDepth, -1f), 0f)
    assertEquals(0f, GlassParameters.Clear.copy(highlight = 0f).hair(0f), 0f)
    assertEquals(7f, GlassParameters.Regular.copy(depth = 0f).source(7f), 0f)
    // Without aberration the three lines of the rim lie on each other.
    val q = GlassParameters.Clear.copy(aberration = 0f)
    assertEquals(q.rim(1f, -1f, -1), q.rim(1f, -1f, 1), 0f)
  }

  @Test
  fun aLookCanChangeLittleByLittle() {
    val a = GlassParameters.Clear
    val b = GlassParameters.Prism
    assertEquals(a, a.lerp(b, 0f))
    val m = a.lerp(b, 0.5f)
    assertEquals((a.aberration + b.aberration) / 2f, m.aberration, 1e-5f)
    assertEquals((a.depth + b.depth) / 2f, m.depth, 1e-4f)
    assertEquals(a.smallBlur, m.smallBlur, 1e-6f)
    assertEquals((a.shadow + b.shadow) / 2f, m.shadow, 1e-6f)
  }

  @Test
  fun lightLiesAboveAndBelow() {
    val p = GlassParameters.Clear
    assertTrue(p.rim(p.rimDepth, p.facing(0f, -1f)) > 0.3f)
    assertTrue(p.rim(p.rimDepth, p.facing(1f, 0f)) < 0.06f)
    assertEquals(0f, p.rim(20f, -1f), 0f)
    // Light from the left lies on the left.
    val q = p.copy(lightAngle = 0f)
    assertTrue(q.rim(q.rimDepth, q.facing(-1f, 0f)) > 0.3f)
  }
}

class GlassRectTest {
  private val tile = GlassRect(10f, 20f, 400f, 300f, 38f)

  @Test
  fun theOutlineFacesOutwards() {
    val n = FloatArray(2)
    assertEquals(3f, tile.outline(110f, 23f, n), 1e-3f)
    assertArrayEquals(floatArrayOf(0f, -1f), n, 0f)
    assertEquals(1f, tile.outline(409f, 170f, n), 1e-3f)
    assertArrayEquals(floatArrayOf(1f, 0f), n, 0f)
    assertTrue(tile.depth(12f, 22f) < 0f)
  }

  @Test
  fun aCapsuleEndsInCircles() {
    val c = GlassRect(0f, 0f, 210f, 68f, 34f)
    assertEquals(34f - hypot(20f, 20f), c.depth(14f, 14f), 0.02f)
  }

  @Test
  fun everyCornerHasItsOwnRadius() {
    val r = GlassRect(0f, 0f, 200f, 200f, 0f, 20f, 60f, 100f)
    assertTrue(r.depth(1f, 1f) > 0f)
    assertTrue(r.depth(199f, 1f) < 0f)
    assertTrue(r.depth(8f, 192f) < r.depth(192f, 192f))
  }

  @Test
  fun shapesMeltOnlyWhereTheyAreClose() {
    fun between(gap: Float, spacing: Float): Float {
      val f = GlassField(listOf(GlassRect(0f, 0f, 80f, 80f, 40f), GlassRect(80f + gap, 0f, 80f, 80f, 40f)), spacing)
      return f.depth(80f + gap / 2f, 40f)
    }
    assertTrue(between(40f, 40f) < 0f)
    assertTrue(between(15f, 40f) > 0f)
    assertTrue(between(25f, 40f) < 0f)
    // Far from the other nothing changes.
    val one = GlassRect(0f, 0f, 80f, 80f, 40f)
    assertEquals(one.depth(5f, 40f), GlassField(listOf(one, one.copy(left = 200f)), 60f).depth(5f, 40f), 1e-4f)
  }

  /** Two circles of 60: spacing, gap, and the depth in the middle between them as it was measured on a current system. */
  @Test
  fun circlesMeltAsMeasured() {
    val measured =
        listOf(
            Triple(8f, -10f, 7.03f), Triple(8f, 4f, 0.02f), Triple(8f, 10f, -2.98f), Triple(20f, 0f, 5.00f), Triple(20f, 10f, 0f),
            Triple(40f, -30f, 24.98f), Triple(40f, 0f, 10.01f), Triple(40f, 20f, 0f), Triple(40f, 30f, -4.98f), Triple(60f, -30f, 29.97f), Triple(60f, 30f, 0f))
    for ((spacing, gap, depth) in measured) {
      val f = GlassField(listOf(GlassRect(0f, 0f, 60f, 60f, 30f), GlassRect(60f + gap, 0f, 60f, 60f, 30f)), spacing)
      assertEquals("$spacing $gap", depth, f.depth(60f + gap / 2f, 30f), 0.06f)
    }
  }

  @Test
  fun shapesOverEachOtherDoNotSwell() {
    val one = GlassRect(0f, 0f, 120f, 80f, 40f)
    val f = GlassField(listOf(one, one, GlassRect(30f, 15f, 50f, 50f, 25f)), 40f)
    for (i in 0..11) assertEquals(one.depth(10f * i, 4f), f.depth(10f * i, 4f), 0.02f)
  }

  @Test
  fun aShapeOnItsWayLiesBetween() {
    val a = GlassRect(0f, 0f, 80f, 80f, 40f, presence = 0f)
    val b = GlassRect(100f, 0f, 160f, 80f, 10f)
    val m = a.lerp(b, 0.5f)
    assertEquals(50f, m.left, 0f)
    assertEquals(120f, m.width, 0f)
    assertEquals(25f, m.topLeft, 0f)
    assertEquals(0.5f, m.presence, 0f)
    assertEquals(20f, a.gap(b), 0f)
  }
}

class GlassMeshTest {
  private val shapes =
      listOf(GlassRect(0f, 0f, 384f, 248f, 45.6f), GlassRect(0f, 0f, 111f, 111f, 55.5f), GlassRect(0f, 0f, 111f, 248f, 55.5f), GlassRect(0f, 0f, 200f, 100f, 8f, smoothing = 0f))

  /** Twice the area, positive if clockwise with y down. */
  private fun area(p: FloatArray): Float {
    val n = p.size / 2
    return (0 until n).sumOf { i -> val j = (i + 1) % n; (p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1]).toDouble() }.toFloat() / 2f
  }

  @Test
  fun theContourLiesOnTheOutline() {
    val n = FloatArray(2)
    for (r in shapes) {
      val c = Contour.of(r)
      for (i in 0 until c.size) {
        assertEquals(0f, r.outline(c.points[2 * i], c.points[2 * i + 1], n), 0.05f)
        assertEquals(1f, hypot(c.normals[2 * i], c.normals[2 * i + 1]), 1e-3f)
      }
      assertTrue(area(c.points) > 0f)
    }
    assertEquals(PI.toFloat() * 55.5f * 55.5f, area(Contour.of(shapes[1]).points), 60f)
  }

  @Test
  fun insetPointsLieAtTheirDepth() {
    for (r in shapes) {
      val c = Contour.of(r)
      val at = c.inset(floatArrayOf(0f, 10f, 30f))
      for (i in 0 until c.size) {
        val o = 2 * (2 * c.size + i)
        assertEquals("$r $i", 30f, r.depth(at[o], at[o + 1]), 0.1f)
      }
    }
  }

  @Test
  fun aTracedContourIsTheSame() {
    val r = shapes[0]
    val c = Contour.trace(r, 0f, 0f, 384f, 248f, 6f).single()
    assertEquals(area(Contour.of(r, 40).points), area(c.points), 150f)
    for (i in 0 until c.size) assertEquals(0f, r.depth(c.points[2 * i], c.points[2 * i + 1]), 0.3f)
    // It runs the same way round, and its normals face outwards.
    assertTrue(area(c.points) > 0f)
    assertTrue((0 until c.size).all { r.depth(c.points[2 * it] - 5f * c.normals[2 * it], c.points[2 * it + 1] - 5f * c.normals[2 * it + 1]) > 3f })
  }

  @Test
  fun twoShapesHaveOneOutlineOnceTheyMelt() {
    fun outlines(gap: Float): Int {
      val f = GlassField(listOf(GlassRect(0f, 0f, 80f, 80f, 40f), GlassRect(80f + gap, 0f, 80f, 80f, 40f)), 40f)
      return Contour.trace(f, -20f, -20f, 180f + gap, 100f, 4f).size
    }
    assertEquals(2, outlines(42f))
    assertEquals(1, outlines(15f))
  }

  @Test
  fun aHoleIsAnOutlineOfItsOwn() {
    val ring = DepthField { x, y -> val d = hypot(x - 50f, y - 50f); minOf(40f - d, d - 20f) }
    val all = Contour.trace(ring, 0f, 0f, 100f, 100f, 3f)
    assertEquals(2, all.size)
    assertEquals(PI.toFloat() * (1600f - 400f), all.sumOf { area(it.points).toDouble() }.toFloat(), 60f)
  }

  @Test
  fun theEdgeIsSeenFromFurtherIn() {
    val p = GlassParameters.Clear
    val r = shapes[0]
    val c = Contour.of(r)
    val m = GlassMeshes.lens(c, p, 2f, r.side / 2f)
    for (i in 0 until c.size) {
      val seen = hypot(m.at[2 * i] - m.from[2 * i], m.at[2 * i + 1] - m.from[2 * i + 1])
      assertEquals(p.refractionAmount * 2f, seen, 0.1f)
      // The innermost row meets what is not bent.
      val o = 2 * (m.at.size / 2 - c.size + i)
      assertEquals(m.at[o], m.from[o], 0.01f)
    }
    assertTrue(m.index.all { it >= 0 && it < m.at.size / 2 })
  }

  @Test
  fun thePiecesFollowTheLens() {
    val p = GlassParameters.Clear
    val r = shapes[0]
    val pieces = GlassMeshes.pieces(Contour.of(r, 4), p, 2f, r.side / 2f)
    assertTrue("${pieces.size}", pieces.size in 100..144)
    // Along the straight upper side, where a piece is exact at its cuts.
    for (q in pieces.filter { q -> q.clip.size == 8 && (0..3).all { q.clip[2 * it] in 60f..324f || q.clip[2 * it] < 330f } && q.clip[1] < 24f && q.clip[5] < 26f && q.clip[2] - q.clip[0] > 200f }) {
      val y = (q.clip[1] + q.clip[5]) / 2f
      val seen = (y - q.map[5]) / q.map[3]
      assertEquals(p.source(y / 2f) * 2f, seen, 5f)
    }
  }

  @Test
  fun theLightIsBrightAboveAndTheLineDark() {
    val r = shapes[0]
    val c = Contour.of(r)
    val m = GlassMeshes.light(c, GlassParameters.Clear, 2f, r.side / 2f)
    fun most(up: Boolean) = (0 until m.colors.size).filter { abs(c.normals[2 * (it % c.size) + 1]) > 0.99f == up }.maxOf { m.colors[it] ushr 24 }
    assertTrue(most(true) > 90)
    val side = m.colors.indices.filter { abs(c.normals[2 * (it % c.size)]) > 0.999f }.maxOf { m.colors[it] ushr 24 }
    assertTrue("$side", side < 30)
    val hair = GlassMeshes.hairline(c, GlassParameters.Clear, 2f)
    assertTrue(hair.colors.all { it and 0xFFFFFF == 0 } && hair.colors.any { it ushr 24 > 60 })
    val shadow = GlassMeshes.shadow(c, GlassParameters.Regular, 2f)
    assertEquals(0, shadow.colors.first() ushr 24)
    assertEquals(0.12f * 255f, (shadow.colors.last() ushr 24).toFloat(), 1f)
  }
}

class GlassMotionTest {
  @Test
  fun everythingBeginsAndEndsAtRest() {
    for (f in listOf(GlassMotion::grow, GlassMotion::settle, GlassMotion::makeRoom, GlassMotion::part)) {
      assertEquals(0f, f(0f), 0f)
      assertEquals(1f, f(GlassMotion.LENGTH), 0.01f)
    }
    for (t in listOf(0f, GlassMotion.LENGTH)) {
      assertEquals(0f, GlassMotion.swell(t, 60f, true), 1e-3f)
      assertEquals(0f, GlassMotion.lean(t, 80f), 1e-3f)
    }
  }

  /** Seconds, and what was measured then: a new circle's share of its size, and the height and place of the old one, 60 dp. */
  @Test
  fun itMovesAsMeasured() {
    for ((t, size) in listOf(0.054f to 0.327f, 0.105f to 0.551f, 0.155f to 0.758f, 0.255f to 0.988f, 0.355f to 1.032f, 0.505f to 1.008f)) {
      assertEquals(size, GlassMotion.SEED + (1f - GlassMotion.SEED) * GlassMotion.grow(t), 0.02f)
    }
    for ((t, h) in listOf(0.059f to 63.9f, 0.109f to 70.2f, 0.159f to 74f, 0.258f to 66.5f, 0.407f to 57.6f)) assertEquals(h, 60f + GlassMotion.swell(t, 60f, false), 0.5f)
    for ((t, x) in listOf(0.109f to 38.1f, 0.208f to 47.5f, 0.308f to 39.4f, 0.457f to 30.5f)) assertEquals(x, 30f + GlassMotion.lean(t, 80f), 0.5f)
  }
}

class DistanceFieldTest {
  @Test
  fun aDiscIsAsDeepAsItsRadius() {
    val n = 81
    val cover = FloatArray(n * n) { (30.5f - hypot(it % n - 40f, it / n - 40f)).coerceIn(0f, 1f) }
    val f = DistanceField.of(cover, n, n)
    assertEquals(20f, f.depth(50.5f, 40.5f), 0.7f)
    assertEquals(0f, f.depth(70.5f, 40.5f), 0.7f)
    assertEquals(-8f, f.depth(78.5f, 40.5f), 0.7f)
  }

  @Test
  fun roundingTakesOnlyTheCorners() {
    val n = 60
    val cover = FloatArray(n * n) { if (it % n in 10..49 && it / n in 10..49) 1f else 0f }
    val sharp = DistanceField.of(cover, n, n)
    val round = DistanceField.of(cover, n, n, 8f)
    assertEquals(sharp.depth(30f, 12f), round.depth(30f, 12f), 0.6f)
    assertTrue(sharp.depth(11.5f, 11.5f) > 0f)
    assertTrue(round.depth(11.5f, 11.5f) < 0f)
  }
}

class GlassShadersTest {
  @Test
  fun everyUniformHasAValueAndOnlyThose() {
    val declared = Regex("""uniform (?:highp )?(\w+) (\w+)(?:\[(\d+)])?;""")
    val size = mapOf("float" to 1, "vec2" to 2, "vec3" to 3, "vec4" to 4)
    val given = GlassUniforms.material(GlassParameters.Regular, 2f) + GlassUniforms.shapes(listOf(GlassRect(0f, 0f, 9f, 9f, 2f)), 3f, 4, tints = listOf(-1))
    val found =
        declared.findAll(GlassShaders.agsl(4)).filter { it.groupValues[1] != "shader" }.associate {
          it.groupValues[2] to size.getValue(it.groupValues[1]) * (it.groupValues[3].toIntOrNull() ?: 1)
        }
    assertEquals(found, given.mapValues { it.value.size })
  }

  @Test
  fun aglslHasNothingThatOnlyGlslKnows() {
    for (s in listOf(GlassShaders.agsl(1), GlassShaders.agslPath())) {
      for (word in listOf("texture(", "sampler", "precision", "#", "gl_", "SHAPES")) assertFalse(word, word in s)
    }
    assertTrue(GlassShaders.glsl(2).startsWith("#version 300 es"))
    assertFalse("SHAPES" in GlassShaders.glsl(2))
  }

  @Test
  fun fewKindsOfShadersAreMade() {
    assertEquals(listOf(1, 1, 2, 4, 4, 8, 16), listOf(0, 1, 2, 3, 4, 5, 16).map(GlassShaders::roomFor))
  }

  @Test
  fun cornersStartAndEndOnTheSides() {
    val x = ArrayList<Float>()
    val y = ArrayList<Float>()
    ContinuousCorners.trace(300f, 200f, 40f, object : ContinuousCorners.Sink {
      override fun moveTo(x1: Float, y1: Float) { x += x1; y += y1 }
      override fun lineTo(x1: Float, y1: Float) = moveTo(x1, y1)
      override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = moveTo(x3, y3)
      override fun close() = Unit
    })
    assertEquals(0f, x.min(), 0f)
    assertEquals(300f, x.max(), 0f)
    assertEquals(0f, y.min(), 0f)
    assertEquals(200f, y.max(), 0f)
  }
}
