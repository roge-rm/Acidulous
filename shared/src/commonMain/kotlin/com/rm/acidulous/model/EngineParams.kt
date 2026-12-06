package com.rm.acidulous.model

import com.rm.acidulous.util.format

/**
 * Turns song units into the engine's normalised 0..1 parameters. These match
 * the ParamDef tables in engine/rack/Rack.cpp and MasterBus.cpp, so change
 * both together.
 */
object EngineParams {
    const val VOLUME_MAX = 1.5f
    const val DELAY_TIMES = 7
    val DELAY_TIME_NAMES = listOf("1/16", "1/8T", "1/8", "1/8.", "1/4", "1/4.", "1/2")

    fun volume01(v: Float): Float = (v / VOLUME_MAX).coerceIn(0f, 1f)
    fun volumeFrom01(v01: Float): Float = v01.coerceIn(0f, 1f) * VOLUME_MAX
    fun pan01(p: Float): Float = ((p + 1f) / 2f).coerceIn(0f, 1f)
    fun panFrom01(v01: Float): Float = v01.coerceIn(0f, 1f) * 2f - 1f

    /**
     * A mixer volume as dB: the gain is [volumeFrom01] and 1.0 is 0 dB, so the
     * fader's top is +3.5 dB. "-inf" at silence, as the machine knobs write it.
     */
    fun volumeDb(v01: Float): Float {
        val g = volumeFrom01(v01)
        return if (g <= 0f) Float.NEGATIVE_INFINITY else 20f * kotlin.math.log10(g)
    }

    fun volumeDbText(v01: Float): String = gainDbText(volumeFrom01(v01))

    /** A linear gain as dB text: "+6.0 dB", "0.0 dB", "-12.0 dB", or "-inf" at silence. */
    fun gainDbText(gain: Float): String {
        if (gain <= 0f) return "-inf"
        val db = 20f * kotlin.math.log10(gain)
        if (db < -99.95f) return "-inf"
        return (if (kotlin.math.abs(db) < 0.05f) "0.0" else "%+.1f".format(db)) + " dB"
    }

    /** A pan position as a short readout: C, or L or R and the amount out of 100. */
    fun panText(pan: Float): String {
        val amount = kotlin.math.round(kotlin.math.abs(pan) * 100f).toInt()
        return if (amount < 2) "C" else if (pan < 0f) "L$amount" else "R$amount"
    }

    /** A 0..1 amount as a percentage. */
    fun percentText(v: Float): String = "${kotlin.math.round(v * 100f).toInt()}%"

    fun bool01(b: Boolean): Float = if (b) 1f else 0f
    fun delayTime01(index: Int): Float = index.coerceIn(0, DELAY_TIMES - 1).toFloat() / (DELAY_TIMES - 1)
    fun unit01(v: Float): Float = v.coerceIn(0f, 1f)
}
