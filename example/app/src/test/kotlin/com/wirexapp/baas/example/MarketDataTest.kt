package com.wirexapp.baas.example

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger

/** The catalog's numbers: Wirex's rates, the token config and CoinMarketCap through the markets route. No network. */
class MarketDataTest {

    private fun ok(data: String) = JSONObject("""{"status":{"error_code":"0","error_message":""},"data":$data}""")

    private fun listing(id: Long, symbol: String, rank: String, price: String, change: Double) =
        """{"id":$id,"symbol":"$symbol","cmc_rank":$rank,"quote":[{"symbol":"USD","price":$price,"percent_change_24h":$change}]}"""

    private fun day(date: String, close: Double) = """{"time_close":"${date}T23:59:59.999Z","quote":{"USD":{"close":$close}}}"""

    @Test fun theListingWithTheBestRankWins() {
        val quotes = MarketData.readQuotes(ok("[" + listOf(listing(7894, "AAPLX", "null", "null", 0.0), listing(36994, "AAPLX", "713", "346.74", 0.17)).joinToString(",") + "]"))
        assertEquals(MarketData.Quote(36994, 346.74, 0.17), quotes["AAPLX"])
        val failure = assertThrows(MarketData.MarketException::class.java) {
            MarketData.readQuotes(JSONObject("""{"status":{"error_code":400,"error_message":"bad symbol"}}"""))
        }
        assertEquals("market data: 400 bad symbol", failure.message)
    }

    @Test fun theRatesAndTheTokenConfig() {
        val rates = MarketData.readRates(JSONObject("""{"data":[{"ticker":"AMZNc/USD","ask":255.34,"multiplier":1},{"ticker":"ABTC/USD","ask":47061.27},{"ticker":"ETH/EUR","ask":1}]}"""))
        assertEquals(MarketData.Rate(255.34, 1.0), rates["AMZNC"])
        assertEquals(MarketData.Rate(47061.27, null), rates["ABTC"])
        assertNull(rates["ETH"])
        val tokens = MarketData.readTokens(JSONObject("""{"data":[{"symbol":"ABTC","token_type":"DerivativeVolatile","default_symbol":"BTC"},{"symbol":"ANZD","token_type":"DerivativeStable","default_symbol":"NZD"}]}"""))
        assertEquals("BTC", MarketData.cmcSymbolFor("ABTC", tokens["ABTC"], "coin"))
        assertNull(MarketData.cmcSymbolFor("ANZD", tokens["ANZD"], "coin"))
        assertNull(MarketData.cmcSymbolFor("ABTC", null, "coin"))
        assertEquals("AMZNC", MarketData.cmcSymbolFor("AMZNc", null, "stock"))
    }

    @Test fun theClosesOldestFirstFlatOrKeyedById() {
        val flat = MarketData.readHistory(ok("""{"id":1,"quotes":[${day("2026-12-05", 2.0)},${day("2026-12-04", 1.0)}]}"""), 1)
        assertEquals(listOf(1.0, 2.0), flat.map { it.close })
        assertEquals(1, MarketData.readHistory(ok("""{"1":[{"id":1,"quotes":[${day("2026-12-04", 1.0)}]}]}"""), 1).size)
    }

    @Test fun chunksAndTheSymbolsTheRoutesTake() {
        assertEquals(listOf(50, 50, 10), (0 until 110).toList().chunked(MarketData.CHUNK).map { it.size })
        assertEquals(true, MarketData.rateable("AMZNc"))
        assertEquals(false, MarketData.rateable("USD₮0"))
        assertEquals(false, MarketData.listable("A.B"))
    }

    @Test fun theUrlRepeatsTheTickersAndTheHttpsRule() {
        val request = MarketData.Request("https://api.example.test/api", "b", "5042")
        assertEquals(
            "https://api.example.test/api/v1/rates?tickers=AMZNc%2FUSD&tickers=ABTC%2FUSD",
            MarketData.url(request, MarketData.RATES_PATH, listOf("tickers" to "AMZNc/USD", "tickers" to "ABTC/USD")),
        )
        assertEquals("https://api.example.test/api/v1/config/tokens", MarketData.url(request, MarketData.TOKENS_PATH, emptyList()))
        assertThrows(MarketData.MarketException::class.java) {
            MarketData.url(request.copy(apiBase = "http://api.example.test/api"), MarketData.RATES_PATH, emptyList())
        }
    }

    @Test fun theSummaryAndTheDisplay() {
        val points = listOf(10.0, 8.0, 12.0, 11.0).mapIndexed { index, close -> MarketData.Point(index.toLong(), close) }
        assertEquals(MarketData.Summary(8.0, 12.0, 10.0, 11.0, 10.0), MarketData.summary(points))
        assertNull(MarketData.summary(points.take(1)))
        assertEquals("48,404.9330 USD", MarketData.showPrice(48404.933))
        assertEquals("133.0865 USD", MarketData.showPrice(133.0865))
        assertEquals("0.000676473 USD", MarketData.showPrice(0.000676473))
        assertEquals("-0.40%", MarketData.showChange(-0.4))
    }

    @Test fun theHoldingsNote() {
        assertEquals("no holdings and no cash yet", HoldingsChart.note(HoldingsChart.bars(emptyList(), "0", 6)))
        assertEquals("no USD value for the holding: the SDK gives none for it", HoldingsChart.note(HoldingsChart.bars(listOf("AMZNC" to null), "0", 6)))
        assertNull(HoldingsChart.note(listOf(HoldingsChart.Bar("A", BigInteger.valueOf(100)))))
    }
}
