package dev.webforge.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveUrlUtilsTest {
    @Test fun sameOriginKeepsFullPageReferer() {
        assertEquals(
            "https://example.com/private/page?token=abc",
            ArchiveUrlUtils.archiveReferer(
                "https://example.com/private/page?token=abc#section",
                "https://example.com/assets/app.js"
            )
        )
    }

    @Test fun crossOriginSendsOnlyOrigin() {
        assertEquals(
            "https://example.com/",
            ArchiveUrlUtils.archiveReferer(
                "https://example.com/private/page?token=abc",
                "https://cdn.example.net/app.js"
            )
        )
    }

    @Test fun httpsToHttpDowngradeOmitsReferer() {
        assertNull(
            ArchiveUrlUtils.archiveReferer(
                "https://example.com/private/page?token=abc",
                "http://legacy.example.net/app.js"
            )
        )
    }

    @Test fun nonDefaultPortIsPartOfOrigin() {
        assertEquals(
            "https://example.com:8443/",
            ArchiveUrlUtils.archiveReferer(
                "https://example.com:8443/private/page",
                "https://cdn.example.net/app.js"
            )
        )
    }
}
