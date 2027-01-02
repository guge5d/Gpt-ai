/*
 * Copyright (c) 2026 Starbright Lab.
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */
package io.github.mrfruitdude.liquidglass.engine

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.mrfruitdude.liquidglass.GlassFinger
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Draws glass on a canvas. The part that `compose` and `views` have in common; an app needs it only for a way of its own.
 *
 * [update] says what there is and [draw] puts it on a canvas. After a [draw], an [update] alone is enough to change what is
 * seen in the next frame, as the canvas only holds on to a node: call it before each frame while something moves behind the
 * glass, for example from an `OnPreDrawListener`. Main thread only.
 */
public class GlassPainter(
    /** How it should be drawn. Only [GlassTechnique.best] and what comes after it work. */
    technique: GlassTechnique = GlassTechnique.best(),
) {
  /** How it is drawn: as asked for, or by triangles if the device does not take the shader. */
  public val technique: GlassTechnique =
      if (technique == GlassTechnique.Shader && Build.VERSION.SDK_INT >= 33 && !ShaderGlass.works) GlassTechnique.Mesh else technique

  private var bodies: List<GlassBody> = emptyList()
  private var finger = GlassFinger.None
  private var density = 1f
  private var seen = false
  private val nodes: Nodes? = if (this.technique != GlassTechnique.Plain && Build.VERSION.SDK_INT >= 29) Nodes(this.technique) else null
  private val plain = PlainGlass()

  /**
   * [bodies] are in px of the canvas, [density] of them to a dp. [source] lies behind them, and [sourceToLocal] takes its px
   * to those of the canvas. Without a source the glass is drawn plainly.
   */
  public fun update(bodies: List<GlassBody>, density: Float, source: GlassSource?, sourceToLocal: Matrix, finger: GlassFinger = GlassFinger.None) {
    this.bodies = bodies.filter { it.visible }
    this.density = density
    this.finger = finger
    seen = source != null && source.width > 0f && source.height > 0f
    if (nodes != null && Build.VERSION.SDK_INT >= 29 && source != null && seen) nodes.update(this.bodies, density, source, sourceToLocal, finger)
  }

  /** Draws what [update] was told. On a canvas in software, as for a screenshot by `View.draw`, it is drawn plainly. */
  public fun draw(canvas: Canvas) {
    if (bodies.isEmpty() && nodes == null) return
    if (nodes != null && Build.VERSION.SDK_INT >= 29 && seen && canvas.isHardwareAccelerated) nodes.draw(canvas)
    else plain.draw(canvas, bodies, density, finger)
  }

  /** Lets go of what it holds. It can be used again. */
  public fun release() {
    if (nodes != null && Build.VERSION.SDK_INT >= 29) nodes.release()
    bodies = emptyList()
  }

  /** What is on the canvas: one node, and in it a drawing per body. */
  @RequiresApi(29)
  private class Nodes(private val technique: GlassTechnique) {
    private val out = RenderNode("glass")
    private val each = ArrayList<BodyDrawing>()

    fun update(bodies: List<GlassBody>, density: Float, source: GlassSource, sourceToLocal: Matrix, finger: GlassFinger) {
      while (each.size > bodies.size) each.removeAt(each.lastIndex).release()
      while (each.size < bodies.size) each += if (technique == GlassTechnique.Shader && Build.VERSION.SDK_INT >= 33) ShaderGlass() else MeshGlass()
      val all = RectF()
      bodies.forEachIndexed { i, b ->
        val around = b.around(density)
        val box = b.bounds().apply { inset(-around, -around) }
        all.union(box)
        each[i].update(b, box, density, source, sourceToLocal, finger)
      }
      out.setPosition(floor(all.left).toInt(), floor(all.top).toInt(), ceil(all.right).toInt(), ceil(all.bottom).toInt())
      val c = out.beginRecording()
      try {
        c.translate(-floor(all.left), -floor(all.top))
        for (e in each) e.draw(c)
      } finally {
        out.endRecording()
      }
    }

    fun draw(canvas: Canvas) = canvas.drawRenderNode(out)

    fun release() {
      each.forEach { it.release() }
      each.clear()
      out.discardDisplayList()
    }
  }
}

/** One way to draw one [GlassBody] into a node. */
@RequiresApi(29)
internal interface BodyDrawing {
  /** [box] is all the room the body takes, with its shadow. */
  fun update(body: GlassBody, box: RectF, density: Float, source: GlassSource, sourceToLocal: Matrix, finger: GlassFinger)

  fun draw(canvas: Canvas)

  fun release()
}
