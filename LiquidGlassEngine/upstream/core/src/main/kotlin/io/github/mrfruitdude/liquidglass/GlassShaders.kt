/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass

/**
 * The shaders, put together from the plain files in `resources/io/github/mrfruitdude/liquidglass/shaders`. Those say what
 * every uniform means; [GlassUniforms] has their values. Nothing in them is tied to Android: `shapes.glsl` or `path.glsl`
 * and `glass.glsl` run on anything that reads GLSL, once a few lines before them say how to look at what lies behind.
 */
public object GlassShaders {
  /** The most shapes that one drawing can melt together. */
  public const val MOST_SHAPES: Int = 16

  /** Android 13 and later: [shapes] rectangles, 1 to [MOST_SHAPES]. */
  public fun agsl(shapes: Int): String = (file("head.agsl") + shapesOf(shapes) + file("glass.glsl") + file("main.agsl"))

  /** Android 13 and later: any outline, from a picture of its depth. */
  public fun agslPath(): String =
      file("head.agsl") + file("path_head.agsl") + file("path.glsl") + file("glass.glsl") + file("main.agsl")

  /** Fragment shader for OpenGL ES 3 and WebGL 2: [shapes] rectangles, 1 to [MOST_SHAPES]. */
  public fun glsl(shapes: Int): String = file("head.glsl") + shapesOf(shapes) + file("glass.glsl") + file("main.glsl")

  /** Fragment shader for OpenGL ES 3 and WebGL 2: any outline, from a picture of its depth. */
  public fun glslPath(): String =
      file("head.glsl") + file("path_head.glsl") + file("path.glsl") + file("glass.glsl") + file("main.glsl")

  /** Vertex shader of a rectangle. */
  public fun quad(): String = file("quad.vert")

  /** Fragment shader of a Gaussian blur, one way. */
  public fun blur(): String = file("blur.frag")

  /** Fragment shader that draws a picture as it is. */
  public fun copy(): String = file("copy.frag")

  /** For how many shapes a shader is made when [n] are to be drawn: there are only five kinds, so few are compiled. */
  public fun roomFor(n: Int): Int {
    var room = 1
    while (room < n) room *= 2
    require(room <= MOST_SHAPES) { "$n shapes in one drawing, $MOST_SHAPES are the most" }
    return room
  }

  private fun shapesOf(n: Int): String {
    require(n in 1..MOST_SHAPES) { "$n shapes" }
    return file("shapes.glsl").replace("SHAPES", "$n")
  }

  private fun file(name: String): String =
      checkNotNull(GlassShaders::class.java.getResourceAsStream("/io/github/mrfruitdude/liquidglass/shaders/$name")) { "no $name" }
          .use { it.readBytes().decodeToString() }
}

/** A finger on the glass: where it is and how far its light reaches, in px; how strong that is and how far it is pressed, 0 to 1. */
public data class GlassFinger(val x: Float, val y: Float, val reach: Float, val strength: Float, val press: Float) {
  /** Nobody touches it. */
  public companion object {
    /** Nobody touches it. */
    public val None: GlassFinger = GlassFinger(0f, 0f, 1f, 0f, 0f)
  }
}

