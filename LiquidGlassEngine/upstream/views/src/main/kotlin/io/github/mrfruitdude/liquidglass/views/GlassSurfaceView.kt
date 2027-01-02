/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.views

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import io.github.mrfruitdude.liquidglass.GlassFinger
import io.github.mrfruitdude.liquidglass.engine.Egl
import io.github.mrfruitdude.liquidglass.engine.GlassBody
import io.github.mrfruitdude.liquidglass.engine.GlesGlass
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * A fixed picture with glass that moves on it, drawn by OpenGL ES 3 on a thread of its own. This is the way to have the whole
 * look, melting shapes and all, before Android 13: put it behind everything else in the window and the words over it.
 *
 * It draws when it is told to by [show] and never by itself. If the GPU fails, it stops for good, calls [onFailed] and
 * stays empty: have something plain to show in its place.
 */
public class GlassSurfaceView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : SurfaceView(context, attrs), SurfaceHolder.Callback {
  /** One moment of it. */
  private class Moment(val picture: Bitmap, val bodies: List<GlassBody>, val finger: GlassFinger, val density: Float)

  /** Called on the main thread with a word on what went wrong. */
  public var onFailed: ((String) -> Unit)? = null

  private var thread: HandlerThread? = null
  private var handler: Handler? = null
  private var last: Moment? = null
  private val next = AtomicReference<Moment?>()

  init {
    holder.addCallback(this)
  }

  /** Shows [picture], cut to fill the view, with the glass of [bodies] on it, in px of this view. Main thread only. */
  public fun show(picture: Bitmap, bodies: List<GlassBody>, finger: GlassFinger = GlassFinger.None) {
    val m = Moment(picture, bodies, finger, resources.displayMetrics.density)
    last = m
    // One that is not drawn yet is replaced.
    if (next.getAndSet(m) == null) handler?.post { guarded { next.getAndSet(null)?.let(::draw) } }
  }

  // --- the drawing thread ------------------------------------------------------------------------

  private var egl: Egl? = null
  private var window: EGLSurface? = null
  private var glass: GlesGlass? = null
  private var of: Bitmap? = null
  private var w = 0
  private var h = 0
  @Volatile private var dead = false

  private fun draw(m: Moment) {
    val e = egl ?: return
    val to = window ?: return
    val g = glass?.takeIf { of === m.picture && it.width == w && it.height == h } ?: run {
      // Takes the old textures with it.
      glass?.release()
      GlesGlass(m.picture, w, h).also {
        glass = it
        of = m.picture
      }
    }
    g.draw(m.bodies, m.density, m.finger, flipped = true)
    if (!e.swap(to)) letGo()
  }

  private fun letGo() {
    window?.let { egl?.drop(it) }
    window = null
  }

  private fun free() {
    runCatching { letGo() }
    egl?.release()
    egl = null
    glass = null
    of = null
  }

  private fun guarded(block: () -> Unit) {
    if (dead) return
    try {
      block()
    } catch (e: Throwable) {
      dead = true
      Log.w("GlassSurfaceView", "no glass: ${e.message}")
      runCatching { free() }
      post { onFailed?.invoke(e.message ?: e.javaClass.simpleName) }
    }
  }

  // --- the surface -------------------------------------------------------------------------------

  override fun surfaceCreated(holder: SurfaceHolder) {}

  override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
    val h = handler ?: HandlerThread("GlassSurface", Process.THREAD_PRIORITY_DISPLAY).let {
      it.start()
      thread = it
      Handler(it.looper).also { h -> handler = h }
    }
    val surface: Surface = holder.surface
    val m = last
    next.set(null)
    h.post {
      guarded {
        letGo()
        val e = egl ?: Egl().also { egl = it }
        window = e.window(surface).also(e::current)
        this.w = width
        this.h = height
        m?.let(::draw)
      }
    }
  }

  /** Returns once the drawing thread has let go of the surface: some drivers crash if it goes away under them. */
  override fun surfaceDestroyed(holder: SurfaceHolder) {
    val t = thread ?: return
    val done = CountDownLatch(1)
    handler?.post {
      runCatching { free() }
      done.countDown()
      t.quitSafely()
    }
    runCatching { done.await(1500, TimeUnit.MILLISECONDS) }
    handler = null
    thread = null
    next.set(null)
  }
}
