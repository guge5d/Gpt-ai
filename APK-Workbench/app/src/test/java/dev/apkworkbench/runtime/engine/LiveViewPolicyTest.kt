package dev.apkworkbench.runtime.engine

import org.junit.Assert.*
import org.junit.Test

class LiveViewPolicyTest {
    @Test fun smallScreenBlocksApkAboveOneHundredMiB() {
        val result = LiveViewPolicy.evaluate(
            apkSizeBytes = LiveViewPolicy.MOBILE_APK_SIZE_LIMIT_BYTES + 1,
            smallestScreenWidthDp = 411,
            guestDisplayAdapterAvailable = true
        )
        assertFalse(result.allowedByDevicePolicy)
        assertFalse(result.isLargeScreen)
        assertTrue(result.reason.contains("100 MiB"))
    }

    @Test fun largeScreenDoesNotApplyMobileSizeBlock() {
        val result = LiveViewPolicy.evaluate(
            apkSizeBytes = LiveViewPolicy.MOBILE_APK_SIZE_LIMIT_BYTES + 1,
            smallestScreenWidthDp = 600,
            guestDisplayAdapterAvailable = true
        )
        assertTrue(result.allowedByDevicePolicy)
        assertTrue(result.isLargeScreen)
    }

    @Test fun supportedSizeStillRequiresGuestDisplayAdapter() {
        val result = LiveViewPolicy.evaluate(
            apkSizeBytes = 20L * 1024L * 1024L,
            smallestScreenWidthDp = 411,
            guestDisplayAdapterAvailable = false
        )
        assertFalse(result.allowedByDevicePolicy)
        assertTrue(result.reason.contains("虚拟显示适配器"))
    }

    @Test fun mobileBoundaryIsInclusive() {
        val result = LiveViewPolicy.evaluate(
            apkSizeBytes = LiveViewPolicy.MOBILE_APK_SIZE_LIMIT_BYTES,
            smallestScreenWidthDp = 411,
            guestDisplayAdapterAvailable = true
        )
        assertTrue(result.allowedByDevicePolicy)
    }
}
