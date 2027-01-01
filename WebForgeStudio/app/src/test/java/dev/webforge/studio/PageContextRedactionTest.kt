package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class PageContextRedactionTest {
    @Test fun removesFormAndSensitiveMetaValuesFromHtmlSnapshots() {
        val html = """
            <input type="text" value="visible-secret">
            <input type="password" value="password-secret">
            <textarea>private-note</textarea>
            <meta name="csrf-token" content="csrf-secret">
        """.trimIndent()
        val safe = PageContextBuilder.redactHtmlSnapshot(html)
        assertFalse(safe.contains("visible-secret"))
        assertFalse(safe.contains("password-secret"))
        assertFalse(safe.contains("private-note"))
        assertFalse(safe.contains("csrf-secret"))
        assertTrue(safe.contains("[PASSWORD INPUT REDACTED]"))
        assertTrue(safe.contains("[SENSITIVE META REDACTED]"))
    }

    @Test fun redactsAuthorizationCookiesAndTokenAssignments() {
        val safe = PageContextBuilder.redact(
            "Authorization: Bearer abc123\nCookie: sid=private\naccess_token=secret-value\nemail=person@example.com\nuser_id=12345"
        )
        assertFalse(safe.contains("abc123"))
        assertFalse(safe.contains("sid=private"))
        assertFalse(safe.contains("secret-value"))
        assertFalse(safe.contains("person@example.com"))
        assertFalse(safe.contains("12345"))
        assertTrue(safe.contains("[REDACTED]"))
    }
}
