package com.wirexapp.baas.example

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.wirexapp.baas.trade.WirexTradeAccount
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * The investment account as bars of USD value: each holding, largest first, then the cash. It draws `account()` and
 * nothing else, as a partner's app can.
 */
internal object HoldingsChart {

    data class Bar(val name: String, /** The value in cents, or null when the SDK gives none. */ val cents: BigInteger?)

    private val DIGITS = Regex("^[0-9]+$")
    private const val FILL = 0xFF57C9F9.toInt()
    private const val TRACK = 0x3357C9F9

    private val USD_TEXT = Regex("^[0-9]+(\\.[0-9]{1,2})?$")

    /** A holding's `valueCents` as cents. The SDK gives the USD value to the cent as decimal text, "182.72", whatever
     *  the name says; anything else is null. */
    fun cents(usd: String?): BigInteger? = usd?.takeIf(USD_TEXT::matches)?.let { BigDecimal(it).movePointRight(2).toBigInteger() }

    /** The bars of an account. A holding without a value goes after those with one. */
    fun bars(holdings: List<Pair<String, String?>>, cashUnits: String?, cashDecimals: Int): List<Bar> {
        val held = holdings
            .map { (symbol, value) -> Bar(symbol, cents(value)) }
            .sortedByDescending { it.cents ?: BigInteger.valueOf(-1) }
        val cash = cashUnits?.takeIf { DIGITS.matches(it) && cashDecimals >= 0 }?.let {
            BigDecimal(BigInteger(it), cashDecimals).movePointRight(2).setScale(0, RoundingMode.DOWN).toBigInteger()
        }
        return held + Bar("cash", cash)
    }

    /**
     * What the chart says when it has no bar to draw, or null when it has one. A holding with no USD value from the SDK
     * draws no bar, so "no holdings" would be wrong while the account holds a stock.
     */
    fun note(bars: List<Bar>): String? {
        if (bars.any { (it.cents?.signum() ?: 0) > 0 }) return null
        val held = bars.count { it.name != "cash" }
        if (held == 0) return "no holdings and no cash yet"
        return if (held == 1) "no USD value for the holding: the SDK gives none for it"
        else "no USD value for the $held holdings: the SDK gives none for them"
    }

    fun bars(account: WirexTradeAccount): List<Bar> =
        bars(account.holdings.map { it.symbol to it.valueCents }, account.cash?.units, account.cash?.decimals ?: 0)

    /** Cents as `12.34 USD`, or a dash. */
    fun usd(cents: BigInteger?): String = cents?.let { "${BigDecimal(it, 2).toPlainString()} USD" } ?: "— USD"

    /** Replaces what [into] shows with the bars of [account]. */
    fun render(into: LinearLayout, account: WirexTradeAccount?) {
        into.removeAllViews()
        account ?: return
        val context = into.context
        val bars = bars(account)
        val largest = bars.mapNotNull { it.cents }.maxOrNull()?.takeIf { it.signum() > 0 }
        note(bars)?.let {
            into.addView(Ui.caption(context, it))
            return
        }
        largest ?: return
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        for (bar in bars) {
            val fraction = bar.cents?.toBigDecimal()?.divide(largest.toBigDecimal(), 4, RoundingMode.DOWN)?.toFloat() ?: 0f
            val value = usd(bar.cents)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
                contentDescription = "${bar.name} $value"
            }
            row.addView(Ui.mono(context).apply { text = bar.name }, LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
            val track = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(TRACK)
            }
            track.addView(View(context).apply { setBackgroundColor(FILL) }, LinearLayout.LayoutParams(0, dp(10), fraction.coerceIn(0f, 1f)))
            track.addView(View(context), LinearLayout.LayoutParams(0, dp(10), 1f - fraction.coerceIn(0f, 1f)))
            row.addView(track, LinearLayout.LayoutParams(0, dp(10), 1f))
            row.addView(
                Ui.mono(context).apply { text = value; gravity = Gravity.END },
                LinearLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            into.addView(row, Ui.matchWidth())
        }
    }
}
