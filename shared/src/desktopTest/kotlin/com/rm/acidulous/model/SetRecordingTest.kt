package com.rm.acidulous.model

import com.rm.acidulous.util.fileStamp
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class SetRecordingTest {
    @Test
    fun namedForTheDateAndTime() {
        assertEquals("set 2026-12-15 21.04.wav", SetRecording.fileName("2026-12-15 21.04") { false })
    }

    @Test
    fun aTakenNameIsNumbered() {
        val used = setOf("set 2026-12-15 21.04.wav", "set 2026-12-15 21.04 2.wav")
        assertEquals("set 2026-12-15 21.04 3.wav", SetRecording.fileName("2026-12-15 21.04") { it in used })
    }

    @Test
    fun stampIsDateThenHoursAndMinutes() {
        val stamp = fileStamp(System.currentTimeMillis())
        assertTrue(stamp, Regex("""\d{4}-\d{2}-\d{2} \d{2}\.\d{2}""").matches(stamp))
    }

    @Test
    fun runningTime() {
        assertEquals("0:00", SetRecording.clock(0))
        assertEquals("0:07", SetRecording.clock(7 * 48000L + 100))
        assertEquals("12:34", SetRecording.clock((12 * 60 + 34) * 48000L))
        assertEquals("1:02:03", SetRecording.clock((3600 + 2 * 60 + 3) * 48000L))
    }
}
