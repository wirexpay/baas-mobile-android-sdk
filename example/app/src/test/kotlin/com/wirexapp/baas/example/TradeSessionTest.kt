package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TradeSessionTest {

    @Test fun theKeyChangesWithTheCompanyTheHostAndTheBearer() {
        val identity = TradeIdentity(signer = null, readOnly = false, chainId = "8453", claims = null, bearerPasted = false)
        val base = WalletLogin.Snapshot("production", "", "", "company-a", "8453", "https://api.example.invalid")
        val key = TradeSession.keyOf("production", identity, null, base)
        assertEquals(key, TradeSession.keyOf("production", identity, null, base.copy()))
        listOf(
            base.copy(companyId = "company-b"),
            base.copy(baasApiUrl = "https://other.example.invalid"),
            base.copy(bearer = "fake-bearer"),
        ).forEach { assertNotEquals(key, TradeSession.keyOf("production", identity, null, it)) }
        assertFalse(TradeSession.keyOf("production", identity, null, base.copy(bearer = "fake-bearer")).joinToString().contains("fake-bearer"))
    }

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
