package dev.apkworkbench.runtime.probe

/** Small deterministic targets used only by the ART hook device test. */
object ArtHookStaticProbe {
    @JvmStatic fun add(left: Int, right: Int): Int = left + right
    @JvmStatic fun echo(value: String): String = "probe:$value"
    @JvmStatic fun throwIfNegative(value: Int): String {
        require(value >= 0) { "probe-negative-$value" }
        return "ok:$value"
    }
}

class ArtHookInstanceProbe(private val prefix: String) {
    fun format(value: Int): String = "$prefix-$value"
}
