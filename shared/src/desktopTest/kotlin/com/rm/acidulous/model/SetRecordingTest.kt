package com.rm.acidulous.model

import com.rm.acidulous.util.fileStamp
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.rm.acidulous.io.readHead
import com.rm.acidulous.io.writeAt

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

    /** A 24-bit stereo header as the engine writes it, claiming [data] bytes. */
    private fun header(data: Long): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt((36 + data).toInt()).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(48000).putInt(48000 * 6).putShort(6).putShort(24)
        b.put("data".toByteArray()).putInt(data.toInt())
        return b.array()
    }

    private fun u32(b: ByteArray, at: Int): Long =
        java.nio.ByteBuffer.wrap(b, at, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

    @Test
    fun aShortHeaderIsRepairedToWholeFrames() {
        // Written up to 600 bytes, then 6000 more and a half frame before the app was killed.
        val fixed = SetRecording.repairedHeader(header(600), 44L + 6600 + 3)!!
        assertEquals(6600L, u32(fixed, 40))
        assertEquals(36L + 6600, u32(fixed, 4))
        assertEquals(header(0).copyOfRange(8, 40).toList(), fixed.copyOfRange(8, 40).toList())
    }

    @Test
    fun aRightHeaderOrAnotherFileIsLeftAlone() {
        assertNull(SetRecording.repairedHeader(header(6600), 44L + 6600))
        val other = header(0).also { it[0] = 'X'.code.toByte() }
        assertNull(SetRecording.repairedHeader(other, 10_000))
        assertNull(SetRecording.repairedHeader(header(0).copyOf(20), 10_000))
    }

    @Test
    fun repairsAFileInPlace() {
        val f = java.io.File.createTempFile("set ", ".wav")
        try {
            f.writeBytes(header(0) + ByteArray(1200) { it.toByte() })
            val fixed = SetRecording.repairedHeader(f.readHead(SetRecording.HEADER), f.length())!!
            f.writeAt(0, fixed)
            val back = f.readBytes()
            assertEquals(44 + 1200, back.size)
            assertEquals(1200L, u32(back, 40))
            assertEquals(5.toByte(), back[44 + 5])
            assertNull(SetRecording.repairedHeader(f.readHead(SetRecording.HEADER), f.length()))
        } finally {
            f.delete()
        }
    }
}
