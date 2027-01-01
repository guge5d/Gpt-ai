package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class SiteOriginTest {
    @Test fun normalizesSchemeHostAndDefaultPorts() {
        assertEquals("https://example.com", SiteOrigin.fromUrl("HTTPS://Example.COM:443/path?q=1"))
        assertEquals("http://example.com", SiteOrigin.fromUrl("http://Example.com:80/"))
    }

    @Test fun preservesNonDefaultPorts() {
        assertEquals("https://example.com:8443", SiteOrigin.fromUrl("https://example.com:8443/path"))
    }

    @Test fun rejectsNonHttpSchemesAndRelativeUrls() {
        assertNull(SiteOrigin.fromUrl("file:///tmp/page.html"))
        assertNull(SiteOrigin.fromUrl("data:text/html,hello"))
        assertNull(SiteOrigin.fromUrl("javascript:alert(1)"))
        assertNull(SiteOrigin.fromUrl("/relative/path"))
        assertNull(SiteOrigin.fromUrl(null))
    }

    @Test fun supportsIpv6Origins() {
        assertEquals("http://[::1]:8080", SiteOrigin.fromUrl("http://[::1]:8080/path"))
    }
}
