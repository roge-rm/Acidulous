package com.rm.acidulous.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import com.rm.acidulous.AppState
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongDeck
import com.rm.acidulous.model.SongEditor

/**
 * The song the panels below act on: its editor, and the racks their engine
 * calls use ([SongDeck.rack] for a track, [SongDeck.base] for the master,
 * sends and groups). The editor, the patch screen and the second screen
 * provide it; anywhere else it's the open song.
 */
val LocalSongDeck = compositionLocalOf<SongDeck> { AppState.queue.openDeck }

/** [LocalSongDeck], read where a panel is built. */
@Composable
fun songDeck(): SongDeck = LocalSongDeck.current

/** The song [this] is for as a state, so a screen showing it follows its edits; null once it's gone. */
fun SongDeck.shownSong(): Song? = when (deck) {
    0 -> AppState.song.value
    1 -> AppState.queue.otherCopy?.observed
    else -> null
}

/**
 * [content] for the track app rack [rack] is, in its song, with
 * [LocalSongDeck] set to that song. Nothing when no song has that track.
 */
@Composable
fun ForRack(rack: Int, content: @Composable (song: Song, track: Int, editor: SongEditor) -> Unit) {
    val deck = AppState.queue.deckOfRack(rack) ?: return
    val editor = deck.editor ?: return
    val song = deck.shownSong() ?: return
    val track = deck.trackOf(rack)
    if (track !in song.tracks.indices) return
    CompositionLocalProvider(LocalSongDeck provides deck) { content(song, track, editor) }
}
