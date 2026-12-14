package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TradeSessionTest {

    @Test fun theKeyTellsTwoBearersApartWithoutHoldingEither() {
        val first = TradeSession.fingerprint("fake-bearer-a")
        val second = TradeSession.fingerprint("fake-bearer-b")
        assertNotEquals(first, second)
        assertEquals(16, first.length)
        assertFalse(first.contains("fake"))
        assertEquals(first, TradeSession.fingerprint("fake-bearer-a"))
        assertEquals("", TradeSession.fingerprint(""))
    }
}
