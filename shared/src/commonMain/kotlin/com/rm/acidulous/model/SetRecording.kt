package com.rm.acidulous.model

/** Naming and times for set recordings: the set's output, as heard, in one WAV. */
object SetRecording {
    /** The folder under the user folder that set recordings go in. */
    const val FOLDER = "recordings"

    /**
     * "set 2026-12-15 21.04.wav" for [stamp] (see util.fileStamp), or
     * "set 2026-12-15 21.04 2.wav" and so on while [taken] says a name is used.
     */
    fun fileName(stamp: String, taken: (String) -> Boolean): String {
        val stem = "set $stamp"
        if (!taken("$stem.wav")) return "$stem.wav"
        var n = 2
        while (taken("$stem $n.wav")) ++n
        return "$stem $n.wav"
    }

    /** A running time: "0:07", "12:34", "1:02:03". */
    fun clock(frames: Long, sampleRate: Int = 48000): String {
        val s = (frames.coerceAtLeast(0) / sampleRate).toInt()
        val h = s / 3600
        val m = s / 60 % 60
        val sec = s % 60
        return if (h > 0) "$h:${pad(m)}:${pad(sec)}" else "$m:${pad(sec)}"
    }

    private fun pad(n: Int) = if (n < 10) "0$n" else "$n"

    /** The size of the WAV header the engine writes: RIFF, fmt and data, 44 bytes. */
    const val HEADER = 44

    /** A set recording's name, as [fileName] makes them. */
    fun isSetFile(name: String): Boolean = name.startsWith("set ") && name.endsWith(".wav")

    /**
     * The header of a set recording of [length] bytes with its sizes put
     * right, or null if [head] already has them right or isn't a header the
     * engine wrote. A killed app leaves the sizes of the last update, which
     * can be short of what's in the file.
     */
    fun repairedHeader(head: ByteArray, length: Long): ByteArray? {
        if (head.size < HEADER || length < HEADER) return null
        fun tag(at: Int, t: String) = (0 until 4).all { head[at + it] == t[it].code.toByte() }
        if (!tag(0, "RIFF") || !tag(8, "WAVE") || !tag(12, "fmt ") || u32(head, 16) != 16L || !tag(36, "data")) return null
        val align = (head[32].toInt() and 0xff) or ((head[33].toInt() and 0xff) shl 8)
        if (align <= 0) return null
        // Whole frames only, and no more than the 32-bit size field holds.
        val maxData = (0xFFFFFFFFL - 36) / align * align
        val data = minOf((length - HEADER) / align * align, maxData)
        if (u32(head, 40) == data && u32(head, 4) == 36 + data) return null
        val out = head.copyOf(HEADER)
        put32(out, 4, 36 + data)
        put32(out, 40, data)
        return out
    }

    private fun u32(b: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { v, i -> v or ((b[at + i].toLong() and 0xff) shl (8 * i)) }

    private fun put32(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte()
    }
}
