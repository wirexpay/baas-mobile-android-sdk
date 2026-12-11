package com.wirexapp.baas.example

import com.wirexapp.baas.cards.core.logging.WirexLogLevel
import com.wirexapp.baas.cards.core.logging.WirexLogging
import com.wirexapp.baas.trade.WirexTrade
import com.wirexapp.baas.trade.WirexTradeSigner

/** The one [WirexTrade] the screen uses, made from the config. It is rebuilt when the environment, the chain or the
 *  signer changes; the bearer is read on every request, so a new one needs no rebuild. With a pasted bearer and no
 *  key the trade reads only. */
class TradeSession {

    private var key: List<String?>? = null

    var trade: WirexTrade? = null
        private set

    /** Why there is no trade, or null when there is one. */
    var problem: String? = null
        private set

    /** True when the trade reads only: a pasted bearer and no key. */
    var readOnly: Boolean = false
        private set

    /** The environment the trade was built for. The caps read it, not the config, which can change while a call runs. */
    var environment: String = "test"
        private set

    /** Reads the config again. True when the trade was rebuilt, so the screen clears what the old one showed. */
    fun refresh(): Boolean {
        val environment = LiveConfig.environment
        val identity = TradeIdentity.current()
        val missing = problems(environment, identity)
        // The company and the host the login names are part of the key: what a screen shows belongs to them too.
        val next = listOf(
            environment, identity.chainId, identity.signer?.address, identity.readOnly.toString(), missing,
            LiveConfig.credential("companyId"), LiveConfig.credential("baasApiUrl").trim(),
        )
        if (next == key) return false
        key = next
        this.environment = environment
        trade = null
        problem = missing
        readOnly = identity.readOnly
        if (problem != null) return true
        try {
            trade = WirexTrade.create(
                environment = environment,
                chainId = identity.chainId,
                tokenProvider = { WalletLogin.bearer() },
                signer = requireNotNull(identity.signer),
                logging = WirexLogging(WirexLogLevel.DEBUG, ConsoleLogSink),
            )
        } catch (failure: Exception) {
            problem = TradeFormat.describe(failure)
        }
        return true
    }

    internal companion object {
        /** What the config still lacks for a trade or a send, one line each, or null when nothing. */
        fun problems(environment: String, identity: TradeIdentity, credential: (String) -> String = LiveConfig::credential): String? {
            val list = mutableListOf<String>()
            if (environment != "production" && environment != "test") list += "environment: production or test"
            if (identity.chainId.isEmpty()) list += "chainId: 8453 for Base, 5042 for Arc, or a bearer that names it"
            if (!identity.bearerPasted && credential("companyId").isEmpty()) list += "companyId: needed for the login"
            if (identity.signer == null) {
                list += if (credential("ownerKey").isEmpty()) {
                    "ownerKey or bearer: the key signs; a bearer alone reads"
                } else {
                    "ownerKey: a 32-byte hex private key"
                }
            }
            return list.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
    }
}

/** The example's [TestSigner] as the SDK takes a host signer; `WirexCrypto` takes the same interface. */
internal class HostSigner(private val signer: TestSigner) : WirexTradeSigner {
    override val address: String = signer.address

    override suspend fun signPersonal(hash: ByteArray): ByteArray = signer.signPersonal(hash)
}
