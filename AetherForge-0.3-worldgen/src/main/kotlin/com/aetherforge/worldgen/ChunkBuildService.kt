package com.aetherforge.worldgen

import java.util.LinkedHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Immutable CPU-side chunk snapshot. Renderer uploads it only when the chunk becomes visible. */
data class GeneratedChunk(
    val coord: ChunkCoord,
    val lod: TerrainLod,
    val sideVertices: Int,
    val positions: FloatArray,
    val normals: FloatArray
)

/**
 * Bounded background generator/cache. Work never runs on the render thread; repeated requests
 * for the same coordinate+LOD share one future. Cache contents are disposable because the
 * world is reproducible from its seed.
 */
class ChunkBuildService(
    private val generator: WorldGenerator,
    workerCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
    private val cacheLimit: Int = 96
) : AutoCloseable {
    private data class Key(val coord: ChunkCoord, val lod: TerrainLod)
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newFixedThreadPool(workerCount.coerceAtLeast(1))
    private val inFlight = HashMap<Key, CompletableFuture<GeneratedChunk>>()
    private val cache = object : LinkedHashMap<Key, GeneratedChunk>(cacheLimit, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, GeneratedChunk>?): Boolean =
            size > cacheLimit
    }

    @Synchronized
    fun request(coord: ChunkCoord, lod: TerrainLod): CompletableFuture<GeneratedChunk> {
        check(!closed.get()) { "ChunkBuildService is closed" }
        val key = Key(coord, lod)
        cache[key]?.let { return CompletableFuture.completedFuture(it) }
        inFlight[key]?.let { return it }
        val future = CompletableFuture.supplyAsync({ build(key) }, executor)
        inFlight[key] = future
        future.whenComplete { chunk, error ->
            synchronized(this) {
                inFlight.remove(key)
                if (error == null && chunk != null && !closed.get()) cache[key] = chunk
            }
        }
        return future
    }

    /** Queue a near-view set; caller should pass planner output (nearest/highest priority first). */
    fun prefetch(requests: List<ChunkRequest>): List<CompletableFuture<GeneratedChunk>> =
        requests.sortedByDescending { it.priority }.map { request(it.coord, it.lod) }

    private fun build(key: Key): GeneratedChunk {
        val size = generator.config.chunkSizeMeters
        val step = key.lod.stepMeters
        val side = size / step + 1
        val count = side * side
        val positions = FloatArray(count * 3)
        val normals = FloatArray(count * 3)
        var index = 0
        val originX = key.coord.x * size
        val originZ = key.coord.z * size
        for (z in 0 until side) for (x in 0 until side) {
            val wx = (originX + x * step).toDouble()
            val wz = (originZ + z * step).toDouble()
            val h = generator.heightAt(wx, wz)
            val delta = step.toDouble()
            val dx = (generator.heightAt(wx + delta, wz) - generator.heightAt(wx - delta, wz)) / (2.0 * delta)
            val dz = (generator.heightAt(wx, wz + delta) - generator.heightAt(wx, wz - delta)) / (2.0 * delta)
            var nx = -dx; var ny = 1.0; var nz = -dz
            val length = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
            nx /= length; ny /= length; nz /= length
            positions[index] = wx.toFloat()
            positions[index + 1] = h.toFloat()
            positions[index + 2] = wz.toFloat()
            normals[index] = nx.toFloat()
            normals[index + 1] = ny.toFloat()
            normals[index + 2] = nz.toFloat()
            index += 3
        }
        return GeneratedChunk(key.coord, key.lod, side, positions, normals)
    }

    @Synchronized
    override fun close() {
        if (closed.compareAndSet(false, true)) {
            inFlight.values.forEach { it.cancel(true) }
            inFlight.clear()
            executor.shutdownNow()
            cache.clear()
        }
    }
}
