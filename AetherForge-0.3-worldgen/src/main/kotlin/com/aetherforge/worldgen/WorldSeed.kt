package com.aetherforge.worldgen

/** Stable world identity. Persist this value in the save header and share it with other players. */
@JvmInline
value class WorldSeed(val value: Long) {
    companion object {
        fun fromUnsignedString(text: String): WorldSeed =
            WorldSeed(java.lang.Long.parseUnsignedLong(text.trim()))
    }
}
