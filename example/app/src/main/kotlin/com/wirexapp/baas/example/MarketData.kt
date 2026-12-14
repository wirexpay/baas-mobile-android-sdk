package com.wirexapp.baas.example

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Prices, the 24-hour change and a 30-day chart for the catalog, from the Wirex BaaS API, with the same bearer as the
 * Trade screen. This is NOT part of the SDK: the SDK gives symbols, not prices.
 *
 * - `GET /api/v1/rates`: Wirex's own price of each token, the one a trade uses. A stock's row also carries its
 *   multiplier, the shares one token stands for.
 * - `GET /api/v1/config/tokens` on Base, the chain the SDK's catalog reads: each token's `default_symbol`, the asset it
 *   follows (ABTC follows BTC), and its type.
 * - `GET /api/v1/markets/...`: market data in CoinMarketCap's format.
 *   `v3/cryptocurrency/quotes/latest` gives the 24-hour change, by symbol; `v2/cryptocurrency/ohlcv/historical` the
 *   daily closes, by CoinMarketCap id. The route refuses more than 100 symbols in one request.
 */
internal object MarketData {
    const val QUOTES_PATH = "/v1/markets/v3/cryptocurrency/quotes/latest"
    const val HISTORY_PATH = "/v1/markets/v2/cryptocurrency/ohlcv/historical"
    const val RATES_PATH = "/v1/rates"
    const val TOKENS_PATH = "/v1/config/tokens"

    /** The SDK's catalog reads Base's tokens, whatever the chain of the account. */
    const val CATALOG_CHAIN = "8453"

    /** Symbols per request: the markets route refuses more than 100, and a short URL keeps the rates read safe. */
    const val CHUNK = 50
    const val CHART_DAYS = 30

    /**
     * One catalog row's market numbers. [price]: USD for one token, from `/api/v1/rates`. [change24h]: in percent, from
     * CoinMarketCap. [id]: CoinMarketCap's, for the chart. [scale]: what the chart's closes are multiplied by, a stock's
     * shares per token, as CoinMarketCap prices a share.
     */
    data class Price(val price: Double?, val change24h: Double?, val id: Long?, val scale: Double = 1.0)

    /** What `/api/v1/config/tokens` says of a token. */
    data class TokenInfo(val type: String, val defaultSymbol: String)

    data class Rate(val ask: Double?, val multiplier: Double?)

    data class Quote(val id: Long, val price: Double?, val change24h: Double?)

    /** [time] is Unix milliseconds. */
    data class Point(val time: Long, val close: Double)

    /** [changePct] is the change from the first close to the last, in percent; null when the first close is 0. */
    data class Summary(val low: Double, val high: Double, val first: Double, val last: Double, val changePct: Double?)

    /** [problems]: one line per read that failed. The other reads still count. */
    data class CatalogPrices(val prices: Map<String, Price>, val problems: List<String>)

    class MarketException(message: String) : Exception(message)

    /** Keys are upper case: CoinMarketCap and the rates read compare symbols without case. */
    fun symbol(symbol: String): String = symbol.trim().uppercase(Locale.ROOT)

    /** The rates route checks each ticker against `^[A-Za-z0-9]{2,10}/[A-Za-z0-9]{2,10}$`; one bad ticker fails the read. */
    fun rateable(symbol: String): Boolean = Regex("^[A-Za-z0-9]{2,10}$").matches(symbol)

    /** CoinMarketCap fails a whole request on a symbol with other characters. */
    fun listable(symbol: String): Boolean = Regex("^[A-Za-z0-9]{1,20}$").matches(symbol)

    // ── Reading the answers ─────────────────────────────────────────────────────

    /** `data` from CoinMarketCap's envelope. A `status.error_code` other than 0 is an error; it comes as a number or text. */
    fun openEnvelope(body: JSONObject): Any? {
        val status = body.optJSONObject("status") ?: JSONObject()
        val code = status.opt("error_code")?.toString()?.toIntOrNull() ?: 0
        if (code != 0) throw MarketException("market data: $code ${status.optString("error_message").ifEmpty { "no message" }}")
        return body.opt("data")
    }

