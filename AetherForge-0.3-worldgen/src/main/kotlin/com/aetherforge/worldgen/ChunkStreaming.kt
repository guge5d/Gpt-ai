package com.aetherforge.worldgen

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

data class ChunkCoord(val x: Int, val z: Int)
enum class TerrainLod(val stepMeters: Int) { HIGH(2), MEDIUM(4), LOW(8), FAR(16) }

data class ChunkRequest(
    val coord: ChunkCoord,
    val lod: TerrainLod,
    val priority: Double,
    val isCoreRegion: Boolean
)

/** The original 1 km square is always the first playable region; expansion is seamless. */
class ChunkStreamingPlanner(private val config: WorldConfig = WorldConfig()) {
    private val halfCoreChunks = config.coreSizeMeters / config.chunkSizeMeters / 2

    fun chunkAt(xMeters: Double, zMeters: Double): ChunkCoord =
        ChunkCoord(floor(xMeters / config.chunkSizeMeters).toInt(), floor(zMeters / config.chunkSizeMeters).toInt())

    fun isCore(coord: ChunkCoord): Boolean =
        coord.x in -halfCoreChunks until halfCoreChunks && coord.z in -halfCoreChunks until halfCoreChunks

    /**
     * Called around the viewer. The outer ring is prefetched before the viewer reaches the
     * current edge. Returned ordering is nearest-first; generation itself stays seed-pure.
     */
    fun plan(viewX: Double, viewZ: Double, loadRadiusChunks: Int = 5, prefetchRing: Int = 2): List<ChunkRequest> {
        require(loadRadiusChunks >= 1 && prefetchRing >= 1)
        val center = chunkAt(viewX, viewZ)
        val requests = ArrayList<ChunkRequest>()
        for (dz in -loadRadiusChunks..loadRadiusChunks) for (dx in -loadRadiusChunks..loadRadiusChunks) {
            val distance = sqrt((dx * dx + dz * dz).toDouble())
            if (distance > loadRadiusChunks + 0.25) continue
            val coord = ChunkCoord(center.x + dx, center.z + dz)
            val lod = when {
                distance <= 1.5 -> TerrainLod.HIGH
                distance <= 3.0 -> TerrainLod.MEDIUM
                distance <= 4.5 -> TerrainLod.LOW
                else -> TerrainLod.FAR
            }
            // Outer chunks are requested early, not when the player has already crossed the edge.
            val edgeBoost = if (distance >= loadRadiusChunks - prefetchRing) 0.18 else 0.0
            requests += ChunkRequest(coord, lod, 1.0 / (1.0 + distance) + edgeBoost, isCore(coord))
        }
        return requests.sortedByDescending { it.priority }
    }

    fun shouldPrefetch(viewX: Double, viewZ: Double, velocityX: Double, velocityZ: Double): Boolean {
        val coord = chunkAt(viewX, viewZ)
        val localX = viewX - coord.x * config.chunkSizeMeters
        val localZ = viewZ - coord.z * config.chunkSizeMeters
        val margin = config.chunkSizeMeters * 0.35
        return (velocityX > 0 && localX > config.chunkSizeMeters - margin) ||
            (velocityX < 0 && localX < margin) ||
            (velocityZ > 0 && localZ > config.chunkSizeMeters - margin) ||
            (velocityZ < 0 && localZ < margin)
    }
}

/** Stateless terrain mesh sampling plan; adjacent chunks share exact global sample coordinates. */
object TerrainLodSampling {
    fun sampleCoordinates(coord: ChunkCoord, chunkSize: Int, lod: TerrainLod): Sequence<Pair<Double, Double>> {
        val step = max(1, lod.stepMeters)
        val startX = coord.x * chunkSize
        val startZ = coord.z * chunkSize
        return sequence {
            var z = 0
            while (z <= chunkSize) {
                var x = 0
                while (x <= chunkSize) {
                    yield((startX + x).toDouble() to (startZ + z).toDouble())
                    x += step
                }
                z += step
            }
        }
    }
}
