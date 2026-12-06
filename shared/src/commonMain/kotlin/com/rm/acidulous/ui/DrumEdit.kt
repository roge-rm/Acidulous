package com.rm.acidulous.ui

import com.rm.acidulous.model.Note

/** The pure parts of the drum grid's editing: tap, paint and rectangle select. */
object DrumEdit {
    /** The velocity of a new hit. */
    fun newVelocity(accentOn: Boolean) = if (accentOn) NoteDefaults.ACCENT_ON else NoteDefaults.VELOCITY

    /**
     * What a tap leaves on a step: null clears it. With accent on, a plain hit
     * becomes accented and an accented one is cleared; otherwise a hit is cleared.
     */
    fun tapped(hit: Note?, tick: Int, pitch: Int, accentOn: Boolean): Note? = when {
        hit == null -> Note(tick, 30, pitch, newVelocity(accentOn))
        accentOn && !NoteDefaults.isAccent(hit.velocity) -> hit.copy(velocity = NoteDefaults.ACCENT_ON)
        else -> null
    }

    /** The steps a drag crosses from [from] to [to], so a fast drag leaves no gaps. */
    fun stepsBetween(from: Int, to: Int): IntRange = if (from <= to) from..to else to..from

    /**
     * [notes] with the hits at [ticks] on [pitch] set, or cleared when [set] is
     * false. A step that already has a hit keeps it when setting.
     */
    fun painted(notes: List<Note>, pitch: Int, ticks: Collection<Int>, set: Boolean, velocity: Int): List<Note> {
        if (ticks.isEmpty()) return notes
        val at = ticks.toSet()
        return if (set) {
            val have = notes.filter { it.pitch == pitch && it.tick in at }.map { it.tick }.toSet()
            (notes + (at - have).map { Note(it, 30, pitch, velocity) }).sortedBy { it.tick }
        } else {
            notes.filterNot { it.pitch == pitch && it.tick in at }
        }
    }

    /**
     * The hits inside a rectangle of rows and steps, as tick to pitch pairs.
     * [rowPitches] lists the voices top to bottom; [rows] and [steps] are
     * inclusive and may be given in either direction.
     */
    fun inRectangle(
        notes: List<Note>, rowPitches: List<Int>, rowA: Int, rowB: Int,
        firstTick: Int, grid: Int, stepA: Int, stepB: Int,
    ): Set<Pair<Int, Int>> {
        val pitches = (minOf(rowA, rowB)..maxOf(rowA, rowB)).mapNotNull { rowPitches.getOrNull(it) }.toSet()
        val from = firstTick + minOf(stepA, stepB) * grid
        val to = firstTick + maxOf(stepA, stepB) * grid
        return notes.filter { it.pitch in pitches && it.tick in from..to && (it.tick - firstTick) % grid == 0 }
            .map { it.tick to it.pitch }.toSet()
    }
}
