package com.rm.acidulous.model

import com.rm.acidulous.engine.EngineAssets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RenameAndSwapTest {
    private fun <T> inTempFolder(block: () -> T): T {
        val dir = Files.createTempDirectory("rename").toFile()
        return try {
            EngineAssets.install(File(dir, "files"), File(dir, "cache").apply { mkdirs() })
            block()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun renameByCaseOnlyKeepsTheFile() = inTempFolder {
        val song = Fixtures.song().copy(name = "bass")
        SongStore.save(song)
        SongStore.rename(song, "bass", "Bass")
        assertTrue(SongStore.exists("Bass"))
        assertEquals("Bass", SongStore.load("Bass").name)
        assertEquals(1, SongStore.directory().listFiles()!!.size)
    }

    @Test
    fun renameMovesTheFile() = inTempFolder {
        val song = Fixtures.song().copy(name = "one")
        SongStore.save(song)
        SongStore.rename(song, "one", "two")
        assertFalse(SongStore.exists("one"))
        assertTrue(SongStore.exists("two"))
    }

    @Test
    fun undoKeepsTheNewName() {
        val editor = SongEditor(Fixtures.song().copy(name = "a")) { _, _ -> }
        editor.editSong { it.copy(tempo = it.tempo + 10f) }
        editor.rename("b")
        editor.markSaved()
        editor.undoSong()
        assertEquals("b", editor.song.name)
        editor.redoSong()
        assertEquals("b", editor.song.name)
        assertFalse(editor.dirty)
    }

    @Test
    fun neverSavedSongWithContentIsUnsaved() {
        val song = Fixtures.song()
        assertEquals(null, SongStore.baseline(song, { false }, { song }))
        val empty = SongStore.blank("x")
        assertEquals(empty, SongStore.baseline(empty, { false }, { empty }))
        val editor = SongEditor(song) { _, _ -> }
        editor.markUnsaved()
        assertTrue(editor.dirty)
    }

    @Test
    fun swappedSlotsTakeTheirMappingsAlong() {
        val m = listOf(
            Mapping(cc = 1, unit = "effect2", name = "mix", rack = 0),
            Mapping(cc = 2, unit = "effect3", name = "mix", rack = 0),
            Mapping(cc = 3, unit = "effect2", name = "mix", rack = 1),
            Mapping(cc = 4, unit = "machine", name = "cutoff", rack = 0),
        )
        val out = Mappings.withUnitsSwapped(m, 0, "effect2", "effect3")
        assertEquals(listOf("effect3", "effect2", "effect2", "machine"), out.map { it.unit })
    }
}
