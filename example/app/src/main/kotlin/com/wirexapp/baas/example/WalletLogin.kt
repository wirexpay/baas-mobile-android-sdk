package com.wirexapp.baas.example

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Why the example has no bearer. The message never carries a value. */
class LoginException(message: String) : Exception(message)

/**
 * The bearer for the Trade and Crypto screens: a pasted `bearer` wins, otherwise a wallet-signature login with
 * `ownerKey`. The minted tokens stay in memory, one per login scope, until a minute before each expires.
 */
object WalletLogin {

    private const val TEMPLATE = "I, owner of account %s confirm that I request access token for company %s on chain %s at %d"

    /** The Config screen's values a bearer comes from, taken at one moment. */
    data class Snapshot(
        val environment: String,
        val bearer: String,
        val ownerKey: String,
        val companyId: String,
        val chainId: String,
        val baasApiUrl: String,
    ) {
        companion object {
            fun current(): Snapshot = Snapshot(
                LiveConfig.environment, LiveConfig.credential("bearer"), LiveConfig.credential("ownerKey"),
                LiveConfig.credential("companyId"), LiveConfig.credential("chainId"), LiveConfig.credential("baasApiUrl"),
            )
        }
    }

    private data class Minted(val token: String, val expiresAt: Long)

    private val mutex = Mutex()
    // One token per login scope, so a trade or a send of one config never evicts the bearer of another that still runs.
    private val minted = java.util.concurrent.ConcurrentHashMap<List<String>, Minted>()

    /** The signer `ownerKey` makes, or null when it is empty or not a key. */
    fun signer(): TestSigner? = LiveConfig.credential("ownerKey").takeIf { it.isNotEmpty() }?.let(TestSigner::fromHex)

    /** The exact login message the backend rebuilds and checks. */
    fun message(owner: String, companyId: String, chainId: String, nonce: Long): String =
        String.format(java.util.Locale.ROOT, TEMPLATE, owner, companyId, chainId, nonce)

    /** The bearer the Config screen gives now, for a call outside the SDK surfaces, such as Sign in. */
    suspend fun bearer(): String = bearer(Snapshot.current())

    /** The bearer of one [snapshot]. A `WirexTrade` or `WirexCrypto` keeps the one of the snapshot it was built from,
     *  so a call that still runs after a Config change never sends the new config's bearer to the old one's host. */
    suspend fun bearer(snapshot: Snapshot): String {
        snapshot.bearer.takeIf { it.isNotEmpty() }?.let { return it }
        // One login at a time: a call that waits finds the token the first one minted.
        return mutex.withLock { minted(snapshot) }
    }

    fun forget() {
        minted.clear()
    }

    /** When the minted bearer of the config as it stands expires, Unix seconds, or null with none or a pasted one. */
    fun expiresAt(): Long? {
        val snapshot = Snapshot.current()
        if (snapshot.bearer.isNotEmpty()) return null
        val scope = runCatching { scopeOf(snapshot) }.getOrNull() ?: return null
        return minted[scope]?.expiresAt?.takeIf { it > 0 }
    }

    private fun scopeOf(snapshot: Snapshot): List<String>? {
        val signer = TestSigner.fromHex(snapshot.ownerKey) ?: return null
        return listOf(snapshot.environment, snapshot.chainId, snapshot.companyId, signer.address, loginUrl(snapshot.baasApiUrl))
    }

    private suspend fun minted(snapshot: Snapshot): String {
        if (snapshot.ownerKey.isEmpty()) throw LoginException("no bearer and no ownerKey: set one on the Config screen")
        val signer = TestSigner.fromHex(snapshot.ownerKey) ?: throw LoginException("ownerKey is not a 32-byte secp256k1 key")
        val companyId = snapshot.companyId.ifEmpty { throw LoginException("companyId is required for the login") }
        val chainId = snapshot.chainId.ifEmpty { throw LoginException("chainId is required for the login") }
        // SECURITY: the host is checked before the cache, so an empty or plain-http field is reported, and it is part
        // of the scope, so a bearer minted on one host is never sent to another.
        val url = loginUrl(snapshot.baasApiUrl)
        val scope = listOf(snapshot.environment, chainId, companyId, signer.address, url)
        val now = System.currentTimeMillis() / 1000
        minted[scope]?.takeIf { it.expiresAt - 60 > now }?.let { return it.token }

        val nonce = now
        val signature = TestSigner.toHex(signer.signText(message(signer.address, companyId, chainId, nonce)))
        val body = JSONObject()
            .put("owner_address", signer.address)
            .put("message_signature", signature)
            .put("nonce", nonce)
            .toString()
        val reply = post(url, body, companyId, chainId)
        val token = reply.optString("access_token").ifEmpty { throw LoginException("login answered no access_token") }
        minted[scope] = Minted(token, reply.optLong("expires_at"))
        DiagLog.config("login: bearer minted from ownerKey (${token.length} chars)")
        return token
    }

    /** The login route on the BaaS API URL of the Config screen, the host only, as on every platform. */
    internal fun loginUrl(typedHost: String): String {
        val typed = typedHost.trim().trimEnd('/')
        if (typed.isEmpty()) throw LoginException("set the BaaS API URL on the Config screen")
        if (!typed.startsWith("https://")) throw LoginException("the API host must be https")
        return "$typed/api/v1/user/authorize"
    }

    private suspend fun post(url: String, body: String, companyId: String, chainId: String): JSONObject = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("X-Company-Id", companyId)
            connection.setRequestProperty("X-Chain-Id", chainId)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            if (status !in 200..299) {
                // The reason name only; the reply's message can quote the request.
                val reason = json.optString("error_reason").ifEmpty { "no reason" }
                throw LoginException("login refused: HTTP $status, $reason")
            }
            json
        } finally {
            connection.disconnect()
        }
    }
}
