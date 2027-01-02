/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.Surface
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.GlassShaders
import io.github.mrfruitdude.liquidglass.GlassUniforms
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Glass over a fixed picture with OpenGL ES 3, which every Android from 7 on has if the GPU does. It has the whole look of the
 * shader, bend, blur, split colours and melting shapes, also where Android has no shaders of its own, but it needs a thread
 * and a surface (or a bitmap) of its own.
 */
public object StillGlass {
  private val lock = Any()

  /**
   * [picture] over [width] x [height] px, cut to fill them, with the glass of [bodies] on it, [density] px to a dp. Blocks for
   * a while: not on the main thread. Throws where there is no GPU to use; draw it plainly then.
   */
  public fun render(picture: Bitmap, bodies: List<GlassBody>, width: Int, height: Int, density: Float): Bitmap =
      synchronized(lock) {
        val egl = Egl()
        try {
          egl.current(null)
          val g = GlesGlass(picture, width, height)
          val (_, fbo) = GlesGlass.target(width, height)
          GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
          // Rows run downwards everywhere, so nothing is ever flipped: row 0 of what is read back is the top.
          g.draw(bodies, density, GlassFinger.None, flipped = false)
          val px = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
          GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
          GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px)
          GlesGlass.check("reading")
          px.rewind()
          Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(px) }
        } finally {
          egl.release()
        }
      }
}

/** A context of OpenGL ES 3 of its own. Use it from one thread. Throws where there is none to be had. */
public class Egl {
  private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
  private val config: EGLConfig
  private val context: EGLContext
  /** Keeps textures and programs while there is no window. */
  private val spare: EGLSurface

  init {
    check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "eglInitialize" }
    val want =
        intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
    val found = arrayOfNulls<EGLConfig>(1)
    val n = IntArray(1)
    check(EGL14.eglChooseConfig(display, want, 0, found, 0, 1, n, 0) && n[0] > 0) { "no ES 3" }
    config = checkNotNull(found[0])
    context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
    check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
    spare = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
    if (spare == EGL14.EGL_NO_SURFACE) {
      EGL14.eglDestroyContext(display, context)
      error("eglCreatePbufferSurface")
    }
  }

  /** What [current] and [swap] take for a window. */
  public fun window(surface: Surface): EGLSurface {
    val s = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
    check(s != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface 0x${Integer.toHexString(EGL14.eglGetError())}" }
    return s
  }

  /** Draws into [window] from now on, or into nothing. */
  public fun current(window: EGLSurface?) {
    val s = window ?: spare
    check(EGL14.eglMakeCurrent(display, s, s, context)) { "eglMakeCurrent" }
  }

  /** Shows what was drawn into [window]. False if the window is gone. */
  public fun swap(window: EGLSurface): Boolean {
    if (EGL14.eglSwapBuffers(display, window)) return true
    val e = EGL14.eglGetError()
    check(e == EGL14.EGL_BAD_SURFACE || e == EGL14.EGL_BAD_NATIVE_WINDOW) { "swap 0x${Integer.toHexString(e)}" }
    return false
  }

  /** Lets go of [window]. */
  public fun drop(window: EGLSurface) {
    current(null)
    EGL14.eglDestroySurface(display, window)
  }

  /** The end of it. Takes textures and programs with it. The display is shared with the rest of the app and stays. */
  public fun release() {
    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
    EGL14.eglDestroySurface(display, spare)
    EGL14.eglDestroyContext(display, context)
    EGL14.eglReleaseThread()
  }
}

/** [picture] and the glass on it, for the context that is current, over [width] x [height] px. */
public class GlesGlass(private val picture: Bitmap, public val width: Int, public val height: Int) {
  private val programs = HashMap<String, Program>()
  private val sharp = texture()

  /** The picture as wide as the target, and blurred by each amount that was asked for. */
  private val soft = HashMap<Float, Int>()

