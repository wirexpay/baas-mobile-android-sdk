package com.wirexapp.baas.example

import java.math.BigInteger

/** The example's own money guard: on `production` it refuses a trade worth more than 10 USD. Worth is in cents,
 *  rounded up, so a value a fraction above the limit is refused too. */
object TradeGuards {

    val PRODUCTION_LIMIT_CENTS: BigInteger = BigInteger.valueOf(1000)

    private val HUNDRED = BigInteger.valueOf(100)
    private val DIGITS = Regex("^[0-9]+$")
    private val USD_TEXT = Regex("^([0-9]+)(?:\\.([0-9]+))?$")

    /** A buy is worth the USDC it spends with Circle's fee; a sale, the USDC it estimates. Null when unreadable. */
    fun worthCents(
        isBuy: Boolean,
        amountIn: String,
        tokenInDecimals: Int,
        estimatedAmountOut: String,
        tokenOutDecimals: Int,
        transferFee: String?,
    ): BigInteger? {
        if (isBuy) {
            val spent = units(amountIn) ?: return null
            val fee = if (transferFee == null) BigInteger.ZERO else units(transferFee) ?: return null
            return ceilCents(spent + fee, tokenInDecimals)
        }
        return ceilCents(units(estimatedAmountOut) ?: return null, tokenOutDecimals)
    }

    /** The typed amount as the SDK and the caps read it: trimmed, and with a decimal comma read as a dot. A keyboard on a
     *  comma locale (fr, de, uk) types `0,02`; the SDK takes only `0.02`. Text with a dot, or with more than one comma,
     *  stays as typed and is refused as before. */
    fun typedAmount(text: String): String {
        val trimmed = text.trim()
        return if ('.' !in trimmed && trimmed.count { it == ',' } == 1) trimmed.replace(',', '.') else trimmed
    }

    /** An id's first 8 characters, for a log line. */
    fun shortId(id: String): String = if (id.length > 8) id.take(8) + "…" else id

    /** A buy's USD amount text in cents, rounded up. Null when it is not a positive decimal. */
    fun usdTextCents(text: String): BigInteger? {
        val match = USD_TEXT.matchEntire(text.trim()) ?: return null
        val fraction = match.groupValues[2]
        val cents = BigInteger(match.groupValues[1]) * HUNDRED + BigInteger((fraction + "00").substring(0, 2))
        val rest = if (fraction.length > 2 && fraction.substring(2).any { it in '1'..'9' }) BigInteger.ONE else BigInteger.ZERO
        return (cents + rest).takeIf { it.signum() > 0 }
    }

    /** Why the example refuses a trade of this worth, or null when it may run. */
    fun refuseWorth(environment: String, cents: BigInteger?): String? {
        // SECURITY: an unreadable worth on production is refused, never let through.
        if (environment != "production") return null
        if (cents == null) return "refused: the trade worth cannot be read"
        if (cents > PRODUCTION_LIMIT_CENTS) return "refused: a production trade above 10 USD"
        return null
    }

    /** The largest fee the SDK lets an Arc buy's funding pay: it refuses a burn whose Circle fee is over 5 USDC. The SDK
     *  reads that fee again when it funds the buy, so the quote's `transferFee` is an estimate and bounds nothing. */
    val MAX_FUNDING_FEE_UNITS: BigInteger = BigInteger.valueOf(5_000_000)
    private const val USDC_DECIMALS = 6

    /** The steps of an open buy before its funding: the funding still takes `amountIn` and, on Arc, Circle's fee. */
    private val BEFORE_FUNDING = setOf("store", "submit", "fundRequest", "fundExecute")

    /** Base, where a buy's funding is a plain transfer with no fee. */
    private const val BASE_CHAIN_ID = 8453L

    /** The SDK reads the chain as a number, so `08453` is Base to it: the cap reads it the same way. A chain that is not
     *  a number counts as Arc, which reserves the fee. */
    fun onArc(chainId: String): Boolean = chainId.trim().toLongOrNull() != BASE_CHAIN_ID

    private val feeReserveCents: BigInteger get() = ceilCents(MAX_FUNDING_FEE_UNITS, USDC_DECIMALS) ?: BigInteger.ZERO

    /** A quote's or an open order's terms as the cap reads them. An open order has no transfer fee. */
    data class Terms(
        val isBuy: Boolean,
        val amountIn: String,
        val tokenInDecimals: Int,
        val estimatedAmountOut: String,
        val tokenOutDecimals: Int,
        val transferFee: String?,
    )

    /** [worthCents] of a quote's or an order's terms. */
    fun worthCents(terms: Terms): BigInteger? =
        worthCents(terms.isBuy, terms.amountIn, terms.tokenInDecimals, terms.estimatedAmountOut, terms.tokenOutDecimals, terms.transferFee)

