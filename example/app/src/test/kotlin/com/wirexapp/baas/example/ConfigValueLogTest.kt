package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the diagnostic log shows of a Config value: never a secret or personal data. No Android API runs here. */
class ConfigValueLogTest {

    @Test fun aCheckoutTokenAnEmailAndACardholderNameShowByLengthOnly() {
        assertEquals("<16 chars>", ConfigValueLog.shown("checkoutToken", "fake-short-token"))
        assertEquals("<16 chars>", ConfigValueLog.shown("email", "user@example.com"))
        assertEquals("<11 chars>", ConfigValueLog.shown("cardholderName", "Test Holder"))
    }

    @Test fun aThreeDsUrlShowsItsOriginOnly() {
        val shown = ConfigValueLog.shown("threeDsUrl", "https://3ds.example.invalid/challenge/abc?session=fake-session#frag")
        assertTrue(shown, shown.startsWith("https://3ds.example.invalid"))
        assertFalse(shown, shown.contains("fake-session"))
        assertFalse(shown, shown.contains("challenge"))
    }
}
