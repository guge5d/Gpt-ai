package dev.apkworkbench.hub

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One place that sets how long every transition takes. */
object Motion {
    enum class Speed(val label: String, val factor: Float) { NORMAL("标准", 1f), FAST("快", 0.55f), OFF("关闭", 0f) }

    var speed by mutableStateOf(Speed.NORMAL)
        private set

    fun ms(base: Int): Int = (base * speed.factor).toInt()

    fun load(context: Context) {
        val saved = context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("motion", null)
        speed = Speed.values().firstOrNull { it.name == saved } ?: Speed.NORMAL
    }

    fun choose(context: Context, value: Speed) {
        speed = value
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("motion", value.name).apply()
    }
}
