package com.rm.acidulous.model

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class UnsavedSongTest {
    @Test
    fun freeNameKeepsAFreeName() {
        assertEquals("Squelch", SongStore.freeName("Squelch") { false })
    }

    @Test
    fun freeNameCountsUpFromTwo() {
        val taken = setOf("Squelch", "Squelch (2)", "Squelch (3)")
        assertEquals("Squelch (4)", SongStore.freeName("Squelch") { it in taken })
        assertEquals("Squelch (2)", SongStore.freeName("Squelch") { it == "Squelch" })
    }

    @Test
    fun editedThenSavedThenEditedBack() {
        val start = Fixtures.song()
        val editor = SongEditor(start) { _, _ -> }
        assertFalse(editor.dirty)

        editor.editSong { it.copy(tempo = it.tempo + 10f) }
        assertTrue(editor.dirty)

        editor.markSaved()
        assertFalse(editor.dirty)

        // Editing again, then back to what was saved, is clean.
        editor.editSong { it.copy(tempo = it.tempo + 5f) }
        assertTrue(editor.dirty)
        editor.undoSong()
        assertFalse(editor.dirty)
    }

    @Test
    fun undoPastTheSaveIsDirty() {
        val editor = SongEditor(Fixtures.song()) { _, _ -> }
        editor.editSong { it.copy(tempo = it.tempo + 10f) }
        editor.markSaved()
        editor.undoSong()
        assertTrue(editor.dirty)
        editor.redoSong()
        assertFalse(editor.dirty)
    }

    @Test
    fun clipEditsFromTheGridUndoAsSongEdits() {
        val song = Fixtures.song()
        val editor = SongEditor(song) { _, _ -> }
        val scene = song.scenes.first().id
        editor.editSongClip(0, scene) { it.copy(bars = 3) }
        assertEquals(3, editor.song.tracks[0].clips[scene]?.bars)
        assertTrue(editor.canUndoSong())
        editor.undoSong()
        assertEquals(song.tracks[0].clips[scene], editor.song.tracks[0].clips[scene])
    }

    @Test
    fun renameKeepsNoUndoStep() {
        val editor = SongEditor(Fixtures.song()) { _, _ -> }
        editor.rename("Other")
        assertEquals("Other", editor.song.name)
        assertFalse(editor.canUndoSong())
        assertTrue(editor.dirty)
    }
}
