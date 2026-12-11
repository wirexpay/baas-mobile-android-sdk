package com.wirexapp.baas.example

import com.wirexapp.baas.cards.core.appearance.WirexAppearance
import com.wirexapp.baas.cards.core.appearance.WirexAppearanceTokens
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import com.wirexapp.baas.cards.core.appearance.WirexThemeMode

/** Outcome of merging a pasted document. */
sealed interface ConfigOutcome {
    data class Merged(val summary: String) : ConfigOutcome
    data class Rejected(val reason: String) : ConfigOutcome
}

/** Outcome of a seed link, with the reason when it was refused — the Config screen and the log show it. */
sealed interface SeedOutcome {
    data class Applied(val keys: List<String>) : SeedOutcome {
        val count: Int get() = keys.size
    }
    data class Rejected(val reason: String) : SeedOutcome
}

/**
 * Everything the example needs at runtime that a rebuild would otherwise be required to change.
 *
 * Filled on the Config screen and from a seed link. **Merge, not replace**: a key absent from a pasted
 * document keeps its previous value, so when one credential expires you
 * paste a document containing only that one. That is the whole reason this exists — `action_token`
 * lives 300 seconds, and rebuilding for each is not a workflow.
 *
 * SECURITY: in memory only. Nothing here reaches SharedPreferences, MMKV, a file or the keystore —
 * the SDK makes that promise about card values, and an example that persisted a bearer would teach
 * the opposite. Values die with the process.
 *
 * The same keys every platform's example holds.
 */
object LiveConfig {
    // Two sources: the Config screen wins over a seed link.
    private val typed = mutableMapOf<String, String>()
    private val seeded = mutableMapOf<String, String>()
    /**
     * ONE token map, because that is the contract.
     *
     * The SDK is handed one appearance and resolves no theme. A host that wants a dark palette
     * supplies a different document — so holding two maps here and picking between them was this
     * example modelling a layering the SDK does not do, and it made a partial dark map look
     * workable when nothing fills its gaps.
     */
    private val appearanceTokens = mutableMapOf<String, Any>()

    private val lock = Any()

    private val KNOWN = listOf(
        "environment", "bearer", "email", "wallet", "cardId", "chainId", "actionToken", "cardholderName", "baasApiUrl",
        // Screen-capture protection (`FLAG_SECURE`). Only `"true"` disables it; unset / anything else keeps
        // it ON — the secure default. Set it from the Config screen or a seed link to capture the
        // reveal / collect surfaces in a test.
        "disableScreenProtection",
        // Per-surface inputs a seed link may carry, so a test device needs no typing at all: the 3DS screen's
        // orchestrator URL and the Wallet screen's checkout token / estimation id / provider. Each screen
        // prefills its own field from these; the field stays editable.
        "threeDsUrl", "checkoutToken", "estimationId", "walletProvider",
        // The Trade screen: the company the login names, and the test user's key, memory only.
        "companyId", "ownerKey",
    )

    /**
     * Whether to pass `dangerouslyDisableScreenProtection = true` to the SDK. Default false (protection
     * ON); `disableScreenProtection=true` lets a test screenshot the surfaces. Never ship it on.
     */
    val isScreenProtectionDisabled: Boolean
        get() = credential("disableScreenProtection") == "true"

    fun credential(key: String): String = synchronized(lock) { typed[key] ?: seeded[key] ?: "" }

    /**
     * Writes a single key — the per-field Config screen's edit. An EMPTY value CLEARS the key, matching
     * [applyCredentials]. `notify` is false while a field is mid-edit (every keystroke) and true when
     * it loses focus, so a screen rebuilds once on blur rather than on every character.
     *
     * The value is stored without the spaces and line breaks around it: a pasted token often brings a
     * trailing newline, and the SDK then refuses the token ("Failed to parse token").
     */
    fun setCredential(key: String, value: String, notify: Boolean = true) {
        val stored = value.trim()
        val changed = synchronized(lock) {
            val before = typed[key]
            if (stored.isEmpty()) typed.remove(key) else typed[key] = stored
            before != stored.ifEmpty { null }
        }
        // On blur, not per keystroke; the key and the length, never the value.
        if (notify && changed) DiagLog.config(if (stored.isEmpty()) "cleared $key" else "set $key = ${ConfigValueLog.shown(key, stored)}")
        if (notify) notifyCredentialsChanged()
    }

