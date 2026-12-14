package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class TradeGuardsTest {

    private fun cents(value: Long) = BigInteger.valueOf(value)

    @Test fun aDecimalCommaReadsAsADotAndAnythingElseStaysAsTyped() {
        assertEquals("0.02", TradeGuards.typedAmount(" 0,02 "))
        assertEquals("1.5", TradeGuards.typedAmount("1,5"))
        assertEquals("0.02", TradeGuards.typedAmount("0.02"))
        assertEquals("1,000.5", TradeGuards.typedAmount("1,000.5"))
        assertEquals("1,0,0", TradeGuards.typedAmount("1,0,0"))
        assertEquals(cents(2), TradeGuards.usdTextCents(TradeGuards.typedAmount("0,02")))
        assertNull(TradeGuards.usdTextCents("0,02"))
        assertEquals("12345678…", TradeGuards.shortId("12345678-90ab-cdef-1234-567890abcdef"))
    }

    @Test fun buyWorthIsWhatItSpendsWithTheFee() {
        assertEquals(cents(1000), TradeGuards.worthCents(true, "9990000", 6, "1", 18, "10000"))
        assertEquals(cents(500), TradeGuards.worthCents(true, "5000000", 6, "1", 18, null))
    }

    @Test fun worthRoundsUp() {
        assertEquals(cents(1001), TradeGuards.worthCents(true, "10000001", 6, "1", 18, null))
    }

    @Test fun saleWorthIsTheUsdcItEstimates() {
        assertEquals(cents(750), TradeGuards.worthCents(false, "1", 18, "7500000", 6, null))
    }

    @Test fun unreadableWorthIsNull() {
        assertNull(TradeGuards.worthCents(true, "ten", 6, "1", 18, null))
        assertNull(TradeGuards.worthCents(true, "1", 6, "1", 18, "fee"))
        assertNull(TradeGuards.worthCents(false, "1", 18, "", 6, null))
    }

    @Test fun productionAllowsTenUsdAndRefusesMore() {
        assertNull(TradeGuards.refuseWorth("production", cents(1000)))
        assertEquals("refused: a production trade above 10 USD", TradeGuards.refuseWorth("production", cents(1001)))
    }

    @Test fun productionRefusesAnUnreadableWorth() {
        assertEquals("refused: the trade worth cannot be read", TradeGuards.refuseWorth("production", null))
    }

    @Test fun testHasNoCap() {
        assertNull(TradeGuards.refuseWorth("test", cents(1_000_000)))
        assertNull(TradeGuards.refuseWorth("test", null))
    }

    @Test fun usdText() {
        assertEquals(cents(1000), TradeGuards.usdTextCents(" 10 "))
        assertEquals(cents(1000), TradeGuards.usdTextCents("10.00"))
        assertEquals(cents(1001), TradeGuards.usdTextCents("10.001"))
        assertEquals(cents(250), TradeGuards.usdTextCents("2.5"))
        assertNull(TradeGuards.usdTextCents("0"))
        assertNull(TradeGuards.usdTextCents("-1"))
        assertNull(TradeGuards.usdTextCents("1e3"))
        assertNotNull(TradeGuards.refuseWorth("production", TradeGuards.usdTextCents("10.01")))
    }

    private val usdc = TradeGuards.BalanceRow("0x00000000000000000000000000000000000000aa", "USDC", 6)
    private val wusd = TradeGuards.BalanceRow("0x00000000000000000000000000000000000000bb", "WUSD", 18)
    private val weur = TradeGuards.BalanceRow("0x00000000000000000000000000000000000000cc", "WEUR", 6)

    @Test fun sendCapAtFaceValue() {
        assertNull(TradeGuards.refuseSend("production", "USDC", cents(1000)))
        assertEquals("refused: a production send above 10 USD", TradeGuards.refuseSend("production", "usdc", cents(1001)))
        assertNull(TradeGuards.refuseSend("production", "WUSD", cents(1000)))
        assertNotNull(TradeGuards.refuseSend("production", "USDT", cents(1001)))
    }

    @Test fun sendCapOnEuroAtOneTwentyFive() {
        assertNull(TradeGuards.refuseSend("production", "EURC", cents(800)))
        assertEquals("refused: a production send above 10 USD", TradeGuards.refuseSend("production", "WEUR", cents(801)))
    }

    @Test fun sendCapRefusesOtherTokensAndUnreadableWorth() {
        assertEquals(
            "refused: on production only USDC, USDT, WUSD, EURC and WEUR can be sent",
            TradeGuards.refuseSend("production", "ETH", cents(1)),
        )
        assertEquals("refused: on production only USDC, USDT, WUSD, EURC and WEUR can be sent", TradeGuards.refuseSend("production", "", cents(1)))
        assertEquals("refused: the send worth cannot be read", TradeGuards.refuseSend("production", "USDC", null))
        assertNull(TradeGuards.refuseSend("test", "ETH", null))
    }

    @Test fun unitsCentsRoundsUp() {
        assertEquals(cents(1000), TradeGuards.unitsCents("10000000", 6))
        assertEquals(cents(1), TradeGuards.unitsCents("1", 6))
        assertNull(TradeGuards.unitsCents("x", 6))
        assertNull(TradeGuards.unitsCents("1", null))
    }

    @Test fun leavesIsTheUnwrapWhenTheQuoteUnwraps() {
        val leaves = TradeGuards.sendLeaves(wusd.token.uppercase().replace("0X", "0x"), "10050000000000000000", usdc.token, "10050000", listOf(usdc, wusd))
        assertEquals("WUSD", leaves.symbol)
        assertEquals(cents(1005), leaves.cents)
        assertNotNull(TradeGuards.refuseSend("production", leaves.symbol, leaves.cents))
    }

    @Test fun leavesIsThePayTokenOtherwise() {
        val leaves = TradeGuards.sendLeaves(null, null, weur.token, "8000000", listOf(usdc, weur))
        assertEquals(TradeGuards.Leaves("WEUR", cents(800)), leaves)
    }

    @Test fun aPayingTokenWithNoRowIsRefused() {
        val leaves = TradeGuards.sendLeaves(wusd.token, "1", usdc.token, "1", listOf(usdc))
        assertEquals(TradeGuards.Leaves("", null), leaves)
        assertNotNull(TradeGuards.refuseSend("production", leaves.symbol, leaves.cents))
    }

    private val base = "8453"
    private val arc = "5042002"

    private fun buy(amountIn: String, transferFee: String? = null) = TradeGuards.Terms(true, amountIn, 6, "1", 18, transferFee)
    private fun sell(estimatedAmountOut: String) = TradeGuards.Terms(false, "5000000000000000000", 18, estimatedAmountOut, 6, null)

    @Test fun onArcABuyCountsCirclesLargestFeeNotTheQuotesEstimate() {
        // The SDK reads the fee again at funding, up to 5 USDC: a 5.00 USD buy can spend 10.00 USD.
        assertEquals(cents(1000), TradeGuards.ceilingCents(buy("5000000", "10000"), arc, fundingAhead = true))
        assertNull(TradeGuards.refuseTrade("production", arc, buy("5000000", "10000")))
        val refusal = TradeGuards.refuseTrade("production", arc, buy("5000001", "10000"))
        assertTrue(refusal.orEmpty(), refusal.orEmpty().contains("largest fee"))
        // On Base the funding is a plain transfer: the quote's terms count, fee included.
        assertNull(TradeGuards.refuseTrade("production", base, buy("9990000", "10000")))
        assertNotNull(TradeGuards.refuseTrade("production", base, buy("9990000", "20000")))
        // A sale pays no funding fee.
        assertNull(TradeGuards.refuseTrade("production", arc, sell("10000000")))
        assertNull(TradeGuards.refuseTrade("test", arc, buy("900000000")))
    }

    @Test fun aTypedArcBuyReservesTheFeeBeforeTheQuote() {
        assertNull(TradeGuards.refuseTypedBuy("production", arc, cents(500)))
        assertNotNull(TradeGuards.refuseTypedBuy("production", arc, cents(501)))
        assertNull(TradeGuards.refuseTypedBuy("production", base, cents(1000)))
        assertNotNull(TradeGuards.refuseTypedBuy("production", arc, null))
    }

    @Test fun theChainReadsAsANumberAsTheSdkReadsIt() {
        assertNull(TradeGuards.refuseTrade("production", "08453", buy("10000000")))
        assertNull(TradeGuards.refuseTypedBuy("production", " 8453 ", cents(1000)))
        assertTrue(TradeGuards.onArc("not a number"))
    }

    @Test fun resumeReservesTheFeeWhileAnArcFundingIsAheadWithOrWithoutTheHeldQuote() {
        assertNull(TradeGuards.refuseResume("production", buy("5000000"), "fundRequest", buy("5000000", "20000"), arc))
        assertNotNull(TradeGuards.refuseResume("production", buy("5000001"), "fundRequest", buy("5000001", "20000"), arc))
        assertNull(TradeGuards.refuseResume("production", buy("5000000"), "store", null, arc))
        assertNotNull(TradeGuards.refuseResume("production", buy("9990000"), "fundExecute", null, arc))
    }

    @Test fun resumeChecksTheHeldQuoteOfTheOrderOnBaseTransferFeeIncluded() {
        assertNotNull(TradeGuards.refuseResume("production", buy("9990000"), "fundRequest", buy("9990000", "20000"), base))
        assertNull(TradeGuards.refuseResume("production", buy("9000000"), "fundRequest", buy("9000000", "20000"), base))
    }

    @Test fun aBaseBuyOrABuyPastItsFundingResumesOnItsOwnTerms() {
        assertNull(TradeGuards.refuseResume("production", buy("9990000"), "fundRequest", null, base))
        assertNull(TradeGuards.refuseResume("production", buy("9990000"), "awaitOrder", null, arc))
        assertNotNull(TradeGuards.refuseResume("production", buy("10010000"), "awaitOrder", null, arc))
        assertNull(TradeGuards.refuseResume("test", buy("99990000"), "fundRequest", null, arc))
    }
}
