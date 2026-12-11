package com.wirexapp.baas.example

import com.wirexapp.baas.trade.WirexTradeSigner
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * What a pasted bearer says about its user: the owner, the main account, the chain, the company and the expiry.
 * The example reads the token's payload for convenience only. The server checks the token, and the example never
 * shows or logs the token itself.
 */
data class BearerClaims(
    val owner: String?,
    val account: String?,
    val chainId: String?,
    val companyId: String?,
    /** Unix seconds. */
    val expiresAt: Long?,
) {
    companion object {
        private val ADDRESS = Regex("^0x[0-9a-fA-F]{40}$")
        private val DIGITS = Regex("^[0-9]+$")
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        /** The claims of a JWT's payload, or null when [bearer] is not a JWT with a JSON payload. */
        fun of(bearer: String): BearerClaims? {
            val parts = bearer.split('.')
            if (parts.size != 3) return null
            val bytes = base64Url(parts[1]) ?: return null
            val json = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return null
            fun text(key: String): String? =
                json.opt(key)?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf { it.isNotEmpty() }
            return BearerClaims(
                owner = text("user_address")?.takeIf(ADDRESS::matches),
                account = text("user_account_address")?.takeIf(ADDRESS::matches),
                chainId = text("chain_id")?.takeIf(DIGITS::matches),
                companyId = text("company_id"),
                expiresAt = json.optLong("exp", 0L).takeIf { it > 0 },
            )
        }

        /** RFC 4648 base64url, with or without padding, or null when [text] is not base64url. */
        fun base64Url(text: String): ByteArray? {
            val clean = text.trimEnd('=')
            if (clean.length % 4 == 1) return null
            val out = ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (char in clean) {
                val value = ALPHABET.indexOf(char)
                if (value < 0) return null
                buffer = ((buffer shl 6) or value) and 0xFFFFFF
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer shr bits) and 0xFF)
                }
            }
            return out.toByteArray()
        }
    }
}

/**
 * The signer of a session with a bearer and no key. It has the bearer owner's address, so the SDK's reads find that
 * user's accounts. It refuses to sign: the set-up, a trade and a send need `ownerKey`.
 */
internal class ReadOnlySigner(override val address: String) : WirexTradeSigner {
    override suspend fun signPersonal(hash: ByteArray): ByteArray = throw IllegalStateException(TradeIdentity.READ_ONLY)
}

/**
 * Who the Trade and Crypto screens act as, from the Config screen. `ownerKey` signs. With no key, a pasted bearer reads
 * as its owner. The chain is the Config screen's, else the bearer's.
 */
internal data class TradeIdentity(
    /** Null when the config has no usable key and no bearer. */
    val signer: WirexTradeSigner?,
    val readOnly: Boolean,
    val chainId: String,
    val claims: BearerClaims?,
    val bearerPasted: Boolean,
) {
    /** The status lines: who signs or reads, and the pasted bearer. An address shows; a key or a token never does. */
    fun summary(nowSeconds: Long = System.currentTimeMillis() / 1000): List<String> {
        val lines = mutableListOf<String>()
        signer?.let { lines += if (readOnly) "read-only as ${it.address}" else "signs as ${it.address}" }
        if (!bearerPasted) {
            lines += "bearer from the login with ownerKey"
            return lines
        }
        val pasted = claims ?: return lines + "bearer pasted; it is not a JWT, so the example reads nothing from it"
        lines += buildString {
            append("bearer pasted")
            pasted.expiresAt?.let {
                val minutes = (it - nowSeconds) / 60
                append(if (minutes > 0) " · expires in ${minutes / 60} h ${minutes % 60} min" else " · EXPIRED: paste a new one")
            }
        }
        val owner = pasted.owner
        if (owner != null && signer != null && !owner.equals(signer.address, ignoreCase = true)) {
            lines += "the key is not this bearer's owner ($owner): a trade fails with signer_mismatch"
        }
        pasted.chainId?.let { if (it != chainId) lines += "the bearer is for chain $it, not $chainId" }
        return lines
    }

    companion object {
        const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"
        const val READ_ONLY = "read-only: the set-up, a trade and a send need ownerKey on the Config screen"

        fun current(): TradeIdentity = from(LiveConfig::credential)

        fun from(credential: (String) -> String): TradeIdentity {
            val key = credential("ownerKey")
            val bearer = credential("bearer")
            val claims = bearer.takeIf { it.isNotEmpty() }?.let(BearerClaims::of)
            val signer: WirexTradeSigner? = when {
                key.isNotEmpty() -> TestSigner.fromHex(key)?.let(::HostSigner)
                bearer.isNotEmpty() -> ReadOnlySigner(claims?.owner ?: ZERO_ADDRESS)
                else -> null
            }
            val chainId = credential("chainId").ifEmpty { claims?.chainId.orEmpty() }
            return TradeIdentity(signer, key.isEmpty() && bearer.isNotEmpty(), chainId, claims, bearer.isNotEmpty())
        }
    }
}