/** The values of the uniforms, by name. The same for AGSL and GLSL. */
public object GlassUniforms {
  /**
   * Those of `glass.glsl`: [p] in dp, [density] px to one, and [finger] moved by [dx], [dy] px.
   */
  public fun material(
      p: GlassParameters,
      density: Float,
      finger: GlassFinger = GlassFinger.None,
      dx: Float = 0f,
      dy: Float = 0f,
  ): Map<String, FloatArray> =
      linkedMapOf(
          "uDensity" to floatArrayOf(density),
          "uLensing" to floatArrayOf(p.lensing),
          "uDepth" to floatArrayOf(p.depth),
          "uAberration" to floatArrayOf(p.aberration),
          "uHighlight" to floatArrayOf(p.highlight),
          "uBrightness" to floatArrayOf(p.brightness),
          "uSaturation" to floatArrayOf(p.saturation),
          "uShadow" to floatArrayOf(p.shadow),
          "uPress" to floatArrayOf(finger.press),
          "uBend" to floatArrayOf(p.refractionAmount, p.outsideAmount, p.outsideShare, p.outsideFade),
          "uFace" to floatArrayOf(p.faceWhite, p.faceBlack),
          "uGlow" to floatArrayOf(p.glowTop, p.glowBottom, p.glowSide, p.glowWidth),
          "uRim" to floatArrayOf(p.rimTop, p.rimBottom, p.rimSide, p.rimDepth),
          "uEdge" to floatArrayOf(p.rimWidth, p.rimPower, p.glowPower, p.rimAberration),
          "uLight" to floatArrayOf(p.lightX, p.lightY),
          "uHair" to floatArrayOf(p.hairline, p.hairlineDepth, p.hairlineWidth, p.hairlineFacing),
          "uSheen" to floatArrayOf(p.sheen, p.sheenWidth, p.rimTint, p.rimSpread),
          "uBleed" to floatArrayOf(p.bleedAmount, p.bleedHeight, p.bleedLighten, p.bleedNormal),
          "uBleedColor" to floatArrayOf(p.bleedSaturation),
          "uDrop" to floatArrayOf(p.shadowOpacity, p.shadowRadius, p.shadowOffset),
          "uRing" to floatArrayOf(p.ringShadowOpacity, p.ringShadowOffset, p.ringShadowStroke, maxOf(p.ringShadowBlur, 0.01f)),
          "uFinger" to floatArrayOf(finger.x + dx, finger.y + dy, maxOf(finger.reach, 1f), finger.strength))

  /** Those of `path.glsl` but for the picture of the depth: [presence] is how much there is of the glass, [tint] as ARGB. */
  public fun path(presence: Float, tint: Int = 0): Map<String, FloatArray> =
      linkedMapOf("uThere" to floatArrayOf(presence), "uTint" to FloatArray(4).also { color(tint, it, 0) })

  /** A tint reaches this far beyond its own shape, in dp. */
  public const val TINT_FADE: Float = 10f

  private fun color(argb: Int, to: FloatArray, at: Int) {
    for (i in 0..2) to[at + i] = (argb shr (16 - 8 * i) and 255) / 255f
    to[at + 3] = (argb ushr 24) / 255f
  }

  /**
   * Those of `shapes.glsl`: [rects] moved by [dx], [dy] px, with room for [room] of them. [melt] as in [GlassField], [tints]
   * as ARGB, one for each (missing ones are none), and [fade] is [TINT_FADE] in px.
   */
  public fun shapes(
      rects: List<GlassRect>,
      melt: Float,
      room: Int,
      dx: Float = 0f,
      dy: Float = 0f,
      tints: List<Int> = emptyList(),
      fade: Float = TINT_FADE,
  ): Map<String, FloatArray> {
    require(rects.size <= room) { "${rects.size} shapes, room for $room" }
    val shape = FloatArray(4 * room)
    val corner = FloatArray(4 * room)
    val kind = FloatArray(2 * room)
    val tint = FloatArray(4 * room)
    for (i in 0 until room) {
      val r = rects.getOrNull(i)
      if (r == null) {
        shape[4 * i + 2] = -1f
        continue
      }
      shape[4 * i] = r.left + r.width / 2f + dx
      shape[4 * i + 1] = r.top + r.height / 2f + dy
      shape[4 * i + 2] = r.width / 2f
      shape[4 * i + 3] = r.height / 2f
      corner[4 * i] = r.topLeft
      corner[4 * i + 1] = r.topRight
      corner[4 * i + 2] = r.bottomRight
      corner[4 * i + 3] = r.bottomLeft
      kind[2 * i] = r.smoothing
      kind[2 * i + 1] = r.presence
      color(tints.getOrElse(i) { 0 }, tint, 4 * i)
    }
    return linkedMapOf("uShape" to shape, "uCorner" to corner, "uKind" to kind, "uTint" to tint, "uTintFade" to floatArrayOf(fade), "uMelt" to floatArrayOf(melt))
  }
}