    /** The SDK environment NAME the Config screen selected, defaulting to `test`. A name, never a URL. */
    val environment: String
        get() = credential("environment").ifEmpty { "test" }

    /** `test` everywhere but the production name — mirrors `exampleConfig.ts`. */
    val isTestMode: Boolean
        get() = environment != "production"

    /**
     * Applies a `wirexqa://seed?d=<base64url(JSON)>` link — the deep link the example registers — from
     * the launch intent or from text pasted into the Config screen. Returns the keys it set, or why it
     * refused: another scheme or host, no `d`, undecodable, or an `ownerKey` in it. Any other key is
     * applied, the bearer and action token included; the RN example names identity `userWallet` /
     * `userEmail`, which map to this example's `wallet` / `email`. `source` names where the link came
     * from in the log. A value typed on the Config screen wins over the link's.
     */
    fun applySeedLink(link: String, source: String = "paste"): SeedOutcome {
        val text = link.trim()
        val uri = runCatching { Uri.parse(text) }.getOrNull()
        DiagLog.link("received ${DiagLog.hostOf(text)} (${text.length} chars) source=$source")
        val outcome = seed(uri)
        DiagLog.link(
            when (outcome) {
                is SeedOutcome.Applied -> "applied ${outcome.count} values: ${outcome.keys.joinToString(",")}"
                is SeedOutcome.Rejected -> "rejected: ${outcome.reason}"
            },
        )
        return outcome
    }

