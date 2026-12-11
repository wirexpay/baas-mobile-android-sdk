package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * When the Trade screen's open orders read again: one read at a time, a timed read only when it can show something
 * new, and a log line only when the list changed.
 */
class OpenOrdersRefreshTest {

    @Test fun oneReadAtATimeAndOneMoreAfterItWhenAskedWhileItRan() {
        val refresh = OpenOrdersRefresh()
        assertTrue(refresh.begin())
        assertTrue(refresh.isLoading)
        assertFalse(refresh.begin())
        assertFalse(refresh.begin())
        // Asked twice while it ran: one more read, not two.
        assertTrue(refresh.end(1))
        assertFalse(refresh.isLoading)
        assertTrue(refresh.begin())
        assertFalse(refresh.end(0))
    }

    @Test fun aTimedReadIsDueWhileTheListShowsAnOrderOrATradeRuns() {
        val refresh = OpenOrdersRefresh()
        assertFalse(refresh.isDue(tradeRunning = false))
        assertTrue(refresh.isDue(tradeRunning = true))
        refresh.begin()
        assertFalse(refresh.isDue(tradeRunning = true))
        refresh.end(2)
        assertTrue(refresh.isDue(tradeRunning = false))
        // A failed read keeps the list as it was.
        refresh.begin()
        refresh.end(null)
        assertTrue(refresh.isDue(tradeRunning = false))
        refresh.reset()
        assertFalse(refresh.isDue(tradeRunning = false))
    }

    @Test fun theLogTakesALineOnceUntilItChangesOrATapLogsIt() {
        val refresh = OpenOrdersRefresh()
        assertEquals("a", refresh.logLine("a"))
        assertNull(refresh.logLine("a"))
        assertEquals("a", refresh.logLine("a", force = true))
        assertEquals("b", refresh.logLine("b"))
        assertEquals("a", refresh.logLine("a"))
        refresh.reset()
        assertEquals("a", refresh.logLine("a"))
    }

    @Test fun theReadLineNamesTheCountAndTheLocalTime() {
        val utc = TimeZone.getTimeZone("UTC")
        val at = Calendar.getInstance(utc).apply { clear(); set(2026, Calendar.DECEMBER, 9, 7, 5, 3) }.time
        assertEquals("07:05:03", OpenOrdersRefresh.clock(at, Calendar.getInstance(utc)))
        assertEquals("no open orders · read 07:05:03", OpenOrdersRefresh.readLine(0, at, Calendar.getInstance(utc)))
        assertEquals("2 open · read 07:05:03", OpenOrdersRefresh.readLine(2, at, Calendar.getInstance(utc)))
    }
}
