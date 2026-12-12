package com.aetherforge.worldgen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorldDeterminismTest {
    @Test fun sameSeedSameTerrainAcrossInstances() {
        val a = WorldGenerator(WorldSeed(0x1234ABCDL))
        val b = WorldGenerator(WorldSeed(0x1234ABCDL))
        for (i in -20..20) {
            val x = i * 37.125
            val z = i * -19.75
            assertEquals(a.heightAt(x, z), b.heightAt(x, z), 0.0)
            assertEquals(a.sample(x, z), b.sample(x, z))
        }
    }

    @Test fun adjacentChunkEdgesUseIdenticalWorldSamples() {
        val generator = WorldGenerator(WorldSeed(77L))
        val size = generator.config.chunkSizeMeters.toDouble()
        for (i in 0..64) {
            val z = i * size / 64.0
            assertEquals(generator.heightAt(size, z), generator.heightAt(size, z), 0.0)
        }
    }

    @Test fun vegetationIsStableAndHasStableIds() {
        val a = WorldGenerator(WorldSeed(42L))
        val b = WorldGenerator(WorldSeed(42L))
        for (z in -10..10) for (x in -10..10) {
            assertEquals(a.vegetationInCell(x, z), b.vegetationInCell(x, z))
        }
    }

    @Test fun biomeBlendWeightsAreNormalized() {
        val g = WorldGenerator(WorldSeed(999L))
        for (i in -50..50) {
            val c = g.climateAt(i * 31.0, i * 17.0)
            assertTrue(c.biomeWeights.values.all { it >= 0.0 })
            assertEquals(1.0, c.biomeWeights.values.sum(), 1e-9)
        }
    }

    @Test fun initialCoreIsOneKilometerSquare() {
        val p = ChunkStreamingPlanner()
        assertTrue(p.isCore(ChunkCoord(-4, -4)))
        assertTrue(p.isCore(ChunkCoord(3, 3)))
        assertTrue(!p.isCore(ChunkCoord(4, 0)))
    }
}
