package com.wirexapp.baas.example

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.wirexapp.baas.cards.core.WirexEnvironment
import com.wirexapp.baas.trade.WirexTrade
import com.wirexapp.baas.trade.WirexTradeAccount
import com.wirexapp.baas.trade.WirexTradeCatalogItem
import com.wirexapp.baas.trade.WirexTradeMarket
import com.wirexapp.baas.trade.WirexTradeOpenOrder
import com.wirexapp.baas.trade.WirexTradeOrder
import com.wirexapp.baas.trade.WirexTradeQuote
import com.wirexapp.baas.trade.WirexTradeSide
import com.wirexapp.baas.trade.WirexTradeStepEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * The Trade screen: a stock or coin trade end to end, with the panels, buttons and wording of every platform's example.
 * It trades against a real environment; on `production` it refuses a trade worth more than 10 USD. With a pasted
 * bearer and no key it reads only.
 */
class TradeScreen(private val activity: AppCompatActivity) {

    private val session = TradeSession()
    private var busy: String? = null

    private var market = WirexTradeMarket.STOCK
    private var side = WirexTradeSide.BUY
    private var account: WirexTradeAccount? = null
    private var catalog: List<WirexTradeCatalogItem>? = null
    /** The catalog's numbers from the BaaS API (rates, tokens, the markets route), by upper-case symbol. Not an SDK call. */
    private var prices: Map<String, MarketData.Price>? = null
    /** The market the catalog's filter shows. */
    private var catalogMarket = WirexTradeMarket.STOCK
    /** The symbol whose chart, or chart line, sits under its row. */
    private var chartFor: String? = null
    private var quote: WirexTradeQuote? = null
    private val steps = mutableListOf<WirexTradeStepEvent>()
    private var order: WirexTradeOrder? = null
    private var openOrders: List<WirexTradeOpenOrder>? = null

    /** The open orders' own state: they read while another call runs, one read at a time. */
    private val ordersRefresh = OpenOrdersRefresh()
    /** Moves on each new trade, so a call or a read that started before it shows nothing. */
    private var epoch = 0
    /** Every quote this run made, in memory only, so Resume finds the quote of its own order: its transfer fee, and
     *  the terms the SDK carries the order on with. */
    private val madeQuotes = mutableListOf<WirexTradeQuote>()
    /** Execute or Resume runs: the list reads on its timer even before it shows the order. */
    private var trading = false

    private val banner = TextView(activity).apply { textSize = 12f; setTypeface(null, Typeface.BOLD) }
    private val status = Ui.mono(activity)
    private val problems = Ui.mono(activity)
    private val engineProblem = errorText()
    private val signInButton = button("Sign in") { signIn() }

