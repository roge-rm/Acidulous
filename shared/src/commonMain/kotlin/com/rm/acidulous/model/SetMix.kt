package com.rm.acidulous.model

import kotlinx.serialization.Serializable

/** A song's fader on the set mix, before the crossfader: a gain as the mixer's faders (1 is 0 dB) and mute. Never in the song file. */
@Serializable
data class SongFader(val volume: Float = 1f, val mute: Boolean = false)

/**
 * Where the held perform effects run while two songs are loaded: the set's
 * output ([deck] -1), or the song on engine deck [deck], its whole mix
 * ([group] 0) or one of its groups ([group] 1-4).
 */
@Serializable
data class PerformTarget(val deck: Int = -1, val group: Int = 0) {
    val onSet: Boolean get() = deck < 0
}

/**
 * The set's mix as kept in the session, by song: A the open song, B the
 * other. [crossfader] runs from A (0) to B (1), and the open song comes
 * back on engine deck 0. [performSong] is -1 for the set, 0 for A, 1 for B.
 */
@Serializable
data class SetMixSession(
    val crossfader: Float = 0.5f,
    val faderA: SongFader = SongFader(),
    val faderB: SongFader = SongFader(),
    val performSong: Int = -1,
    val performGroup: Int = 0,
)

/**
 * What "on all" steps through with two songs: the set, the open song (on
 * engine deck [openDeck]), the other song, then the open song's groups and
 * the other's.
 */
fun performTargets(openDeck: Int, openGroups: Int, otherGroups: Int): List<PerformTarget> {
    val other = 1 - openDeck
    return listOf(PerformTarget(), PerformTarget(openDeck), PerformTarget(other)) +
        (1..openGroups.coerceAtMost(MAX_GROUPS)).map { PerformTarget(openDeck, it) } +
        (1..otherGroups.coerceAtMost(MAX_GROUPS)).map { PerformTarget(other, it) }
}