    /** The most a trade can spend, in cents: a sale's estimate; a buy's amount, plus, while its funding on Arc is still
     *  ahead, the largest fee the SDK accepts instead of the quote's estimate. Null when unreadable. */
    fun ceilingCents(terms: Terms, chainId: String, fundingAhead: Boolean): BigInteger? {
        if (!terms.isBuy || !fundingAhead || !onArc(chainId)) return worthCents(terms)
        val spent = ceilCents(units(terms.amountIn) ?: return null, terms.tokenInDecimals) ?: return null
        return spent + feeReserveCents
    }

    private fun refuseCeiling(environment: String, terms: Terms, chainId: String, fundingAhead: Boolean): String? {
        if (environment != "production") return null
        val cents = ceilingCents(terms, chainId, fundingAhead) ?: return "refused: the trade worth cannot be read"
        if (cents <= PRODUCTION_LIMIT_CENTS) return null
        return if (terms.isBuy && fundingAhead && onArc(chainId)) {
            "refused: a production Arc buy above 10 USD with Circle's largest fee of 5 USDC"
        } else {
            "refused: a production trade above 10 USD"
        }
    }

    /** At the quote and again at Execute: the funding of a new order is always ahead. */
    fun refuseTrade(environment: String, chainId: String, terms: Terms): String? =
        refuseCeiling(environment, terms, chainId, fundingAhead = true)

    /** Before the quote: a typed buy amount in [cents], with Circle's largest fee reserved on Arc. */
    fun refuseTypedBuy(environment: String, chainId: String, cents: BigInteger?): String? {
        if (environment != "production") return null
        if (cents == null || !onArc(chainId)) return refuseWorth(environment, cents)
        return if (cents + feeReserveCents > PRODUCTION_LIMIT_CENTS) {
            "refused: a production Arc buy above 10 USD with Circle's largest fee of 5 USDC"
        } else {
            null
        }
    }

    /**
     * Before Resume. An open order carries no transfer fee, so the quote that made the order ([held]), when this run
     * holds it, gives the terms. A buy whose funding is still ahead on Arc reserves Circle's largest fee either way; one
     * past its funding paid the fee already.
     */
    fun refuseResume(environment: String, order: Terms, nextStep: String?, held: Terms?, chainId: String): String? {
        val fundingAhead = order.isBuy && nextStep != null && nextStep in BEFORE_FUNDING
        return refuseCeiling(environment, held ?: order, chainId, fundingAhead)
    }

    /** USD value per unit of each token a production send may move: EUR overstated, so the cap caps at 8. */
    private val SEND_RATES: Map<String, Pair<BigInteger, BigInteger>> = mapOf(
        "USDC" to (BigInteger.ONE to BigInteger.ONE),
        "USDT" to (BigInteger.ONE to BigInteger.ONE),
        "WUSD" to (BigInteger.ONE to BigInteger.ONE),
        "EURC" to (BigInteger.valueOf(5) to BigInteger.valueOf(4)),
        "WEUR" to (BigInteger.valueOf(5) to BigInteger.valueOf(4)),
    )

    /** One balance row as the cap reads it: the token's address, symbol and decimals. */
    data class BalanceRow(val token: String, val symbol: String, val decimals: Int)

    /** What leaves, as a symbol and its cents, or no cents when it cannot be read. */
    data class Leaves(val symbol: String, val cents: BigInteger?)

    /** Base units in cents of the token, rounded up. Null when unreadable. */
    fun unitsCents(units: String?, decimals: Int?): BigInteger? {
        if (decimals == null) return null
        return ceilCents(units(units) ?: return null, decimals)
    }

    /** Why the example refuses a send of [cents] of [symbol], or null when it may run. */
    fun refuseSend(environment: String, symbol: String, cents: BigInteger?): String? {
        if (environment != "production") return null
        // SECURITY: on production only the listed stablecoins count toward the cap; any other token is refused.
        val (num, den) = SEND_RATES[symbol.trim().uppercase()] ?: return "refused: on production only USDC, USDT, WUSD, EURC and WEUR can be sent"
        if (cents == null) return "refused: the send worth cannot be read"
        if ((cents * num + den - BigInteger.ONE) / den > PRODUCTION_LIMIT_CENTS) return "refused: a production send above 10 USD"
        return null
    }

    /** What leaves on every rail: the unwrapped token when the quote unwraps, else [payUnits] of [payToken]. */
    fun sendLeaves(unwrapToken: String?, unwrapUnits: String?, payToken: String, payUnits: String, rows: List<BalanceRow>): Leaves {
        val token = if (unwrapToken != null) unwrapToken else payToken
        val units = if (unwrapToken != null) unwrapUnits else payUnits
        val row = rows.firstOrNull { it.token.equals(token, ignoreCase = true) }
        // SECURITY: a paying token with no balance row is refused, as its symbol and decimals cannot be read.
        return Leaves(row?.symbol.orEmpty(), row?.let { unitsCents(units, it.decimals) })
    }

    private fun units(value: String?): BigInteger? = value?.takeIf { DIGITS.matches(it) }?.let(::BigInteger)

    private fun ceilCents(units: BigInteger, decimals: Int): BigInteger? {
        if (decimals < 0) return null
        val scale = BigInteger.TEN.pow(decimals)
        return (units * HUNDRED + scale - BigInteger.ONE) / scale
    }
}
