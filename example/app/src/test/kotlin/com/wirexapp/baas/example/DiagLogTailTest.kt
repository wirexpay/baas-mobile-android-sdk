package com.wirexapp.baas.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What the Config screen's log card draws: the newest lines only, each cut short. Share and Copy keep the whole log. */
class DiagLogTailTest {

    @Before
    fun emptyLog() = DiagLog.clear()

    @Test
    fun keepsOnlyTheNewestLines() {
        (1..5).forEach { DiagLog.app("line $it") }

        val tail = DiagLog.tail(2, 300).lines()

        assertEquals(2, tail.size)
        assertTrue(tail[0].endsWith("[app] line 4"))
        assertTrue(tail[1].endsWith("[app] line 5"))
    }

    @Test
    fun cutsALongLineAndMarksTheCut() {
        DiagLog.sdk("x".repeat(1000))

        val line = DiagLog.tail(10, 50)

        assertEquals(50 + " …".length, line.length)
        assertTrue(line.endsWith(" …"))
    }

    @Test
    fun theWholeLogStaysForShareAndCopy() {
        DiagLog.sdk("y".repeat(1000))

        assertTrue(DiagLog.text().contains("y".repeat(1000)))
    }

    @Test
    fun anEmptyLogDrawsNothing() {
        assertEquals("", DiagLog.tail(200, 300))
    }
}
