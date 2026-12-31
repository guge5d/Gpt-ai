package dev.apkworkbench.runtime.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeCompatibilityTest {
    private fun profile(
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
        is64Bit: Boolean = true,
        sdk: Int = 36,
        availableRam: Long = 2L * 1024L * 1024L * 1024L
    ) = RuntimeHostProfile(
        sdkInt = sdk,
        manufacturer = "Test",
        model = "Device",
        supportedAbis = abis,
        is64BitProcess = is64Bit,
        processorCount = 8,
        totalRamBytes = 8L * 1024L * 1024L * 1024L,
        availableRamBytes = availableRam,
        appDataTotalBytes = 32L * 1024L * 1024L * 1024L,
        appDataFreeBytes = 16L * 1024L * 1024L * 1024L
    )

    @Test fun reportsArm64AbiIntersection() {
        val result = RuntimeCompatibility.assess(profile(), listOf("arm64-v8a"))
        assertEquals(AbiCompatibility.MATCH, result.abiCompatibility)
        assertEquals(listOf("arm64-v8a"), result.matchingAbis)
    }

    @Test fun reportsNoAbiIntersection() {
        val result = RuntimeCompatibility.assess(profile(), listOf("x86_64"))
        assertEquals(AbiCompatibility.NO_MATCH, result.abiCompatibility)
        assertTrue(result.warnings.any { it.contains("无交集") })
    }

    @Test fun unknownWhenGuestAbiIsMissing() {
        val result = RuntimeCompatibility.assess(profile(), emptyList())
        assertEquals(AbiCompatibility.UNKNOWN, result.abiCompatibility)
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test fun warnsWhenHostProcessIs32Bit() {
        val result = RuntimeCompatibility.assess(profile(is64Bit = false), listOf("arm64-v8a"))
        assertTrue(result.warnings.any { it.contains("32 位") })
    }

    @Test fun warnsForLowMemoryAndUnsupportedApi() {
        val result = RuntimeCompatibility.assess(
            profile(sdk = 25, availableRam = 128L * 1024L * 1024L),
            listOf("arm64-v8a")
        )
        assertTrue(result.warnings.any { it.contains("API") })
        assertTrue(result.warnings.any { it.contains("512 MiB") })
    }
}
