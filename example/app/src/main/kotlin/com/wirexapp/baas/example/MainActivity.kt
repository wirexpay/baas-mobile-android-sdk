package com.wirexapp.baas.example

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.wirexapp.baas.cards.core.logging.WirexLogLevel
import com.wirexapp.baas.cards.core.logging.WirexLogSink

/**
 * A list of eight screens, the same set every platform has: **Config**, **Reveal**, **Collect**, **3DS**,
 * **Wallet**, **Appearance**, **Trade**, **Crypto**. A tap on a row opens that screen; the Up arrow and
 * Back return to the list.
 *
 * A list rather than a bottom bar: eight buttons do not fit across a phone. Plain views and the AppCompat
 * `Toolbar` rather than Material or Compose navigation: those would be dependencies this example does not
 * otherwise need, and the point of the screen is the SDK's own views, not the chrome around them.
 *
 * Each screen is built once and kept. Rebuilding on every open would drop what the user has typed into
 * the collect form, and losing a half-entered card by going back to the list and in again is the worst
 * possible demonstration of a card-entry SDK.
 */
class MainActivity : AppCompatActivity() {

    private val credentials = HostCredentialProvider()

    private lateinit var container: FrameLayout
    private lateinit var toolbar: Toolbar
    private lateinit var list: View
    private lateinit var reveal: RevealScreen
    private lateinit var threeDS: ThreeDSScreen
    private lateinit var walletLaunch: com.wirexapp.wallet.example.LaunchScreen
    private val screens = mutableListOf<Screen>()

    /** A screen of the example: its name, its row on the list, and its content. */
    private class Screen(val name: String, val title: String, val detail: String, val content: View)

    /** Back returns to the list while a screen is open; on the list, Back leaves the app as usual. */
    private val backToList = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showList()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.start(this)

        // A `wirexqa://seed?d=<base64url(JSON)>` deep link prefills the Config, so a test device is set
        // up without typing. Applied before the screens configure, so the first configure
        // sees it. The example keeps every value in memory only; nothing is persisted.
        applySeedLink(intent)