  init {
    val b = if (Bitmap.Config.ARGB_8888 == picture.config) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
    check("the picture")
  }

  /** Draws all of it into the framebuffer that is bound. [flipped] is for a window, whose first row is its lowest. */
  public fun draw(bodies: List<GlassBody>, density: Float, finger: GlassFinger, flipped: Boolean) {
    val fbo = IntArray(1)
    GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, fbo, 0)
    val seen = bodies.filter { it.visible }
    val looks = seen.map { it.parameters.forSize(it.side / density) }
    val behind = looks.map { p -> soft.getOrPut((p.frosting * density * 4f).toInt() / 4f) { blurred((p.frosting * density).coerceAtLeast(0.1f)) } }
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
    GLES30.glViewport(0, 0, width, height)
    GLES30.glDisable(GLES30.GL_BLEND)
    lay(sharp, width, height, flipped)
    GLES30.glEnable(GLES30.GL_BLEND)
    GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    seen.forEachIndexed { i, b ->
      val o = b.outline
      // Before anything is bound for the drawing, as making a texture binds it.
      val depths = if (o != null) depths(o) else 0
      val room = if (o != null) 1 else GlassShaders.roomFor(b.rects.size)
      val q = if (o != null) use("path", flipped) { GlassShaders.glslPath() } else use("glass$room", flipped) { GlassShaders.glsl(room) }
      q.texture("uBehind", behind[i], 0)
      for ((name, v) in GlassUniforms.material(looks[i], density, finger)) q.set(name, v)
      if (o != null) {
        q.texture("uField", depths, 1)
        q.set("uFieldAt", floatArrayOf(o.left.toFloat(), o.top.toFloat(), o.field.width.toFloat(), o.field.height.toFloat()))
        for ((name, v) in GlassUniforms.path(b.presence, b.tint)) q.set(name, v)
      } else for ((name, v) in GlassUniforms.shapes(b.rects, b.melt, room, tints = b.shapeTints, fade = GlassUniforms.TINT_FADE * density)) q.set(name, v)
      val around = b.around(density)
      val box = b.bounds().apply { inset(-around, -around) }
      q.quad(floor(box.left), floor(box.top), ceil(box.width()) + 1f, ceil(box.height()) + 1f)
    }
    check("drawing")
  }

  /** Gives back its textures and programs, in the context they were made in. */
  public fun release() {
    val all = (soft.values + fields.values + sharp).toIntArray()
    GLES30.glDeleteTextures(all.size, all, 0)
    programs.values.forEach { GLES30.glDeleteProgram(it.id) }
    soft.clear()
    fields.clear()
    programs.clear()
  }

  private fun lay(tex: Int, w: Int, h: Int, flipped: Boolean) {
    val copy = use("copy", flipped, w, h) { GlassShaders.copy() }
    copy.texture("uTex", tex, 0)
    // Fills the target: the share of the picture that is seen each way.
    val k = minOf(picture.width / width.toFloat(), picture.height / height.toFloat())
    copy.set("uPart", if (tex == sharp) floatArrayOf(k * width / picture.width, k * height / picture.height) else floatArrayOf(1f, 1f))
    copy.quad(0f, 0f, w.toFloat(), h.toFloat())
  }

  /** The picture over the target, blurred by [sigma] px: the more, the smaller. */
  private fun blurred(sigma: Float): Int {
    val part = maxOf(1, ceil(sigma / 7f).toInt())
    val w = (width / part).coerceAtLeast(1)
    val h = (height / part).coerceAtLeast(1)
    GLES30.glDisable(GLES30.GL_BLEND)
    val (first, firstFbo) = target(w, h)
    val (second, secondFbo) = target(w, h)
    GLES30.glViewport(0, 0, w, h)
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, firstFbo)
    lay(sharp, w, h, false)
    val blur = use("blur", false, w, h) { GlassShaders.blur() }
    blur.set("uFrosting", floatArrayOf(sigma / part))
    for ((from, to, dir) in listOf(Triple(first, secondFbo, floatArrayOf(1f, 0f)), Triple(second, firstFbo, floatArrayOf(0f, 1f)))) {
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to)
      blur.texture("uTex", from, 0)
      blur.set("uDir", dir)
      blur.quad(0f, 0f, w.toFloat(), h.toFloat())
    }
    GLES30.glDeleteFramebuffers(2, intArrayOf(firstFbo, secondFbo), 0)
    GLES30.glDeleteTextures(1, intArrayOf(second), 0)
    return first
  }

  private val fields = HashMap<GlassOutline, Int>()

  private fun depths(o: GlassOutline): Int = fields.getOrPut(o) {
    val id = texture()
    val px = ByteBuffer.allocateDirect(o.field.depths.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    px.put(o.field.depths)
    px.rewind()
    // Half floats: the GPU smooths between them, which it does not promise for whole ones.
    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16F, o.field.width, o.field.height, 0, GLES30.GL_RED, GLES30.GL_FLOAT, px)
    id
  }

  private fun use(name: String, flipped: Boolean, w: Int = width, h: Int = height, frag: () -> String): Program {
    val p = programs.getOrPut(name) { Program(name, frag()) }
    GLES30.glUseProgram(p.id)
    p.set("uWin", floatArrayOf(w.toFloat(), h.toFloat(), if (flipped) -1f else 1f, 0f))
    return p
  }

  private class Program(name: String, frag: String) {
    val id = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
      for ((type, src) in listOf(GLES30.GL_VERTEX_SHADER to GlassShaders.quad(), GLES30.GL_FRAGMENT_SHADER to frag)) {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "$name: ${GLES30.glGetShaderInfoLog(s)}" }
        GLES30.glAttachShader(id, s)
        GLES30.glDeleteShader(s)
      }
      GLES30.glLinkProgram(id)
      val ok = IntArray(1)
      GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
      check(ok[0] != 0) { "$name: ${GLES30.glGetProgramInfoLog(id)}" }
    }

    private fun at(name: String): Int = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

    /** An array of vectors is told from a single one by its length alone: those of [ARRAYS] are arrays. */
    fun set(name: String, v: FloatArray) {
      val n = ARRAYS[name] ?: v.size
      when (n) {
        1 -> GLES30.glUniform1fv(at(name), v.size, v, 0)
        2 -> GLES30.glUniform2fv(at(name), v.size / 2, v, 0)
        3 -> GLES30.glUniform3fv(at(name), v.size / 3, v, 0)
        else -> GLES30.glUniform4fv(at(name), v.size / 4, v, 0)
      }
    }

    fun texture(name: String, tex: Int, unit: Int) {
      GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
      GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
      GLES30.glUniform1i(at(name), unit)
      GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    fun quad(x: Float, y: Float, w: Float, h: Float) {
      GLES30.glUniform4f(at("uQuad"), x, y, w, h)
      GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }
  }

  internal companion object {
    private val ARRAYS = mapOf("uShape" to 4, "uCorner" to 4, "uKind" to 2, "uTint" to 4)

    fun check(where: String) {
      val e = GLES30.glGetError()
      check(e == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(e)} in $where" }
    }

    /** A new texture, bound and still empty: smooth, and held at its edges. */
    fun texture(): Int {
      val id = IntArray(1)
      GLES30.glGenTextures(1, id, 0)
      GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
      for (f in intArrayOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, f, GLES30.GL_LINEAR)
      for (s in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, s, GLES30.GL_CLAMP_TO_EDGE)
      return id[0]
    }

    /** A texture and the framebuffer that draws into it. */
    fun target(w: Int, h: Int): Pair<Int, Int> {
      val tex = texture()
      GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
      val id = IntArray(1)
      GLES30.glGenFramebuffers(1, id, 0)
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0])
      GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
      check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "framebuffer" }
      return tex to id[0]
    }
  }
}
