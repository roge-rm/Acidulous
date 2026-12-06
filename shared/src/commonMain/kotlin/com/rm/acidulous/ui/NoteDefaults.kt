package com.rm.acidulous.ui

/** The velocity of a new note in the roll, drum grid and step editor, and where an accent starts. */
object NoteDefaults {
    const val VELOCITY = 90
    const val ACCENT_VELOCITY = 100

    /** The velocity an accent toggle sets, and the one it sets back to. */
    const val ACCENT_ON = 110

    fun isAccent(velocity: Int) = velocity >= ACCENT_VELOCITY
}

/**
 * The length and velocity the next new note in the roll gets: those of the
 * last note made or touched, or the grid length and [NoteDefaults.VELOCITY]
 * until there is one.
 */
data class LastNote(val length: Int? = null, val velocity: Int? = null) {
    /** [room] is the ticks left in the clip from where the note starts. */
    fun lengthOr(grid: Int, room: Int = Int.MAX_VALUE) = (length ?: grid).coerceAtMost(room).coerceAtLeast(1)
    fun velocityOr() = (velocity ?: NoteDefaults.VELOCITY).coerceIn(1, 127)
    fun withLength(l: Int) = copy(length = l.coerceAtLeast(1))
    fun withVelocity(v: Int) = copy(velocity = v.coerceIn(1, 127))
}

/**
 * Whether a press at [x] on a note spanning [left] to [right] grabs its right
 * edge. Inside the note the zone is 35% of its width up to 48 px, but at least
 * [minPx] and never more than half the note, so a short note keeps a body to
 * move. Past the end it reaches [pastPx], which the caller only allows where no
 * other note is, so the start of a neighbour is never taken.
 */
fun onResizeEdge(x: Float, left: Float, right: Float, minPx: Float, pastPx: Float): Boolean {
    val w = right - left
    if (x > right) return x - right <= pastPx
    if (x < left) return false
    val zone = maxOf(minOf(w * 0.35f, 48f), minOf(w * 0.5f, minPx))
    return right - x <= zone
}

/**
 * The first key a keyboard shows from [octave]: C of that octave, or with the
 * keys following a scale, the first note of [scale] (pitch classes) from there.
 */
fun firstKeyShown(octave: Int, scale: Set<Int>?): Int {
    val base = 12 * (octave + 1)
    if (scale.isNullOrEmpty()) return base
    return (base until 128).firstOrNull { ((it % 12) + 12) % 12 in scale } ?: base
}
