package com.wirexapp.baas.example

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger

/** The pasted bearer, the read-only session, the login route and the holdings chart. No network, no key of value. */
class TradeIdentityTest {

    private val keyOne = "0x" + "0".repeat(63) + "1"
    private val addressOne = "0x7E5F4552091A69125d5DfCb7b8C2659029395Bdf"

    /** An unsigned JWT with [payload] as its JSON. The example reads claims and never checks a signature. */
    private fun jwt(payload: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val out = StringBuilder()
        var index = 0
        while (index < bytes.size) {
            val chunk = (0 until 3).map { if (index + it < bytes.size) bytes[index + it].toInt() and 0xFF else 0 }
            val word = (chunk[0] shl 16) or (chunk[1] shl 8) or chunk[2]
            val chars = minOf(4, (bytes.size - index) * 8 / 6 + 1)
            for (position in 0 until chars) out.append(alphabet[(word shr (18 - position * 6)) and 0x3F])
            index += 3
        }
        return "eyJhbGciOiJub25lIn0.$out.c2ln"
    }

    @Test fun base64UrlDecodesAndRefusesWhatIsNotBase64Url() {
        assertArrayEquals("Hello".toByteArray(), BearerClaims.base64Url("SGVsbG8"))
        assertArrayEquals("Hello".toByteArray(), BearerClaims.base64Url("SGVsbG8="))
        assertNull(BearerClaims.base64Url("a"))
        assertNull(BearerClaims.base64Url("a+bc"))
    }

    @Test fun claimsGiveTheOwnerTheChainAndTheExpiry() {
        val claims = BearerClaims.of(
            jwt("""{"user_address":"$addressOne","user_account_address":"0x0000000000000000000000000000000000000002","chain_id":"8453","company_id":"c","exp":2000000000}"""),
        )!!
        assertEquals(addressOne, claims.owner)
        assertEquals("0x0000000000000000000000000000000000000002", claims.account)
        assertEquals("8453", claims.chainId)
        assertEquals(2_000_000_000L, claims.expiresAt)
        assertNull(BearerClaims.of("not-a-jwt"))
        assertNull(BearerClaims.of(jwt("""{"chain_id":"84 53"}"""))!!.chainId)
    }

    @Test fun aBearerWithNoKeyReadsOnlyAsItsOwnerOnItsChain() {
        val values = mapOf("bearer" to jwt("""{"user_address":"$addressOne","chain_id":8453}"""))
        val identity = TradeIdentity.from { values[it].orEmpty() }
        assertTrue(identity.readOnly)
        assertEquals(addressOne, identity.signer!!.address)
        assertEquals("8453", identity.chainId)
        try {
            runBlocking { identity.signer!!.signPersonal(ByteArray(32) { 1 }) }
            fail("a read-only session signed")
        } catch (expected: IllegalStateException) {
            assertEquals(TradeIdentity.READ_ONLY, expected.message)
        }
    }

    @Test fun theKeySignsAndTheTypedChainWins() {
        val values = mapOf(
            "ownerKey" to keyOne,
            "chainId" to "5042",
            "bearer" to jwt("""{"user_address":"0x0000000000000000000000000000000000000009","chain_id":"8453"}"""),
        )
        val identity = TradeIdentity.from { values[it].orEmpty() }
        assertFalse(identity.readOnly)
        assertEquals(addressOne, identity.signer!!.address)
        assertEquals("5042", identity.chainId)
        val summary = identity.summary().joinToString("\n")
        assertTrue(summary, summary.contains("signer_mismatch"))
        assertTrue(summary, summary.contains("the bearer is for chain 8453, not 5042"))
        assertNull(TradeIdentity.from { "" }.signer)
    }

    @Test fun theLoginRouteTakesTheTypedHostOnly() {
        assertEquals("https://api.example.com/api/v1/user/authorize", WalletLogin.loginUrl("https://api.example.com/"))
        for ((host, message) in listOf("" to "set the BaaS API URL on the Config screen", "http://api.example.com" to "the API host must be https")) {
            try {
                WalletLogin.loginUrl(host)
                fail("the host '$host' was taken")
            } catch (expected: LoginException) {
                assertEquals(message, expected.message)
            }
        }
    }

    @Test fun holdingsChartSortsByValueAndEndsWithTheCash() {
        // The SDK's valueCents is USD to the cent as decimal text.
        val bars = HoldingsChart.bars(listOf("AAPL" to "12.34", "ETH" to null, "TSLA" to "999.99"), "2500000", 6)
        assertEquals(listOf("TSLA", "AAPL", "ETH", "cash"), bars.map { it.name })
        assertEquals(listOf(BigInteger.valueOf(99999), BigInteger.valueOf(1234), null, BigInteger.valueOf(250)), bars.map { it.cents })
        assertEquals(BigInteger.valueOf(18272), HoldingsChart.cents("182.72"))
        assertEquals(BigInteger.valueOf(150), HoldingsChart.cents("1.5"))
        assertEquals(null, HoldingsChart.cents("1.234"))
        assertEquals(BigInteger.valueOf(250), bars.last().cents)
        assertEquals("12.34 USD", HoldingsChart.usd(BigInteger.valueOf(1234)))
        assertEquals("0.05 USD", HoldingsChart.usd(BigInteger.valueOf(5)))
        assertEquals("— USD", HoldingsChart.usd(null))
    }
}
