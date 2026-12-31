package dev.apkworkbench.runtime.collectors

import android.app.usage.UsageEvents
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageStatsCollectorContractTest {
    @Test fun mapsModernActivityVisibilityEvents() {
        assertEquals("activity_resumed_observed", UsageStatsUsageCollector.actionForType(UsageEvents.Event.ACTIVITY_RESUMED, Build.VERSION_CODES.Q))
        assertEquals("activity_paused_observed", UsageStatsUsageCollector.actionForType(UsageEvents.Event.ACTIVITY_PAUSED, Build.VERSION_CODES.Q))
    }

    @Test fun mapsLegacyForegroundBackgroundEvents() {
        assertEquals("activity_foreground_observed", UsageStatsUsageCollector.actionForType(UsageEvents.Event.MOVE_TO_FOREGROUND, Build.VERSION_CODES.O))
        assertEquals("activity_background_observed", UsageStatsUsageCollector.actionForType(UsageEvents.Event.MOVE_TO_BACKGROUND, Build.VERSION_CODES.O))
    }

    @Test fun ignoresUnrelatedUsageEvents() {
        assertNull(UsageStatsUsageCollector.actionForType(UsageEvents.Event.USER_INTERACTION, Build.VERSION_CODES.R))
    }
}
