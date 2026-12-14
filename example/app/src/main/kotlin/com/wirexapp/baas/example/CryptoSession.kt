package com.wirexapp.baas.example

import com.wirexapp.baas.cards.core.logging.WirexLogLevel
import com.wirexapp.baas.cards.core.logging.WirexLogging
import com.wirexapp.baas.crypto.WirexCrypto
import com.wirexapp.baas.crypto.WirexSendQuote

/** The one [WirexCrypto] the Crypto screen uses, made from the config as [TradeSession] makes its trade, with the same
 *  signer and bearer. It is rebuilt when the environment, the chain, the signer, the company, the host, the bearer or
 *  the config's gaps change; its token provider keeps the config's values of that moment. */
class CryptoSession {

    private var key: List<String?>? = null

    var crypto: WirexCrypto? = null
        private set

    /** Why there is no crypto surface, or null when there is one. */
    var problem: String? = null
        private set

    /** True when the surface reads only: a pasted bearer and no key. */
    var readOnly: Boolean = false
        private set

    /** The environment the surface was built for. The caps read it, not the config, which can change while a call runs. */
    var environment: String = "test"
        private set

    /** The config's values the surface's bearer comes from. */
    var snapshot: WalletLogin.Snapshot = WalletLogin.Snapshot.current()
        private set

    /** Reads the config again. True when the surface was rebuilt, so the screen clears what the old one showed. */
    fun refresh(): Boolean {
        val environment = LiveConfig.environment
        val identity = TradeIdentity.current()
        val missing = TradeSession.problems(environment, identity)
        val values = WalletLogin.Snapshot.current()
        // The company, the host and the bearer the token provider keeps are part of the key, as for the trade.
        val next = TradeSession.keyOf(environment, identity, missing, values)
        if (next == key) return false
        key = next
        this.environment = environment
        snapshot = values
        crypto = null
        problem = missing
        readOnly = identity.readOnly
        if (problem != null) return true
        try {
            crypto = WirexCrypto.create(
                environment = environment,
                chainId = identity.chainId,
                tokenProvider = { WalletLogin.bearer(values) },
                signer = requireNotNull(identity.signer),
                logging = WirexLogging(WirexLogLevel.DEBUG, ConsoleLogSink),
            )
        } catch (failure: Exception) {
            problem = TradeFormat.describe(failure)
        }
        return true
    }
}

/** The quotes this screen made, in memory only, so a pending row can find its own. A row carries no `sendId`, so the
 *  match is the quote's `requestHash` against the row's `hash`, in lower case. */
class HeldQuotes {

    private val quotes = mutableListOf<WirexSendQuote>()

    /** Holds [quote], replacing one with the same `sendId`. */
    fun hold(quote: WirexSendQuote) {
        quotes.removeAll { it.sendId == quote.sendId }
        quotes += quote
    }

    fun clear() = quotes.clear()

    /** The held quote whose `requestHash` is [hash], or null. */
    fun forHash(hash: String): WirexSendQuote? = quotes.firstOrNull { it.requestHash.lowercase() == hash.lowercase() }
}
