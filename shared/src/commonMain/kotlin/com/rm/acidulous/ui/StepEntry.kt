package com.rm.acidulous.ui

import com.rm.acidulous.model.Note

/**
 * Step entry: a note key played in play mode while the piano roll's keyboard
 * cursor shows puts a note at the cursor and moves it on a grid step.
 */
object StepEntry {
    /**
     * [notes] with a note of [pitch] at [tick], [length] long. One of that
     * pitch already starting there is replaced.
     */
    fun placed(notes: List<Note>, tick: Int, pitch: Int, velocity: Int, length: Int): List<Note> =
        (notes.filter { !(it.tick == tick && it.pitch == pitch) } + Note(tick, length.coerceAtLeast(1), pitch, velocity))
            .sortedBy { it.tick }

    /** Where the cursor goes after a note at [tick]: a [grid] step on, stopping at the last step of a [total] tick clip. */
    fun next(tick: Int, grid: Int, total: Int): Int {
        val g = grid.coerceAtLeast(1)
        return (tick + g).coerceAtMost((total - g).coerceAtLeast(0))
    }

    /**
     * The step a played note goes at: the cursor's, or with [chord] (another
     * note key still held) the step the held note went at.
     */
    fun stepFor(cursor: Int, chord: Boolean, lastStep: Int?): Int = if (chord && lastStep != null) lastStep else cursor

    /**
     * How far to scroll the lowest pitch to bring [pitch] onto the [shown] rows
     * (top row first), 0 if it shows already. [used] is the Used view's
     * sorted pitches, null in the other views. A pitch between two shown rows
     * (a note off the Fold scale) can't be shown, so it stays 0.
     */
    fun pitchScroll(pitch: Int, lowest: Int, shown: IntArray, used: List<Int>?): Int {
        if (shown.isEmpty() || pitch in shown) return 0
        val below = pitch < shown.last()
        if (!below && pitch < shown.first()) return 0
        if (used == null) return if (below) pitch - lowest else pitch - shown.first()
        if (used.isEmpty()) return 0
        val i = used.indexOf(pitch).let { if (it < 0) used.indexOfLast { p -> p < pitch }.coerceAtLeast(0) else it }
        return if (below) used[i] - lowest else used[(i - shown.size + 1).coerceAtLeast(0)] - lowest
    }
}
