package com.wirexapp.baas.example

import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * When the Trade screen's open orders read again. The list has its own state, apart from the screen's one call at a
 * time: it reads while Execute or Resume runs, so an order shows each status without a tap. Main thread only.
 */
class OpenOrdersRefresh {

    /** A read runs now. */
    var isLoading: Boolean = false
        private set
    private var again = false
    private var listed = 0
    private var lastLine: String? = null

    /** True when a read may start now. While one runs, it asks for one more after it and answers false. */
    fun begin(): Boolean {
        if (isLoading) {
            again = true
            return false
        }
        isLoading = true
        return true
    }

    /**
     * The read ended: [listed] is how many orders it showed, or null when it failed and the list stays as it was.
     * True when something asked for a read while this one ran: the caller starts it.
     */
    fun end(listed: Int?): Boolean {
        isLoading = false
        if (listed != null) this.listed = listed
        val asked = again
        again = false
        return asked
    }

    /** A timed read is due: no read runs, and the list shows an order or a trade runs. */
    fun isDue(tradeRunning: Boolean): Boolean = !isLoading && (listed > 0 || tradeRunning)

    /** [line] for the log, or null when it is the line logged last. [force] logs it anyway: a tap. */
    fun logLine(line: String, force: Boolean = false): String? {
        if (!force && line == lastLine) return null
        lastLine = line
        return line
    }

    /** A new config: the old list and its last log line are gone. A read that runs goes on. */
    fun reset() {
        listed = 0
        lastLine = null
    }

    companion object {
        /** How often the list reads while it shows an order or a trade runs. */
        const val INTERVAL_MS = 5_000L

        /** `HH:mm:ss` of [at], local time unless [calendar] says otherwise. */
        fun clock(at: Date, calendar: Calendar = Calendar.getInstance()): String {
            calendar.time = at
            return String.format(
                Locale.US, "%02d:%02d:%02d",
                calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), calendar.get(Calendar.SECOND),
            )
        }

        /** The line under the button after a read: how many orders, and when. */
        fun readLine(listed: Int, at: Date, calendar: Calendar = Calendar.getInstance()): String =
            "${if (listed == 0) "no open orders" else "$listed open"} · read ${clock(at, calendar)}"
    }
}
