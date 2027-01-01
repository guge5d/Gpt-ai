package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class PageCapabilityAnalyzerTest {
    @Test fun distinguishesObservedCapabilitiesFromEmptySnapshot() {
        val empty = PageCapabilityAnalyzer.analyze("", "https://example.com")
        assertFalse(empty.snapshotAvailable)
        assertEquals("无快照，无法判断", empty.toJson().optString("reviewLevel"))

        val html = """
            <html><head>
              <script>eval("x")</script>
              <link rel="stylesheet" href="https://cdn.example.net/site.css">
            </head><body>
              <form><input type="password"></form>
              <iframe src="https://frame.example.org/embed"></iframe>
              <script>new WebSocket("wss://socket.example.net")</script>
            </body></html>
        """.trimIndent()
        val report = PageCapabilityAnalyzer.analyze(html, "https://example.com")
        assertTrue(report.snapshotAvailable)
        assertTrue(report.usesEvalLikeCode)
        assertTrue(report.usesWebSocket)
        assertEquals(1, report.passwordFields)
        assertEquals(1, report.forms)
        assertEquals(1, report.frames)
        assertTrue(report.thirdPartyHosts.size >= 2)
        assertEquals("重点检查", report.toJson().optString("reviewLevel"))
    }

    @Test fun treatsDefaultPortsAsSameOrigin() {
        val html = """<script src="https://example.com:443/app.js"></script>"""
        val report = PageCapabilityAnalyzer.analyze(html, "https://example.com")
        assertTrue(report.thirdPartyHosts.isEmpty())
    }
    @Test fun countsScriptOpeningTagsWithoutCapturingLargeBodies() {
        val html = """<script src="https://cdn.example.net/app.js"></script><script>""" + "x".repeat(200_000)
        val report = PageCapabilityAnalyzer.analyze(html, "https://example.com")
        assertEquals(1, report.externalScripts)
        assertEquals(1, report.inlineScripts)
        assertEquals(html.length, report.scannedCharacters)
    }

    @Test fun usesInheritedOriginForAboutBlankPopupDocuments() {
        val report = PageCapabilityAnalyzer.analyze(
            """<script src="https://example.com/app.js"></script>""",
            "about:blank",
            "https://example.com"
        )
        assertEquals(1, report.externalScripts)
        assertTrue(report.thirdPartyHosts.isEmpty())
    }

    @Test fun canonicalizesUnicodeHostsWhenFindingThirdPartyResources() {
        val report = PageCapabilityAnalyzer.analyze(
            """<script src="https://例子.测试/app.js"></script>""",
            "https://xn--fsqu00a.xn--0zwm56d"
        )
        assertTrue(report.thirdPartyHosts.isEmpty())
    }

}
