package dev.webforge.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleOAuthUrlPolicyTest {
    @Test fun acceptsGoogleAuthorizationHosts() {
        assertTrue(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://accounts.google.com/o/oauth2/v2/auth?client_id=test"))
        assertTrue(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://accounts.google.com/ServiceLogin"))
        assertTrue(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://consent.google.com/m?continue=https%3A%2F%2Fexample.com"))
        assertTrue(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://ACCOUNTS.GOOGLE.COM./signin/oauth"))
    }

    @Test fun rejectsLookalikeOrNonAuthorizationHosts() {
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://accounts.google.com.evil.example/login"))
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://evilaccounts.google.com/login"))
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://google.com/search?q=hello"))
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("http://accounts.google.com/o/oauth2/auth"))
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("https://user@accounts.google.com/o/oauth2/auth"))
        assertFalse(GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl("not a url"))
    }
}