    private fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }

    /** The USD values of an entry. v3 lists the conversions; v1 and v2 key them by currency. */
    private fun usd(quote: Any?): JSONObject? = when (quote) {
        is JSONArray -> objects(quote).firstOrNull { it.optString("symbol") == "USD" }
        is JSONObject -> quote.optJSONObject("USD")
        else -> null
    }

    private fun objects(array: JSONArray): List<JSONObject> = (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    /** Entries of `data`: v3 sends a list; v1 and v2 key it by symbol, each key with one listing or a list of them. */
    private fun entries(data: Any?): List<JSONObject> = when (data) {
        is JSONArray -> objects(data)
        is JSONObject -> data.keys().asSequence().flatMap { key ->
            when (val value = data.opt(key)) {
                is JSONArray -> objects(value).asSequence()
                is JSONObject -> sequenceOf(value)
                else -> emptySequence()
            }
        }.toList()
        else -> emptyList()
    }

    /** The rows of a Wirex list answer: `{data: [...]}`. */
    private fun rows(body: JSONObject): List<JSONObject> = body.optJSONArray("data")?.let(::objects).orEmpty()

    /**
     * CoinMarketCap's quote of each symbol, by upper-case symbol. When a symbol names several listings, the one with the
     * best rank wins; a listing with no rank comes last.
     */
    fun readQuotes(body: JSONObject): Map<String, Quote> {
        val best = LinkedHashMap<String, Pair<Double, Quote>>()
        for (entry in entries(openEnvelope(body))) {
            val id = number(entry.opt("id"))?.toLong() ?: continue
            val name = (entry.opt("symbol") as? String)?.let(::symbol) ?: continue
            val rank = number(entry.opt("cmc_rank")) ?: Double.MAX_VALUE
            val values = usd(entry.opt("quote"))
            val quote = Quote(id, number(values?.opt("price")), number(values?.opt("percent_change_24h")))
            val held = best[name]
            if (held == null || rank < held.first) best[name] = rank to quote
        }
        return best.mapValues { it.value.second }
    }

    /** `/api/v1/rates`: each ticker's USD ask and, for a stock, its multiplier, by upper-case symbol. */
    fun readRates(body: JSONObject): Map<String, Rate> {
        val rates = LinkedHashMap<String, Rate>()
        for (row in rows(body)) {
            val parts = (row.opt("ticker") as? String)?.split("/") ?: continue
            if (parts.size != 2 || parts[0].isEmpty() || parts[1] != "USD") continue
            var ask = number(row.opt("ask"))
            val precise = row.opt("ask_precise") as? String
            val decimals = number(row.opt("decimals"))
            if (ask == null && precise != null && Regex("^\\d+$").matches(precise) && decimals != null) {
                ask = precise.toDouble() / Math.pow(10.0, decimals)
            }
            rates[symbol(parts[0])] = Rate(ask, number(row.opt("multiplier")))
        }
        return rates
    }

    /** `/api/v1/config/tokens`: each token's type and the asset it follows, by upper-case symbol. */
    fun readTokens(body: JSONObject): Map<String, TokenInfo> {
        val tokens = LinkedHashMap<String, TokenInfo>()
        for (row in rows(body)) {
            val name = row.opt("symbol") as? String ?: continue
            val def = (row.opt("default_symbol") as? String)?.takeIf { it.isNotEmpty() } ?: name
            tokens[symbol(name)] = TokenInfo((row.opt("token_type") as? String).orEmpty(), def)
        }
        return tokens
    }

    /**
     * The symbol to ask CoinMarketCap for, or null for none. A stock is listed under its own symbol (AMZNc). A derivative
     * follows its `default_symbol` (ABTC is BTC). A stable derivative follows a fiat currency (ANZD is NZD), which
     * CoinMarketCap would match to an unrelated coin, so it gets none. With no token config, only a stock is asked for:
     * a coin's own symbol (ABTC) names another coin there.
     */
    fun cmcSymbolFor(name: String, info: TokenInfo?, market: String): String? = when {
        info == null -> if (market == "stock") symbol(name) else null
        info.type == "DerivativeStable" -> null
        info.type == "Stock" -> symbol(name)
        else -> symbol(info.defaultSymbol)
    }

    /** The daily closes, oldest first. `data` is the series itself, or the series keyed by the id. */
    fun readHistory(body: JSONObject, id: Long): List<Point> {
        val data = openEnvelope(body) as? JSONObject ?: return emptyList()
        val series = when (val keyed = data.opt(id.toString())) {
            is JSONArray -> keyed.optJSONObject(0)
            is JSONObject -> keyed
            else -> data
        } ?: return emptyList()
        val quotes = series.optJSONArray("quotes") ?: return emptyList()
        return objects(quotes).mapNotNull { row ->
            val stamp = row.optString("time_close").ifEmpty { row.optString("time_open") }
            val time = parseTime(stamp) ?: return@mapNotNull null
            val close = number(usd(row.opt("quote"))?.opt("close")) ?: return@mapNotNull null
            Point(time, close)
        }.sortedBy { it.time }
    }

    /** `2026-12-04T23:59:59.999Z` to Unix milliseconds, to the second. minSdk 23 has no java.time. */
    private fun parseTime(stamp: String): Long? {
        if (stamp.length < 19) return null
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return runCatching { format.parse(stamp.substring(0, 19))?.time }.getOrNull()
    }

    fun summary(points: List<Point>): Summary? {
        if (points.size < 2) return null
        val closes = points.map { it.close }
        val first = closes.first()
        val last = closes.last()
        return Summary(closes.min(), closes.max(), first, last, if (first == 0.0) null else (last - first) / first * 100)
    }

    // ── Display only ────────────────────────────────────────────────────────────

    /** A price in USD with 4 decimals, and 9 below 0.001. */
    fun showPrice(price: Double?): String {
        price ?: return "—"
        val pattern = if (kotlin.math.abs(price) < 0.001) "#,##0.000000000" else "#,##0.0000"
        return "${DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).format(price)} USD"
    }

    /** "+1.23%" or "-0.40%". */
    fun showChange(pct: Double?): String = pct?.let { String.format(Locale.US, "%s%.2f%%", if (it >= 0) "+" else "", it) } ?: "—"

    // ── The requests ────────────────────────────────────────────────────────────

    /** [apiBase] is the BaaS API base with its `/api` path, https. */
    data class Request(val apiBase: String, val bearer: String, val chainId: String)

    /** The base and bearer of the trade in use: the BaaS API URL and the bearer of the config it was built from. */
    suspend fun request(snapshot: WalletLogin.Snapshot, chainId: String): Request {
        val typed = snapshot.baasApiUrl.trim().trimEnd('/')
        if (typed.isEmpty()) throw MarketException("set the BaaS API URL on the Config screen")
        return Request("$typed/api", WalletLogin.bearer(snapshot), chainId)
    }

    /** The URL of a GET. [query] is a list, so a key can repeat: the rates read takes one `tickers` per ticker. */
    fun url(request: Request, path: String, query: List<Pair<String, String>>): String {
        // SECURITY: https only, because the bearer goes to whatever host is typed on the Config screen.
        if (!request.apiBase.startsWith("https://")) throw MarketException("the API host must be https")
        val search = query.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
        return "${request.apiBase}$path${if (search.isEmpty()) "" else "?$search"}"
    }

    private suspend fun getJson(request: Request, path: String, query: List<Pair<String, String>>, chainId: String = request.chainId): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = URL(url(request, path, query)).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("Authorization", "Bearer ${request.bearer}")
                if (chainId.isNotEmpty()) connection.setRequestProperty("X-Chain-Id", chainId)
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
                if (status !in 200..299) {
                    val reason = json.optString("error_reason").takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
                    throw MarketException("GET ${path.removePrefix("/v1")} → HTTP $status$reason")
                }
                json
            } finally {
                connection.disconnect()
            }
        }

    private fun describe(failure: Exception): String = failure.message ?: failure.javaClass.simpleName

    /**
     * The market numbers of the catalog's symbols, by upper-case symbol: [items] are symbol to market. Three reads, each
     * on its own: a failed one leaves its numbers out and adds a line to the problems.
     */
    suspend fun loadPrices(request: Request, items: List<Pair<String, String>>): CatalogPrices {
        val problems = mutableListOf<String>()
        val symbols = items.map { it.first.trim() }.filter { it.isNotEmpty() }.distinct()
        if (symbols.isEmpty()) return CatalogPrices(emptyMap(), problems)
        val marketOf = items.associate { symbol(it.first) to it.second }

        var tokens = emptyMap<String, TokenInfo>()
        try {
            tokens = readTokens(getJson(request, TOKENS_PATH, emptyList(), CATALOG_CHAIN))
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            problems += "tokens: ${describe(failure)}"
        }

        val rates = LinkedHashMap<String, Rate>()
        for (part in symbols.filter(::rateable).chunked(CHUNK)) {
            try {
                rates.putAll(readRates(getJson(request, RATES_PATH, part.map { "tickers" to "$it/USD" })))
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                problems += "rates: ${describe(failure)}"
            }
        }

        val cmcSymbols = LinkedHashMap<String, String>()
        for (name in symbols) {
            val key = symbol(name)
            val cmc = cmcSymbolFor(name, tokens[key], marketOf[key] ?: "coin")
            if (cmc != null && listable(cmc)) cmcSymbols[key] = cmc
        }
        val quotes = LinkedHashMap<String, Quote>()
        for (part in cmcSymbols.values.distinct().chunked(CHUNK)) {
            try {
                val query = listOf("symbol" to part.joinToString(","), "convert" to "USD", "skip_invalid" to "true")
                quotes.putAll(readQuotes(getJson(request, QUOTES_PATH, query)))
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                problems += "market data: ${describe(failure)}"
            }
        }

        val prices = symbols.associate { name ->
            val key = symbol(name)
            val rate = rates[key]
            val quote = cmcSymbols[key]?.let { quotes[it] }
            val multiplier = rate?.multiplier ?: 0.0
            key to Price(rate?.ask, quote?.change24h, quote?.id, if (marketOf[key] == "stock" && multiplier > 0) multiplier else 1.0)
        }
        return CatalogPrices(prices, problems.distinct())
    }

    /** The last 30 daily closes of one listing, times [scale]. */
    suspend fun loadHistory(request: Request, id: Long, scale: Double = 1.0): List<Point> {
        val query = listOf(
            "id" to id.toString(), "convert" to "USD", "time_period" to "daily", "interval" to "daily", "count" to CHART_DAYS.toString(),
        )
        return readHistory(getJson(request, HISTORY_PATH, query), id).map { it.copy(close = it.close * scale) }
    }
}
