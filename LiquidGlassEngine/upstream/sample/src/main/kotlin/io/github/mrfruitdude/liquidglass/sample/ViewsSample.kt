/*
 * Copyright (c) 2026 MrFruitDude and the contributors of this library.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package io.github.mrfruitdude.liquidglass.sample

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import io.github.mrfruitdude.liquidglass.GlassParameters
import io.github.mrfruitdude.liquidglass.views.CornerConfiguration
import io.github.mrfruitdude.liquidglass.views.GlassContainerView
import io.github.mrfruitdude.liquidglass.views.GlassEffect
import io.github.mrfruitdude.liquidglass.views.GlassView
import io.github.mrfruitdude.liquidglass.views.setGlassStyle

/** Glass in plain views: a card on its own, and two pieces in a container that melt. */
class ViewsSample(context: Context) : FrameLayout(context) {
  private val density = resources.displayMetrics.density

  private fun dp(v: Int) = (v * density).toInt()

  init {
    clipChildren = false
    val picture = ImageView(context).apply {
      scaleType = ImageView.ScaleType.CENTER_CROP
      setImageBitmap(Scene.Letters.picture(1200, 1200))
    }
    addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

    val card = GlassView(context).apply {
      effect = GlassEffect(GlassEffect.Style.Regular, isInteractive = true)
      cornerConfiguration = CornerConfiguration.corners(32f)
      backdrop = picture
      isClickable = true
      addView(words("GlassView"), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
    addView(card, LayoutParams(dp(260), dp(130), Gravity.CENTER).apply { bottomMargin = dp(110) })

    val both = GlassContainerView(context).apply {
      spacing = 30f
      backdrop = picture
      clipChildren = false
      setGlassStyle(GlassEffect(GlassParameters.Clear.copy(aberration = 0.12f), isInteractive = true))
      for (i in 0..1) {
        addView(
            GlassView(context).apply { isClickable = true },
            LayoutParams(dp(90), dp(90), Gravity.CENTER_VERTICAL).apply { leftMargin = dp(10 + 104 * i) })
      }
    }
    addView(both, LayoutParams(dp(214), dp(110), Gravity.CENTER).apply { topMargin = dp(150) })
  }

  private fun words(s: String) = TextView(context).apply {
    text = s
    textSize = 20f
    gravity = Gravity.CENTER
    setTextColor(Color.BLACK)
  }
}
