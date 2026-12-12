package com.aetherforge.worldgen

import kotlin.math.*

enum class Biome { ALPINE, TEMPERATE_FOREST, MEADOW, WETLAND, SUBTROPICAL }

data class ClimateSample(
    val temperature: Double,
    val moisture: Double,
    val altitude: Double,
    val slope: Double,
    val biome: Biome,
    /** Smooth blend weights; values sum to 1. */
    val biomeWeights: Map<Biome, Double>
)

data class TerrainSample(
    val heightMeters: Double,
    val normalX: Double,
    val normalY: Double,
    val normalZ: Double,
    val climate: ClimateSample
)

data class VegetationInstance(
    val stableId: Long,
    val xMeters: Double,
    val zMeters: Double,
    val species: String,
    val scale: Double,
    val yawRadians: Double
)

data class WorldConfig(
    val chunkSizeMeters: Int = 128,
    val coreSizeMeters: Int = 1024,
    val maxTerrainHeightMeters: Double = 260.0,
    val vegetationCellMeters: Int = 12
) {
    init {
        require(chunkSizeMeters > 0 && coreSizeMeters >= chunkSizeMeters)
        require(coreSizeMeters % chunkSizeMeters == 0)
        require(vegetationCellMeters > 0)
    }
}

/**
 * Pure seeded world model. Coordinates are global metres; adjacent chunks sample the same
 * continuous fields, so terrain/climate/biome/vegetation have no chunk seams.
 */
class WorldGenerator(val seed: WorldSeed, val config: WorldConfig = WorldConfig()) {
    private val noise = DeterministicNoise(seed.value)

    private fun warped(x: Double, z: Double): Pair<Double, Double> {
        val wx = noise.fbm(x + 193.0, z - 71.0, 310.0, 3, 0xA11L) * 54.0
        val wz = noise.fbm(x - 47.0, z + 229.0, 310.0, 3, 0xB22L) * 54.0
        return (x + wx) to (z + wz)
    }

    fun heightAt(xMeters: Double, zMeters: Double): Double {
        val (x, z) = warped(xMeters, zMeters)
        val continent = noise.fbm(x, z, 1500.0, 5, 0x101L)
        val hills = noise.fbm(x, z, 310.0, 5, 0x202L)
        val detail = noise.fbm(x, z, 48.0, 4, 0x303L)
        val ridgeRaw = noise.fbm(x + 811.0, z - 401.0, 680.0, 4, 0x404L)
        val ridges = 1.0 - abs(ridgeRaw)
        val broad = continent * 74.0 + hills * 34.0 + ridges * max(0.0, continent) * 88.0
        val fine = detail * 5.5
        // A broad, smooth river basin cuts through the initial core and continues seamlessly.
        val riverPath = 150.0 * sin(xMeters / 760.0) + 65.0 * sin(xMeters / 310.0)
        val riverDistance = abs(zMeters - riverPath)
        val riverCarve = exp(-(riverDistance * riverDistance) / (2.0 * 58.0 * 58.0)) * 21.0
        return (broad + fine - riverCarve).coerceIn(-35.0, config.maxTerrainHeightMeters)
    }

    private fun slopeAt(x: Double, z: Double): Double {
        val d = 3.0
        val dx = (heightAt(x + d, z) - heightAt(x - d, z)) / (2.0 * d)
        val dz = (heightAt(x, z + d) - heightAt(x, z - d)) / (2.0 * d)
        return atan(sqrt(dx * dx + dz * dz))
    }

    fun climateAt(xMeters: Double, zMeters: Double): ClimateSample {
        val altitude = heightAt(xMeters, zMeters)
        val tempNoise = noise.fbm(xMeters, zMeters, 920.0, 4, 0x515L)
        val moistureNoise = noise.fbm(xMeters, zMeters, 640.0, 4, 0x616L)
        val latitudeBand = cos(zMeters / 5200.0).coerceIn(-1.0, 1.0)
        val temperature = (0.56 + latitudeBand * 0.19 + tempNoise * 0.16 - altitude / 850.0).coerceIn(0.0, 1.0)
        val moisture = (0.52 + moistureNoise * 0.31 + noise.fbm(xMeters, zMeters, 180.0, 2, 0x717L) * 0.10).coerceIn(0.0, 1.0)
        val slope = slopeAt(xMeters, zMeters)
        val weights = biomeWeights(temperature, moisture, altitude, slope)
        val biome = weights.maxBy { it.value }.key
        return ClimateSample(temperature, moisture, altitude, slope, biome, weights)
    }

