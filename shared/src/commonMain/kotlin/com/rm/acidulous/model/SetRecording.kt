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
}
