package dev.apkworkbench.core

/** Worker threads for parsing: one per core, limited so large DEX files still fit in memory. */
object Workers {
    fun count(): Int = minOf(
        Runtime.getRuntime().availableProcessors(),
        (Runtime.getRuntime().maxMemory() / (96L * 1024 * 1024)).toInt(),
        6
    ).coerceAtLeast(1)
}