    private fun smoothBand(value: Double, center: Double, width: Double): Double {
        val t = ((value - (center - width)) / (2.0 * width)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun biomeWeights(t: Double, m: Double, h: Double, slope: Double): Map<Biome, Double> {
        val alpine = smoothBand(h, 155.0, 75.0) * (0.55 + 0.45 * (1.0 - t))
        val wet = smoothBand(m, 0.73, 0.22) * (1.0 - smoothBand(h, 42.0, 35.0))
        val subtropical = smoothBand(t, 0.76, 0.18) * smoothBand(m, 0.48, 0.35)
        val forest = (1.0 - smoothBand(h, 175.0, 65.0)) * (1.0 - smoothBand(m, 0.90, 0.08)) * (0.35 + 0.65 * m)
        val meadow = (1.0 - alpine) * (1.0 - wet * 0.75) * (1.0 - subtropical * 0.55)
        val raw = mapOf(
            Biome.ALPINE to alpine,
            Biome.TEMPERATE_FOREST to forest,
            Biome.MEADOW to meadow,
            Biome.WETLAND to wet,
            Biome.SUBTROPICAL to subtropical
        ).mapValues { (_, v) -> v.coerceAtLeast(0.015) * (1.0 - (slope / 1.55).coerceIn(0.0, 0.45)) }
        val sum = raw.values.sum().coerceAtLeast(1e-9)
        return raw.mapValues { it.value / sum }
    }

    fun sample(xMeters: Double, zMeters: Double): TerrainSample {
        val step = 2.0
        val h = heightAt(xMeters, zMeters)
        val dx = (heightAt(xMeters + step, zMeters) - heightAt(xMeters - step, zMeters)) / (2.0 * step)
        val dz = (heightAt(xMeters, zMeters + step) - heightAt(xMeters, zMeters - step)) / (2.0 * step)
        val nx = -dx; val ny = 1.0; val nz = -dz
        val length = sqrt(nx * nx + ny * ny + nz * nz)
        return TerrainSample(h, nx / length, ny / length, nz / length, climateAt(xMeters, zMeters))
    }

    fun vegetationInCell(cellX: Int, cellZ: Int): List<VegetationInstance> {
        val size = config.vegetationCellMeters
        val x0 = cellX.toDouble() * size
        val z0 = cellZ.toDouble() * size
        val candidates = ArrayList<VegetationInstance>(3)
        repeat(3) { index ->
            val salt = 0x900L + index * 97L
            val rx = noise.unit(cellX, cellZ, salt)
            val rz = noise.unit(cellX, cellZ, salt + 1L)
            val x = x0 + rx * size
            val z = z0 + rz * size
            val climate = climateAt(x, z)
            val h = climate.altitude
            val slope = climate.slope
            if (h !in -5.0..205.0 || slope > 0.78) return@repeat
            val forest = climate.biomeWeights[Biome.TEMPERATE_FOREST] ?: 0.0
            val meadow = climate.biomeWeights[Biome.MEADOW] ?: 0.0
            val wet = climate.biomeWeights[Biome.WETLAND] ?: 0.0
            val roll = noise.unit(cellX, cellZ, salt + 2L)
            val species = when {
                roll < forest * 0.78 -> "temperate_tree"
                roll < forest * 0.78 + wet * 0.35 -> "willow"
                roll < forest * 0.78 + wet * 0.35 + meadow * 0.32 -> "flower_cluster"
                else -> return@repeat
            }
            val id = noise.hash(cellX, cellZ, salt + 3L)
            candidates += VegetationInstance(
                id, x, z, species,
                0.72 + noise.unit(cellX, cellZ, salt + 4L) * 0.76,
                noise.unit(cellX, cellZ, salt + 5L) * Math.PI * 2.0
            )
        }
        return candidates
    }
}
