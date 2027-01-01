package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class SiteOriginTest {
    @Test fun normalizesSchemeHostAndDefaultPorts() {
        assertEquals("https://example.com", SiteOrigin.normalize("HTTPS", "Example.COM", 443))
        assertEquals("http://example.com", SiteOrigin.normalize("http", "Example.com", 80))
        assertEquals("https://example.com", SiteOrigin.normalize("https", "example.com", -1))
    }

    @Test fun preservesNonDefaultPorts() {
        assertEquals("https://example.com:8443", SiteOrigin.normalize("https", "example.com", 8443))
    }

    @Test fun rejectsNonHttpSchemesAndMissingHosts() {
        assertNull(SiteOrigin.normalize("file", "localhost", -1))
        assertNull(SiteOrigin.normalize("data", "localhost", -1))
        assertNull(SiteOrigin.normalize("javascript", "localhost", -1))
        assertNull(SiteOrigin.normalize("https", null, -1))
        assertNull(SiteOrigin.normalize(null, "example.com", -1))
    }

    @Test fun supportsIpv6OriginsWithoutDoubleBracketing() {
        assertEquals("http://[::1]:8080", SiteOrigin.normalize("http", "::1", 8080))
        assertEquals("http://[::1]:8080", SiteOrigin.normalize("http", "[::1]", 8080))
    }
    @Test fun canonicalizesInternationalizedDomainNames() {
        assertEquals(
            "https://xn--fsqu00a.xn--0zwm56d",
            SiteOrigin.normalize("https", "例子.测试", -1)
        )
    }

}