    private fun seed(uri: Uri?): SeedOutcome {
        if (uri == null || uri.scheme == null) return SeedOutcome.Rejected("not a URL")
        if (uri.scheme != SEED_SCHEME) {
            return SeedOutcome.Rejected("scheme '${uri.scheme}' is not accepted by this example (accepts: $SEED_SCHEME)")
        }
        if (uri.host != "seed") return SeedOutcome.Rejected("host is '${uri.host ?: ""}', expected seed")
        val d = uri.getQueryParameter("d")?.takeIf { it.isNotEmpty() } ?: return SeedOutcome.Rejected("no d= parameter")
        val decoded = try {
            String(Base64.decode(d, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        } catch (_: IllegalArgumentException) {
            return SeedOutcome.Rejected("base64 decode failed")
        }
        val json = try {
            JSONObject(decoded)
        } catch (error: org.json.JSONException) {
            // SECURITY: never the parser's message — it quotes the decoded payload, bearer included.
            return SeedOutcome.Rejected(incompleteJson(uri.toString().length, decoded.length))
        }
        // SECURITY: a link travels in chats and QR codes, and a key never expires; refuse the whole link.
        if (json.has("ownerKey")) return SeedOutcome.Rejected("a seed link never carries ownerKey: type it on the Config screen")
        val applied = mutableListOf<String>()
        for (rawKey in json.keys()) {
            val value = json.optString(rawKey)
            if (value.isEmpty()) continue
            val key = SEED_ALIASES[rawKey] ?: rawKey
            synchronized(lock) { seeded[key] = value }
            applied += key
        }
        notifyCredentialsChanged()
        return SeedOutcome.Applied(applied)
    }

    /** The one scheme this example registers; the RN and Flutter examples each add their own. */
    private const val SEED_SCHEME = "wirexqa"

    private fun incompleteJson(linkChars: Int, jsonChars: Int) =
        "JSON parse failed: the link looks cut short ($linkChars chars, $jsonChars decoded) — copy the whole link again"

    private val SEED_ALIASES = mapOf("userWallet" to "wallet", "userEmail" to "email")

    /** Clears what the Config screen and seed links set. */
    fun resetCredentials() {
        synchronized(lock) {
            typed.clear()
            seeded.clear()
        }
        WalletLogin.forget()
        notifyCredentialsChanged()
    }

    fun applyCredentials(json: String): ConfigOutcome {
        val parsed = parse(json) ?: return ConfigOutcome.Rejected("not valid JSON")
        val applied = mutableListOf<String>()
        val cleared = mutableListOf<String>()
        val unknown = mutableListOf<String>()

        synchronized(lock) {
            for (key in parsed.keys()) {
                if (key !in KNOWN) { unknown += key; continue }
                val value = parsed.optString(key)
                // An EMPTY string clears the key — see LiveConfig.swift for why this is not the
                // same as omitting it.
                if (value.isEmpty()) {
                    typed.remove(key)
                    cleared += key
                    continue
                }
                typed[key] = value
                applied += key
            }
        }

        if (applied.isEmpty() && cleared.isEmpty() && unknown.isEmpty()) {
            return ConfigOutcome.Rejected("no recognised keys")
        }
        var summary = "merged: ${applied.sorted().joinToString(", ")}"
        if (cleared.isNotEmpty()) summary += " · CLEARED: ${cleared.sorted().joinToString(", ")}"
        // Named rather than ignored: a typo in a key would otherwise look like a successful paste.
        if (unknown.isNotEmpty()) summary += " · IGNORED unknown: ${unknown.sorted().joinToString(", ")}"
        return ConfigOutcome.Merged(summary)
    }

    /**
     * Per-key presence, and for JWTs whether they are still valid. The expiry check is the point: an
     * expired `action_token` and a missing one fail identically at the API, and knowing which is the
     * difference between pasting a new token and hunting a bug.
     */
    fun credentialsStatus(): String =
        listOf("bearer", "actionToken", "ownerKey", "companyId", "cardId", "chainId", "cardholderName", "email", "wallet").joinToString("\n") { key ->
            val value = credential(key)
            when {
                value.isEmpty() -> "$key: —"
                // The key's address, never the key.
                key == "ownerKey" -> "$key: " + (TestSigner.fromHex(value)?.let { "set, address ${it.address}" } ?: "NOT a valid key")
                else -> {
                    val expiry = jwtExpirySeconds(value)
                    if (expiry == null) {
                        "$key: set"
                    } else {
                        val remaining = expiry - System.currentTimeMillis() / 1000
                        if (remaining > 0) "$key: valid ${remaining}s" else "$key: EXPIRED ${-remaining}s ago"
                    }
                }
            }
        }

    fun applyAppearance(json: String): ConfigOutcome {
        val parsed = parse(json) ?: return ConfigOutcome.Rejected("not valid JSON")
        synchronized(lock) {
            for (key in parsed.keys()) appearanceTokens[key] = parsed.get(key)
        }
        notifyAppearanceChanged()
        return ConfigOutcome.Merged("merged: ${parsed.keys().asSequence().sorted().joinToString(", ")}")
    }

    fun resetAppearance() {
        synchronized(lock) {
            appearanceTokens.clear()
        }
        notifyAppearanceChanged()
    }

    /**
     * The HOST picks; the SDK draws what it is given.
     *
     * One document, handed over as-is. Which document that is, is the host's decision — this example
     * swaps it when the theme changes, in `AppearanceScreen`, because that is where a host's design
     * system would do it. Noticing the device flipped belongs to the application, not to a card SDK.
     */
    fun appearance(context: android.content.Context): WirexAppearance {
        val dark = isDarkMode(context)
        val tokens = synchronized(lock) { appearanceTokens.toMap() }
        // Through the SDK's own reader rather than a copy of it. `WirexAppearanceTokens` is public in
        // core precisely so a host with a JSON token map does not write this mapping again, and so
        // that what a numerically-typed token holding a string means is decided in one place.
        return WirexAppearanceTokens.appearance(
            tokens = tokens,
            mode = if (dark) WirexThemeMode.DARK else WirexThemeMode.LIGHT,
        )
    }

    /** Replaces the map outright. What a preset button does — a merge would leave the last one on. */
    fun setAppearance(tokens: Map<String, Any>) {
        synchronized(lock) {
            appearanceTokens.clear()
            appearanceTokens.putAll(tokens)
        }
        notifyAppearanceChanged()
    }

    // ── Change broadcast ────────────────────────────────────────────────────────

    private val listeners = mutableListOf<() -> Unit>()

    /**
     * Notified whenever the appearance or the theme selection changes.
     *
     * The Appearance screen restyles BOTH surfaces, which is the invariant worth watching: a restyle
     * must never clear the collect form or unmask a reveal row.
     */
    fun onAppearanceChanged(listener: () -> Unit) = synchronized(lock) { listeners += listener }

    private val credentialsListeners = mutableListOf<() -> Unit>()

    /**
     * Notified whenever a credential / identity value changes, so a screen can rebuild. Separate from
     * [onAppearanceChanged]: a credential change may have to rebuild a session or a form, an
     * appearance change must never do either.
     */
    fun onCredentialsChanged(listener: () -> Unit) = synchronized(lock) { credentialsListeners += listener }

    fun notifyCredentialsChanged() {
        val snapshot = synchronized(lock) { credentialsListeners.toList() }
        snapshot.forEach { it() }
    }

    /** The host's light / dark / system choice, shared by every screen. */
    /**
     * Whether the DEVICE is dark. Nothing else decides.
     *
     * The example used to carry its own LIGHT/DARK/SYSTEM selection, and the Appearance screen had three
     * buttons for it. That put a theme vocabulary on screen the SDK does not have: it resolves no
     * theme and holds no palette — it draws the one complete document it is handed. A control the SDK
     * cannot honour teaches a partner the wrong contract, so the OS decides and the example swaps the
     * document.
     */
    fun isDarkMode(context: android.content.Context): Boolean =
        (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun notifyAppearanceChanged() {
        val snapshot = synchronized(lock) { listeners.toList() }
        snapshot.forEach { it() }
    }

    private fun parse(json: String): JSONObject? =
        runCatching { JSONObject(json.trim()) }.getOrNull()

    /**
     * `exp` from an unverified JWT payload. The signature is NOT checked and must not be: this is a
     * convenience for the operator, and the server is the only thing entitled to trust a token.
     *
     * `android.util.Base64`, not `java.util.Base64` — the latter is API 26+ and this example builds
     * against the SDK's API 23 floor.
     */
    private fun jwtExpirySeconds(token: String): Long? {
        val segments = token.split('.')
        if (segments.size != 3) return null
        return runCatching {
            val decoded = android.util.Base64.decode(
                segments[1],
                android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
            )
            JSONObject(String(decoded)).optLong("exp").takeIf { it > 0 }
        }.getOrNull()
    }
}

/** What a Config value looks like in the log. A key shows its form only, a bearer its claims, any other value
 *  itself with addresses and long tokens cut; spaces around a value are flagged, since they break a paste. */
object ConfigValueLog {
    /** Unix seconds as ISO 8601 in UTC. java.time needs API 26, and the example runs from API 23. */
    private fun isoUtc(seconds: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(seconds * 1000))

    fun shown(key: String, value: String): String {
        val trimmed = value.trim()
        val spaces = if (trimmed == value) "" else " (spaces around the value)"
        val lower = key.lowercase()
        if ("ownerkey" in lower || "privatekey" in lower) {
            val hex = Regex("^(0x)?[0-9a-fA-F]{64}$").matches(trimmed)
            return "<${value.length} chars, ${if (hex) "64 hex" else "NOT 64 hex"}${if (trimmed.startsWith("0x")) ", 0x" else ""}>$spaces"
        }
        if ("bearer" in lower || "actiontoken" in lower) {
            val parts = trimmed.split('.')
            if (parts.size == 3) {
                try {
                    val claims = org.json.JSONObject(String(android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)))
                    val exp = claims.optLong("exp", 0L).takeIf { it > 0 }?.let(::isoUtc) ?: "?"
                    return "<jwt ${value.length} chars iss=${claims.optString("iss", "?")} company=${claims.optString("company_id", "-")} " +
                        "chain=${claims.optString("chain_id", "-")} exp=$exp>$spaces"
                } catch (_: Exception) {}
            }
            return "<${value.length} chars, not a JWT>$spaces"
        }
        // A checkout token is a secret whatever its shape: its length only.
        if ("checkouttoken" in lower) return "<${value.length} chars>$spaces"
        // The 3DS URL carries the backend's session in its query: its origin only, as the 3DS screen logs it.
        if ("threedsurl" in lower) {
            val origin = runCatching { java.net.URI(trimmed) }.getOrNull()?.takeIf { it.scheme != null && it.host != null }
            return "${origin?.let { "${it.scheme}://${it.host}" } ?: "<not a url>"} (${value.length} chars)$spaces"
        }
        // Personal data: its length only.
        if ("email" in lower || "cardholder" in lower) return "<${value.length} chars>$spaces"
        val shown = trimmed
            .replace(Regex("0x[0-9a-fA-F]{40}")) { "${it.value.take(6)}…${it.value.takeLast(4)}" }
            .replace(Regex("[A-Za-z0-9+/_=-]{48,}")) { "<token ${it.value.length} chars>" }
        return "\"$shown\"$spaces"
    }
}
