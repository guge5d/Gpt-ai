package com.aetherforge.worldgen

import kotlin.math.floor

/**
 * Stateless, coordinate-hashed noise. No mutable RNG: results do not depend on call order,
 * thread scheduling, chunk load order or application restarts.
 */
internal class DeterministicNoise(private val seed: Long) {
    private fun mix(input: Long): Long {
        var z = input
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    fun hash(x: Int, z: Int, salt: Long = 0L): Long {
        val a = mix(seed xor salt xor (x.toLong() * -7046029254386353131L))
        return mix(a xor (z.toLong() * -4417276706812531889L))
    }

    fun unit(x: Int, z: Int, salt: Long = 0L): Double =
        (hash(x, z, salt).ushr(11).toDouble()) * (1.0 / 9007199254740992.0)

    private fun smooth(t: Double) = t * t * (3.0 - 2.0 * t)

    fun value(x: Double, z: Double, scale: Double, salt: Long = 0L): Double {
        val px = x / scale
        val pz = z / scale
        val ix = floor(px).toInt()
        val iz = floor(pz).toInt()
        val fx = smooth(px - ix)
        val fz = smooth(pz - iz)
        val a = unit(ix, iz, salt)
        val b = unit(ix + 1, iz, salt)
        val c = unit(ix, iz + 1, salt)
        val d = unit(ix + 1, iz + 1, salt)
        val ab = a + (b - a) * fx
        val cd = c + (d - c) * fx
        return (ab + (cd - ab) * fz) * 2.0 - 1.0
    }

    fun fbm(x: Double, z: Double, baseScale: Double, octaves: Int, salt: Long): Double {
        var amplitude = 0.5
        var frequency = 1.0
        var total = 0.0
        var norm = 0.0
        repeat(octaves) { octave ->
            total += value(x * frequency, z * frequency, baseScale, salt + octave * 101L) * amplitude
            norm += amplitude
            amplitude *= 0.5
            frequency *= 2.0
        }
        return total / norm
    }
}
