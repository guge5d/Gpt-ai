package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class SitePolicyTest {
    @Test fun defaultsAreRestrictiveForRiskyCapabilities() {
        val policy = SitePolicy()
        assertFalse(policy.popupsEnabled)
        assertFalse(policy.thirdPartyCookiesEnabled)
        assertTrue(policy.mediaPlaybackRequiresUserGesture)
        assertTrue(policy.javaScriptEnabled)
        assertTrue(policy.cssEnabled)
    }

    @Test fun everySiteToggleSurvivesJsonRoundTrip() {
        val expected = SitePolicy(
            javaScriptEnabled = false,
            cssEnabled = false,
            imagesEnabled = false,
            thirdPartyResourcesEnabled = false,
            popupsEnabled = true,
            domStorageEnabled = false,
            thirdPartyCookiesEnabled = true,
            mediaPlaybackRequiresUserGesture = false
        )
        assertEquals(expected, SitePolicy.fromJson(expected.toJson()))
    }

    @Test fun olderStoredPoliciesReceiveSafeDefaultsForNewFields() {
        val legacy = JSONObject().put("javascript", false).put("popups", true)
        val policy = SitePolicy.fromJson(legacy)
        assertFalse(policy.javaScriptEnabled)
        assertTrue(policy.popupsEnabled)
        assertFalse(policy.thirdPartyCookiesEnabled)
        assertTrue(policy.mediaPlaybackRequiresUserGesture)
        assertTrue(policy.cssEnabled)
    }
}