    private val readAccountButton = button("Read account") { readAccount() }
    private val setUpAccountButton = button("Set up account") { setUpAccount() }
    private val accountError = errorText()
    private val accountTable = TableLayout(activity)
    private val holdingsTable = TableLayout(activity)
    private val holdingsChart = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private val loadCatalogButton = button("Load catalog") { loadCatalog() }
    private val catalogError = errorText()
    private val catalogItems = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val marketError = errorText()
    private val catalogFilter = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    // The chart sits under the row it belongs to: the list can be a hundred rows long.
    private val priceChart = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private val marketButtons = mutableListOf<Pair<WirexTradeMarket, Button>>()
    private val sideButtons = mutableListOf<Pair<WirexTradeSide, Button>>()
    private val symbol = field("from the catalog", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
    private val amount = field("1.00", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
    private val amountLabel = Ui.caption(activity, "")
    private val buyRefusal = errorText()
    private val getQuoteButton = button("Get quote") { getQuote() }
    private val quoteError = errorText()
    private val quoteTable = TableLayout(activity)

    private val quoteRefusal = errorText()
    private val executeButton = button("Execute") { execute() }
    private val tradeError = errorText()
    private val stepsTable = TableLayout(activity)
    private val orderText = Ui.mono(activity)

    /** Not held by the screen's one call at a time: it reads while Execute or Resume runs. */
    private val loadOpenOrdersButton = button("Load open orders") { readOrders(manual = true) }
    private val ordersError = errorText()
    /** The last read of the open orders: how many and when, or why it failed. */
    private val ordersRead = Ui.mono(activity)
    private val ordersReadColor = ordersRead.currentTextColor
    private val ordersTable = TableLayout(activity)
    private val resumeButtons = mutableListOf<Pair<WirexTradeOpenOrder, Button>>()

    fun build(): View {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        fun add(view: View) = column.addView(view, Ui.matchWidth())

        add(banner)
        add(status)
        add(problems)
        add(row(signInButton))
        add(engineProblem)

        add(Ui.heading(activity, "Account"))
        add(Ui.caption(activity, "The main account's chain, both addresses, and whether the investment account is ready."))
        add(row(readAccountButton, setUpAccountButton))
        add(accountError)
        add(accountTable)
        add(holdingsTable)
        add(holdingsChart)

        add(Ui.heading(activity, "Catalog"))
        add(
            Ui.caption(
                activity,
                "Stock and coin symbols, with Wirex's price and the 24-hour change. A company with its own tokens lists no coins. " +
                    "Tap one to quote it and to see its 30-day chart. The numbers come from the BaaS API (rates, tokens and the " +
                    "markets route), not from the SDK.",
            ),
        )
        add(row(loadCatalogButton))
        add(catalogError)
        add(catalogFilter)
        add(marketError)
        add(catalogItems)

        add(Ui.heading(activity, "Quote"))
        add(Ui.caption(activity, "Market, side, symbol and amount go in. Amounts, fee and expiry come back."))
        add(choice(WirexTradeMarket.entries.map { it to it.wire }, marketButtons) { market = it; render() })
        add(choice(WirexTradeSide.entries.map { it to it.wire }, sideButtons) { side = it; render() })
        add(Ui.caption(activity, "symbol"))
        add(symbol)
        add(amountLabel)
        add(amount)
        add(buyRefusal)
        add(row(getQuoteButton))
        add(quoteError)
        add(quoteTable)

        add(Ui.heading(activity, "Trade"))
        add(Ui.caption(activity, "Every step and its status, until the order ends."))
        add(quoteRefusal)
        add(row(executeButton))
        add(tradeError)
        add(HorizontalScrollView(activity).apply { addView(stepsTable) })
        add(orderText)

        add(Ui.heading(activity, "Open orders"))
        add(
            Ui.caption(
                activity,
                "Orders that have not ended, to carry on after the app is killed. An ended order is not listed. The list " +
                    "reads by itself: when the screen opens, at each step of Execute or Resume, when they end, and every " +
                    "${OpenOrdersRefresh.INTERVAL_MS / 1000} seconds while it shows an order or a trade runs.",
            ),
        )
        add(row(loadOpenOrdersButton))
        add(ordersError)
        add(ordersRead)
        add(HorizontalScrollView(activity).apply { addView(ordersTable) })

        listOf(symbol, amount).forEach { input ->
            input.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = render()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        LiveConfig.onCredentialsChanged { activity.runOnUiThread { refreshSession() } }
        refreshSession()
        watchOrders(column)
        return column
    }

    // ── The engine ───────────────────────────────────────────────────────────────

    /** A new trade for a new config clears everything the old one showed. */
    private fun refreshSession() {
        if (session.refresh()) {
            account = null; catalog = null; prices = null; chartFor = null; quote = null; order = null; openOrders = null
            steps.clear()
            priceChart.removeAllViews()
            listOf(accountError, catalogError, marketError, quoteError, tradeError, ordersError, ordersRead).forEach { it.text = "" }
            madeQuotes.clear()
            ordersRefresh.reset()
            epoch++
            renderAccount(); renderCatalog(); renderQuote(); renderSteps(); renderOrders()
        }
        render()
    }

    /**
     * While the screen is on top and the app is started, the open orders read when the screen opens, then every
     * [OpenOrdersRefresh.INTERVAL_MS] while a read is due. The screens stay built, so being on top is [View.isShown].
     */
    private fun watchOrders(root: View) {
        activity.lifecycleScope.launch {
            var shown = false
            var waited = 0L
            while (true) {
                val now = root.isShown && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                if (now && !shown) {
                    waited = 0
                    readOrders()
                } else if (now && waited >= OpenOrdersRefresh.INTERVAL_MS) {
                    waited = 0
                    if (ordersRefresh.isDue(trading)) readOrders()
                }
                shown = now
                delay(WATCH_TICK_MS)
                waited += WATCH_TICK_MS
            }
        }
    }

    /**
     * Reads the open orders once, apart from the screen's one call at a time: one read at a time, and one more after
     * it when something asked while it ran. A failed read keeps the list as it was. [manual] is the tap: it logs even
     * a line that did not change, and shows why there is no trade.
     */
    private fun readOrders(manual: Boolean = false) {
        if (manual) DiagLog.tap("Trade: Load open orders")
        val trade = session.trade
        if (trade == null) {
            // No trade yet: the lines above say which field is missing, so only the tap shows it here.
            if (manual) showOrdersRead("Load open orders: ${session.problem ?: "no trade"}", failed = true)
            return
        }
        if (!ordersRefresh.begin()) return
        val at = epoch
        render()
        activity.lifecycleScope.launch {
            var listed: Int? = null
            try {
                val open = trade.openOrders()
                if (at == epoch) {
                    listed = open.size
                    val line = "trade: ${open.size} open orders" + open.joinToString("") { o ->
                        "; ${TradeGuards.shortId(o.orderId)} ${o.side.wire} ${o.status} next ${o.nextStep?.wire ?: "-"}"
                    }
                    ordersRefresh.logLine(line, force = manual)?.let { DiagLog.sdk(it) }
                    openOrders = open
                    showOrdersRead(OpenOrdersRefresh.readLine(open.size, Date()), failed = false)
                    renderOrders()
                }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                val reason = TradeFormat.describe(failure)
                ordersRefresh.logLine("trade: open orders failed: $reason", force = manual)?.let { DiagLog.err(it) }
                if (at == epoch) showOrdersRead("$reason · ${OpenOrdersRefresh.clock(Date())}", failed = true)
            } finally {
                val again = ordersRefresh.end(listed)
                render()
                if (again) readOrders()
            }
        }
    }

    private fun showOrdersRead(line: String, failed: Boolean) {
        ordersRead.text = line
        ordersRead.setTextColor(if (failed) PINK else ordersReadColor)
    }

    /** Execute or Resume ended, either way: the list reads once more. */
    private fun tradeEnded() {
        trading = false
        readOrders()
    }

    /**
     * Runs one engine call at a time; a failure shows its reason in [error], never a guess. `live` turns false when the
     * config builds another trade: the call's result, steps and failure then go to the log only, so nothing of the old
     * trade shows under the new identity. The screen stays busy until the call ends.
     */
    private fun run(label: String, error: TextView, call: suspend (WirexTrade, () -> Boolean) -> Unit) {
        val trade = session.trade ?: return
        if (busy != null) return
        val at = epoch
        val live = { at == epoch }
        busy = label
        error.text = ""
        DiagLog.tap("Trade: $label")
        render()
        activity.lifecycleScope.launch {
            try {
                call(trade, live)
                DiagLog.app(if (live()) "trade: $label done" else "trade: $label done after a config change, not shown")
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                val text = "$label: ${TradeFormat.describe(failure)}"
                if (live()) error.text = text
                DiagLog.err(text)
            } finally {
                busy = null
                render()
            }
        }
    }

    /** The steps of a call. After a config change they go to the log only. */
    private fun stepsFor(live: () -> Boolean): (WirexTradeStepEvent) -> Unit = { event ->
        activity.runOnUiThread {
            DiagLog.app("trade step ${event.step.wire} ${event.state.wire}${event.status?.let { " $it" } ?: ""}")
            if (live()) {
                steps += event
                renderSteps()
                // A step of an order moves the order on: the list reads it again.
                if (event.orderId != null) readOrders()
            }
        }
    }

    private fun signIn() {
        DiagLog.tap("Trade: Sign in")
        engineProblem.text = ""
        busy = "Sign in"
        render()
        activity.lifecycleScope.launch {
            try {
                WalletLogin.bearer(session.snapshot)
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                engineProblem.text = "Sign in: ${failure.message ?: failure.javaClass.simpleName}"
            } finally {
                busy = null
                render()
            }
        }
    }

    private fun readAccount() = run("Read account", accountError) { trade, live ->
        val read = trade.account()
        val cash = read.cash?.let { c -> TradeFormat.formatUnits(c.units, c.decimals) } ?: "none"
        DiagLog.sdk("trade: account chain ${read.chainId}, set up ${if (read.isSetUp) "yes" else "no"}, ${read.holdings.size} holdings, cash $cash")
        if (!live()) return@run
        account = read
        renderAccount()
    }

    private fun setUpAccount() {
        if (session.readOnly) { accountError.text = "Set up account: ${TradeIdentity.READ_ONLY}"; return }
        setUpAccountSigned()
    }

    private fun setUpAccountSigned() = run("Set up account", accountError) { trade, live ->
        steps.clear(); renderSteps()
        val made = trade.setUpAccount(stepsFor(live))
        if (!live()) return@run
        account = made
        renderAccount()
    }

    private fun loadCatalog() = run("Load catalog", catalogError) { trade, live ->
        // The config the trade in use was built from: its host and bearer read the prices too.
        val values = session.snapshot
        val chain = session.chainId
        val items = trade.catalog()
        if (!live()) return@run
        prices = null
        chartFor = null
        marketError.text = ""
        // Prices are not part of the SDK: a failed read, or no BaaS API URL to read from, leaves the catalog as it is,
        // and says which read failed.
        val found = try {
            MarketData.loadPrices(MarketData.request(values, chain), items.map { it.symbol to it.market.wire })
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            MarketData.CatalogPrices(emptyMap(), listOf(TradeFormat.describe(failure)))
        }
        if (!live()) return@run
        prices = found.prices
        val priced = found.prices.values.count { it.price != null }
        if (found.problems.isEmpty()) {
            DiagLog.app("market: prices for $priced of ${items.size}")
        } else {
            DiagLog.err("market: prices for $priced of ${items.size}; ${found.problems.joinToString(" · ")}")
            marketError.text = "prices: ${found.problems.joinToString(" · ")}"
        }
        catalogMarket = if (items.any { it.market == WirexTradeMarket.STOCK }) WirexTradeMarket.STOCK else WirexTradeMarket.COIN
        catalog = items
        renderCatalog()
    }

    /** Fills the quote with [item] and shows its 30-day chart under its row. */
    private fun pick(item: WirexTradeCatalogItem) {
        market = item.market
        symbol.setText(item.symbol)
        val known = prices
        if (known == null) {
            chartFor = null
            renderCatalog()
            return
        }
        chartFor = item.symbol
        priceChart.removeAllViews()
        renderCatalog()
        val price = known[MarketData.symbol(item.symbol)]
        val id = price?.id
        if (price == null || id == null) {
            priceChart.addView(Ui.caption(activity, "no market data for ${item.symbol}"))
            return
        }
        priceChart.addView(Ui.caption(activity, "loading the chart…"))
        run("Chart ${item.symbol}", catalogError) { _, live ->
            val values = session.snapshot
            val chain = session.chainId
            try {
                val points = MarketData.loadHistory(MarketData.request(values, chain), id, price.scale)
                if (live()) PriceChart.render(priceChart, item.symbol, points)
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                if (live()) {
                    priceChart.removeAllViews()
                    priceChart.addView(Ui.caption(activity, "chart: ${failure.message ?: failure.javaClass.simpleName}"))
                }
            }
        }
    }

    private fun getQuote() {
        typedRefusal()?.let {
            // A refused ask leaves nothing to execute: the last quote was for other terms. Resume still finds it.
            quote = null; renderQuote()
            buyRefusal.text = it
            return
        }
        // A decimal comma reads as a dot: the SDK takes only `0.02`.
        val typed = amount.text.toString().trim()
        val text = TradeGuards.typedAmount(typed)
        if (text != typed) DiagLog.app("trade: amount \"$typed\" read as $text")
        val sym = symbol.text.toString().trim()
        run("Get quote", quoteError) { trade, live ->
            quote = null; renderQuote()
            DiagLog.sdk("trade: quote ask ${market.wire} ${side.wire} $sym amount $text")
            val made = trade.quote(market, side, sym, text)
            DiagLog.sdk("trade: quote order ${TradeGuards.shortId(made.orderId)} in ${made.amountIn}/${made.tokenInDecimals} " +
                "out ${made.estimatedAmountOut} min ${made.minimumAmountOut}/${made.tokenOutDecimals} fee ${made.feeAmount} " +
                "transfer ${made.transferFee ?: "-"} ${made.executionMethod} until ${made.validUntil}")
            if (!live()) return@run
            quote = made
            madeQuotes.removeAll { q -> q.orderId == made.orderId }
            madeQuotes += made
            renderQuote()
        }
    }

    private fun execute() {
        val current = quote ?: return
        if (session.readOnly) { tradeError.text = "Execute: ${TradeIdentity.READ_ONLY}"; return }
        // SECURITY: the 10 USD cap is checked again at the tap, on the quote execute is handed.
        refusalOf(current)?.let { tradeError.text = "Execute $it"; return }
        run("Execute", tradeError) { trade, live ->
            trading = true
            try {
                steps.clear(); order = null; renderSteps()
                val made = trade.execute(current, stepsFor(live))
                if (live()) { order = made; renderSteps() }
            } finally {
                tradeEnded()
            }
        }
    }

    private fun resume(open: WirexTradeOpenOrder) {
        if (session.readOnly) { ordersError.text = "Resume: ${TradeIdentity.READ_ONLY}"; return }
        val known = madeQuotes.lastOrNull { it.orderId == open.orderId }
        // SECURITY: a resume can still fund an order: the cap of Execute, on the terms of the quote that made the order
        // when this run holds it, with Circle's largest fee reserved while an Arc funding is ahead (see refuseResume).
        TradeGuards.refuseResume(
            session.environment, termsOf(open), open.nextStep?.wire, known?.let { termsOf(it) }, session.chainId,
        )?.let { ordersError.text = "Resume $it"; return }
        run("Resume", ordersError) { trade, live ->
            trading = true
            try {
                steps.clear(); order = null; renderSteps()
                val made = trade.resume(open.orderId, known, stepsFor(live))
                if (live()) { order = made; renderSteps() }
            } finally {
                tradeEnded()
            }
        }
    }

    // ── The cap ──────────────────────────────────────────────────────────────────

    /** SECURITY: on production a buy's typed USD amount above 10 USD, with Circle's largest fee on Arc, is refused before
     *  any quote. The cap reads the environment and the chain of the trade in use. */
    private fun typedRefusal(): String? {
        if (side != WirexTradeSide.BUY || amount.text.isBlank()) return null
        val cents = TradeGuards.usdTextCents(TradeGuards.typedAmount(amount.text.toString()))
        return TradeGuards.refuseTypedBuy(session.environment, session.chainId, cents)
    }

    // SECURITY: the most the quote can spend, which disables Execute when it is refused.
    private fun refusalOf(subject: WirexTradeQuote): String? = TradeGuards.refuseTrade(session.environment, session.chainId, termsOf(subject))

    private fun termsOf(q: WirexTradeQuote) = TradeGuards.Terms(
        q.side == WirexTradeSide.BUY, q.amountIn, q.tokenInDecimals, q.estimatedAmountOut, q.tokenOutDecimals, q.transferFee,
    )

    private fun termsOf(o: WirexTradeOrder) = TradeGuards.Terms(
        o.side == WirexTradeSide.BUY, o.amountIn, o.tokenInDecimals, o.estimatedAmountOut, o.tokenOutDecimals, null,
    )

    // ── Rendering ────────────────────────────────────────────────────────────────

    private fun render() {
        val environment = LiveConfig.environment
        banner.text = if (environment == "production") {
            "production — real money. Every trade spends the test user's own funds. The screen refuses a trade worth more than 10 USD."
        } else {
            "test. The catalog reads, a buy quote answers investment_wallet_required, and the set-up cannot run."
        }
        banner.setTextColor(if (environment == "production") PINK else TEAL)

        val identity = TradeIdentity.current()
        val api = LiveConfig.credential("baasApiUrl").ifEmpty { WirexEnvironment.named(environment, identity.chainId)?.apiBaseUrl ?: "—" }
        val expires = WalletLogin.expiresAt()
        status.text = buildString {
            append("environment $environment · chain ${identity.chainId.ifEmpty { "—" }}\n")
            append(identity.summary().joinToString("\n"))
            append("\napi: $api")
            expires?.let { append("\nlogin valid until ${DateFormat.getTimeInstance().format(Date(it * 1000))}") }
            busy?.let { append("\n$it…") }
        }
        problems.text = session.problem.orEmpty()
        problems.visibility = if (session.problem == null) View.GONE else View.VISIBLE

        marketButtons.forEach { (value, button) -> button.alpha = if (value == market) 1f else 0.5f }
        sideButtons.forEach { (value, button) -> button.alpha = if (value == side) 1f else 0.5f }
        amountLabel.text = "amount (${if (side == WirexTradeSide.BUY) "USD" else "token"})"

        val buyRefused = typedRefusal()
        buyRefusal.text = buyRefused.orEmpty()
        val quoteRefused = quote?.let(::refusalOf)
        quoteRefusal.text = quoteRefused.orEmpty()

        val can = session.trade != null && busy == null
        signInButton.isEnabled = session.problem == null && busy == null
        listOf(readAccountButton, setUpAccountButton, loadCatalogButton).forEach { it.isEnabled = can }
        loadOpenOrdersButton.isEnabled = session.trade != null && !ordersRefresh.isLoading
        catalogItems.children().forEach { it.isEnabled = can }
        getQuoteButton.isEnabled = can && symbol.text.isNotBlank() && amount.text.isNotBlank() && buyRefused == null
        executeButton.isEnabled = can && quote != null && quoteRefused == null
        resumeButtons.forEach { (open, button) -> button.isEnabled = can && open.nextStep != null }
    }

    private fun renderAccount() {
        accountTable.removeAllViews()
        holdingsTable.removeAllViews()
        HoldingsChart.render(holdingsChart, account)
        val a = account ?: return
        table(
            accountTable,
            null,
            listOf(
                listOf("chainId", a.chainId.toString()),
                listOf("mainAccount", a.mainAccount),
                listOf("investmentAccount", a.investmentAccount ?: "—"),
                listOf("isSetUp", a.isSetUp.toString()),
                listOf("cash", a.cash?.let { "${TradeFormat.formatUnits(it.units, it.decimals)} USDC" } ?: "—"),
            ),
        )
        if (a.holdings.isNotEmpty()) {
            table(
                holdingsTable,
                listOf("market", "symbol", "units", "shares", "value"),
                a.holdings.map {
                    listOf(
                        it.market.wire,
                        it.symbol,
                        TradeFormat.formatUnits(it.units, it.decimals),
                        it.sharesShown ?: "—",
                        it.valueCents?.let { usd -> "$usd USD" } ?: "—",
                    )
                },
            )
        }
    }

    private fun renderCatalog() {
        catalogItems.removeAllViews()
        catalogFilter.removeAllViews()
        (priceChart.parent as? ViewGroup)?.removeView(priceChart)
        val items = catalog ?: return
        if (items.isEmpty()) {
            catalogItems.addView(Ui.caption(activity, "nothing to trade"))
            return
        }
        for (m in WirexTradeMarket.entries) {
            val count = items.count { it.market == m }
            catalogFilter.addView(button("${if (m == WirexTradeMarket.STOCK) "stocks" else "coins"} · $count") {
                DiagLog.tap("Trade: catalog filter ${m.wire}")
                catalogMarket = m
                renderCatalog()
            }.apply { alpha = if (m == catalogMarket) 1f else 0.55f })
        }
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        // A row fills the quote's market and symbol, and shows the chart under it.
        for (item in items.filter { it.market == catalogMarket }) {
            val price = prices?.get(MarketData.symbol(item.symbol))
            val change = price?.change24h
            val chosen = item.symbol == symbol.text.toString() && item.market == market
            val line = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isClickable = true
                isFocusable = true
                contentDescription = "${item.symbol} ${item.market.wire}"
                if (chosen) setBackgroundColor(0x2257C9F9) else {
                    val value = android.util.TypedValue()
                    activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
                    setBackgroundResource(value.resourceId)
                }
                setOnClickListener { if (busy == null) pick(item) }
            }
            fun cell(text: String, width: Int, end: Boolean = false, bold: Boolean = false, color: Int? = null) =
                line.addView(
                    TextView(activity).apply {
                        this.text = text
                        textSize = if (bold) 14f else 12f
                        if (bold) setTypeface(null, Typeface.BOLD)
                        if (end) gravity = android.view.Gravity.END
                        color?.let(::setTextColor)
                    },
                    if (width == 0) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) else LinearLayout.LayoutParams(dp(width), LinearLayout.LayoutParams.WRAP_CONTENT),
                )
            cell(item.symbol, 80, bold = true)
            cell(item.market.wire, 44)
            cell(MarketData.showPrice(price?.price), 0, end = true)
            cell(MarketData.showChange(change), 68, end = true, color = change?.let { if (it < 0) PINK else GREEN })
            catalogItems.addView(line, Ui.matchWidth())
            if (item.symbol == chartFor) catalogItems.addView(priceChart, Ui.matchWidth())
        }
        render()
    }

    private fun renderQuote() {
        quoteTable.removeAllViews()
        val q = quote ?: return render()
        val shareDecimals = if (q.side == WirexTradeSide.BUY) q.tokenOutDecimals else q.tokenInDecimals
        val rows = mutableListOf(
            listOf("orderId", q.orderId),
            listOf("trade", "${q.side.wire} ${q.symbol} (${q.market.wire}, ${q.executionMethod})"),
            listOf("amountIn", TradeFormat.formatUnits(q.amountIn, q.tokenInDecimals)),
            listOf("estimatedAmountOut", TradeFormat.formatUnits(q.estimatedAmountOut, q.tokenOutDecimals)),
            listOf("minimumAmountOut", TradeFormat.formatUnits(q.minimumAmountOut, q.tokenOutDecimals)),
        )
        q.estimatedShares?.let {
            rows += listOf("shares", "${TradeFormat.formatUnits(it, shareDecimals)} (at least ${TradeFormat.formatUnits(q.minimumShares, shareDecimals)})")
        }
        rows += listOf("feeAmount", q.feeAmount)
        q.transferFee?.let { rows += listOf("transferFee", "${TradeFormat.formatUnits(it, 6)} USDC") }
        val terms = termsOf(q)
        val worth = TradeGuards.worthCents(terms)
        rows += listOf("worth", worth?.let { "${TradeFormat.formatUnits(it.toString(), 2)} USD" } ?: "—")
        // On Arc the SDK reads Circle's fee again at funding: the cap counts the largest fee it accepts.
        val ceiling = TradeGuards.ceilingCents(terms, session.chainId, fundingAhead = true)
        if (ceiling != null && ceiling != worth) {
            rows += listOf("at most", "${TradeFormat.formatUnits(ceiling.toString(), 2)} USD: Circle's fee is read again at funding, up to 5 USDC")
        }
        rows += listOf("signBy", q.signBy)
        rows += listOf("validUntil", q.validUntil)
        table(quoteTable, null, rows)
        render()
    }

    private fun renderSteps() {
        stepsTable.removeAllViews()
        if (steps.isNotEmpty()) {
            table(
                stepsTable,
                listOf("step", "state", "status", "reason", "transaction"),
                steps.map { listOf(it.step.wire, it.state.wire, it.status.orEmpty(), it.reason.orEmpty(), it.transactionHash.orEmpty()) },
            )
        }
        orderText.text = order?.let { o ->
            buildString {
                append(o.status)
                o.statusReason?.let { append(" · $it") }
                append(" · out ${TradeFormat.formatUnits(o.amountOut, o.tokenOutDecimals)}")
                o.transactionHash?.let { append(" · $it") }
            }
        }.orEmpty()
        orderText.setTextColor(if (order?.status == "Completed") TEAL else PINK)
    }

    private fun renderOrders() {
        ordersTable.removeAllViews()
        resumeButtons.clear()
        // An empty list draws nothing: the read line above it says "no open orders" and when.
        val list = openOrders?.takeIf { it.isNotEmpty() } ?: return render()
        ordersTable.addView(tableRow(listOf("order", "trade", "status", "next step", ""), header = true))
        for (open in list) {
            val row = tableRow(listOf(open.orderId, "${open.side.wire} ${open.market.wire}", open.status, open.nextStep?.wire ?: "—"), header = false)
            val resume = button("Resume") { resume(open) }
            resumeButtons += open to resume
            row.addView(resume)
            ordersTable.addView(row)
        }
        render()
    }

    // ── Views ────────────────────────────────────────────────────────────────────

    private fun table(into: TableLayout, header: List<String>?, rows: List<List<String>>) {
        header?.let { into.addView(tableRow(it, header = true)) }
        rows.forEach { into.addView(tableRow(it, header = false)) }
    }

    private fun tableRow(cells: List<String>, header: Boolean): TableRow = TableRow(activity).apply {
        for (cell in cells) {
            addView(Ui.mono(activity).apply {
                text = cell
                setPadding(0, 4, 24, 4)
                if (header) setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            })
        }
    }

    private fun <T> choice(options: List<Pair<T, String>>, into: MutableList<Pair<T, Button>>, onPick: (T) -> Unit): View =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            for ((value, label) in options) {
                val button = button(label) { onPick(value) }
                into += value to button
                addView(button)
            }
        }

    private fun row(vararg buttons: Button): View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEach { addView(it) }
    }

    private fun button(label: String, onTap: () -> Unit) = Button(activity).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        setOnClickListener { onTap() }
    }

    private fun field(hint: String, type: Int): EditText = EditText(activity).apply {
        this.hint = hint
        inputType = type
        isSingleLine = true
        textSize = 14f
        setOnFocusChangeListener { view, hasFocus -> if (hasFocus) Ui.revealFocusedField(view) }
    }

    private fun errorText() = Ui.mono(activity).apply { setTextColor(PINK) }

    private fun LinearLayout.children(): List<View> = (0 until childCount).map(::getChildAt)

    private companion object {
        /** How often the screen checks whether it is on top. */
        const val WATCH_TICK_MS = 1_000L
        const val PINK = 0xFFFF407F.toInt()
        const val TEAL = 0xFF57C9F9.toInt()
        const val GREEN = 0xFF3CC65E.toInt()
    }
}