        reveal = RevealScreen(this, credentials)
        threeDS = ThreeDSScreen(this)
        setContentView(buildLayout())
        setSupportActionBar(toolbar)
        onBackPressedDispatcher.addCallback(this, backToList)
        showList()
    }

    override fun onSupportNavigateUp(): Boolean {
        showList()
        return true
    }

    override fun onStart() {
        super.onStart()
        DiagLog.app("foreground")
    }

    override fun onStop() {
        DiagLog.app("background")
        super.onStop()
    }

    override fun onDestroy() {
        reveal.release()
        threeDS.release()
        super.onDestroy()
    }

    /**
     * The wallet checkout's Custom Tab returns through an https App Link. `singleTask` (see the manifest)
     * delivers it here on the running instance rather than a new one, so the launch screen can read the
     * `estimation_id` / `outcome` it carries.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.dataString
            if (data != null && data.startsWith("wirexqa://seed")) {
                applySeedLink(intent)
            } else {
                data?.let {
                    DiagLog.link("received ${DiagLog.hostOf(it)} (${it.length} chars) source=intent (wallet return)")
                    walletLaunch.onReturn(it)
                }
            }
        }
    }

    /**
     * Reads a `wirexqa://seed?d=<base64url(JSON)>` deep link into [LiveConfig] — any parameter, the
     * bearer and action token included. A real integration mints those from its own auth; this only
     * saves typing on a test device. The native / RN / Flutter examples name identity `userWallet` /
     * `userEmail`; those map to this example's `wallet` / `email` so one seed link works everywhere.
     */
    private fun applySeedLink(intent: Intent?) {
        intent?.data?.let { LiveConfig.applySeedLink(it.toString(), source = "intent") }
    }

    private fun buildLayout(): View {
        container = FrameLayout(this)

        // Config is first: a per-field editor over LiveConfig, the single store the surfaces read. It
        // returns its own keyboard-aware scroller, so it is added directly rather than wrapped again.
        addScreen("config", "Config", "Environment, bearer, owner key, seed link", ConfigScreen(this).build())
        // Each screen wraps its own content in a scroller, so the keyboard handling belongs to the
        // screen that has fields rather than to the container.
        addScreen("reveal", "Reveal", "Card details in protected rows", Ui.scroller(this, reveal.build()) { currentFocus })
        addScreen(
            "collect", "Collect", "A card typed into the SDK's form",
            Ui.scroller(this, CollectScreen(this, credentials).build()) { currentFocus },
        )
        // Not in a scroller: the step-up view fills the screen.
        addScreen("threeds", "3DS", "A 3-D Secure step-up", threeDS.build())
        // Wallet top-up (Apple Pay / Google Pay). Part of the same SDK artifact; it resolves the
        // environment name selected on the Config screen on every use. The checkout opens top-level in a
        // Chrome Custom Tab — Google Pay validates the hosting app's package, which a WebView cannot
        // satisfy — and returns through the https App Link handled in onNewIntent.
        walletLaunch = com.wirexapp.wallet.example.LaunchScreen(
            this,
            com.wirexapp.wallet.example.AppConfig.load(this),
        )
        addScreen("wallet", "Wallet", "Top-up through the hosted checkout", Ui.scroller(this, walletLaunch.build()) { currentFocus })
        addScreen(
            "appearance", "Appearance", "Colors and fonts of Reveal and Collect",
            Ui.scroller(this, AppearanceScreen(this).build()) { currentFocus },
        )
        addScreen("trade", "Trade", "Account, catalog, quote, trade, orders", Ui.scroller(this, TradeScreen(this).build()) { currentFocus })
        addScreen("crypto", "Crypto", "Balances, sends, deposit addresses", Ui.scroller(this, CryptoScreen(this).build()) { currentFocus })
        list = buildList()
        container.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        toolbar = Toolbar(this)

        var lastImeBottom = 0
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Edge to edge from Android 15: the system bars, the cutout and the keyboard pad the screen.
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                // The keyboard's edges, for the log: insets fire on every layout pass, so only a change counts.
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                if (ime != lastImeBottom) {
                    DiagLog.kbd(if (ime > 0) "shown (${ime}px)" else "hidden")
                    lastImeBottom = ime
                }
                WindowInsetsCompat.CONSUMED
            }
            addView(toolbar, Ui.matchWidth())
            addView(
                container,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                ).apply { weight = 1f },
            )
        }
    }

    private fun addScreen(name: String, title: String, detail: String, content: View) {
        content.visibility = View.GONE
        container.addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        screens += Screen(name, title, detail, content)
    }

    /** The first screen: a row for each screen, in three groups. */
    private fun buildList(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        for ((group, names) in GROUPS) {
            column.addView(
                TextView(this).apply {
                    text = group
                    textSize = 13f
                    alpha = 0.7f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(dp(4), dp(16), 0, dp(2))
                },
                Ui.matchWidth(),
            )
            for (name in names) column.addView(row(screens.first { it.name == name }), Ui.matchWidth())
        }
        return ScrollView(this).apply { addView(column, Ui.matchWidth()) }
    }

    private fun row(screen: Screen): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(10), dp(4), dp(10))
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        setOnClickListener { show(screen) }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = screen.title
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = screen.detail
                    textSize = 13f
                    alpha = 0.7f
                })
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply { weight = 1f },
        )
        addView(TextView(context).apply {
            text = "›"
            textSize = 22f
            alpha = 0.5f
        })
    }

    private fun show(screen: Screen) {
        DiagLog.app("screen: ${screen.title}")
        list.visibility = View.GONE
        for (each in screens) each.content.visibility = if (each === screen) View.VISIBLE else View.GONE
        supportActionBar?.title = screen.title
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        backToList.isEnabled = true
    }

    private fun showList() {
        // A keyboard left open by a screen's field would cover the list.
        currentFocus?.let { focused ->
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        if (screens.any { it.content.visibility == View.VISIBLE }) DiagLog.app("screen: list")
        for (each in screens) each.content.visibility = View.GONE
        list.visibility = View.VISIBLE
        supportActionBar?.title = "Wirex SDK"
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        backToList.isEnabled = false
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        /** The list's groups and the screens in each, by name. */
        val GROUPS = listOf(
            "Setup" to listOf("config"),
            "Cards" to listOf("reveal", "collect", "threeds", "wallet", "appearance"),
            "Trade and Crypto" to listOf("trade", "crypto"),
        )
    }
}

/**
 * Sends the SDK's diagnostics to logcat and to the Config screen's [DiagLog].
 *
 * Worth having in the example precisely because of what is NOT in it: everything reaching a sink has
 * already been through the redactor, and the collect surface's own log lines carry a profile name and
 * a brand — never a field value. `adb logcat -s WirexSdk` while typing a card is the cheapest way to
 * see that for yourself; "Share log" on the Config screen is the way without adb.
 */
object ConsoleLogSink : WirexLogSink {
    override fun write(level: WirexLogLevel, event: String, fields: Map<String, String>) {
        val rendered = fields.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" }
        DiagLog.sdk("${level.name.lowercase()} $event $rendered".trimEnd())
        android.util.Log.println(
            when (level) {
                WirexLogLevel.ERROR -> android.util.Log.ERROR
                WirexLogLevel.WARN -> android.util.Log.WARN
                WirexLogLevel.INFO -> android.util.Log.INFO
                WirexLogLevel.DEBUG -> android.util.Log.DEBUG
            },
            "WirexSdk",
            "$event $rendered",
        )
    }
}
