package com.rm.acidulous.model

import com.rm.acidulous.engine.EngineAssets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FilesFolderTest {
    private fun inTemp(block: (dir: File) -> Unit) {
        val dir = Files.createTempDirectory("filesfolder").toFile()
        try {
            EngineAssets.install(File(dir, "files"), File(dir, "cache").apply { mkdirs() })
            block(dir)
        } finally {
            EngineAssets.useRoot(null)
            dir.deleteRecursively()
        }
    }

    private fun File.put(rel: String, text: String) = File(this, rel).apply { parentFile.mkdirs(); writeText(text) }

    @Test fun localFilesStayWhenTheRootMoves() = inTemp { dir ->
        val chosen = File(dir, "synced").apply { mkdirs() }
        EngineAssets.useRoot(chosen)
        assertEquals(chosen.canonicalPath, EngineAssets.userRoot().canonicalPath)
        assertEquals(File(dir, "files/user").canonicalPath, EngineAssets.localRoot().canonicalPath)
        assertEquals(EngineAssets.localRoot().canonicalPath, SongStore.sessionFile().parentFile.canonicalPath)
        assertEquals(EngineAssets.localRoot().canonicalPath, SongStore.queuedFile().parentFile.canonicalPath)
        assertEquals(EngineAssets.localRoot().canonicalPath, SongStore.mixFile().parentFile.canonicalPath)
        assertEquals(EngineAssets.localRoot().canonicalPath, SongStore.questionsFile().parentFile.canonicalPath)
        assertEquals(EngineAssets.localRoot().canonicalPath, SetStore.sessionFile().parentFile.canonicalPath)
        assertEquals(chosen.canonicalPath, SongStore.directory().parentFile.canonicalPath)
        EngineAssets.useRoot(null)
        assertEquals(EngineAssets.localRoot().canonicalPath, EngineAssets.userRoot().canonicalPath)
    }

    @Test fun moveToAnEmptyFolderCarriesEverythingButLocalFiles() = inTemp { dir ->
        val from = EngineAssets.userRoot()
        from.put("songs/a.json", "song")
        from.put("samples/kits/k.wav", "wave")
        from.put("session.json", "open")
        val to = File(dir, "synced").apply { mkdirs() }
        assertFalse(FilesFolder.hasFiles(to))
        val seen = ArrayList<Int>()
        val r = FilesFolder.transfer(from, to) { done, _ -> seen += done }
        assertNull(r.problem)
        assertEquals(2, r.copied)
        assertEquals("song", File(to, "songs/a.json").readText())
        assertEquals("wave", File(to, "samples/kits/k.wav").readText())
        assertFalse(File(to, "session.json").exists())
        assertTrue(File(from, "session.json").exists())
        assertFalse(File(from, "songs/a.json").exists())
        assertFalse(File(from, "samples").exists())
        assertEquals(listOf(0, 1, 2), seen)
        assertTrue(FilesFolder.hasFiles(to))
    }

    @Test fun mergeSkipsIdenticalAndKeepsBothOnAClash() = inTemp { dir ->
        val from = EngineAssets.userRoot()
        from.put("songs/same.json", "one")
        from.put("songs/clash.json", "mine")
        from.put("samples/snare.wav", "mine")
        val to = File(dir, "synced")
        to.put("songs/same.json", "one")
        to.put("songs/clash.json", "theirs")
        to.put("songs/other.json", "theirs")
        val r = FilesFolder.transfer(from, to)
        assertNull(r.problem)
        assertEquals(2, r.copied)
        assertEquals(1, r.same)
        assertEquals(1, r.kept)
        assertEquals("theirs", File(to, "songs/clash.json").readText())
        assertEquals("mine", File(to, "songs/clash 2.json").readText())
        assertEquals("mine", File(to, "samples/snare.wav").readText())
        assertEquals("theirs", File(to, "songs/other.json").readText())
        assertFalse(File(from, "songs").exists())
    }

    @Test fun aFailedCopyDeletesNothing() = inTemp { dir ->
        val from = EngineAssets.userRoot()
        from.put("songs/a.json", "song")
        from.put("songs/b.json", "song")
        val to = File(dir, "synced").apply { mkdirs() }
        // A file where a folder is needed, so the second copy can't be made.
        File(to, "songs").writeText("in the way")
        val r = FilesFolder.transfer(from, to)
        assertTrue(r.problem != null)
        assertTrue(File(from, "songs/a.json").exists())
        assertTrue(File(from, "songs/b.json").exists())
    }

    @Test fun overlapsFindsSameAndNestedFolders() = inTemp { dir ->
        val a = File(dir, "a").apply { mkdirs() }
        val inside = File(a, "b").apply { mkdirs() }
        val aside = File(dir, "ab").apply { mkdirs() }
        assertTrue(FilesFolder.overlaps(a, a))
        assertTrue(FilesFolder.overlaps(a, inside))
        assertTrue(FilesFolder.overlaps(inside, a))
        assertFalse(FilesFolder.overlaps(a, aside))
    }

    @Test fun aFolderThatCantBeWrittenIsNotUsable() = inTemp { dir ->
        assertTrue(FilesFolder.usable(File(dir, "new/deeper")))
        File(dir, "file").writeText("x")
        assertFalse(FilesFolder.usable(File(dir, "file")))
    }

    @Test fun aMergeRepointsWhatNamedARenamedFile() = inTemp { dir ->
        val from = EngineAssets.userRoot()
        fun song(name: String, sample: String) = SongStore.blank(name).let {
            it.copy(tracks = it.tracks.mapIndexed { i, t ->
                if (i == 0) t.copy(machine = t.machine.copy(settings = mapOf("p00_sample" to sample, "other" to "samples/kick.wav.bak"))) else t
            })
        }
        from.put("samples/kick.wav", "mine")
        from.put("samples/hat.wav", "same")
        from.put("songs/a.json", SongStore.encode(song("a", "samples/kick.wav")))
        from.put("songs/b.json", SongStore.encode(song("b", "samples/hat.wav")))
        from.put("sets/s.acset", SetStore.encode(SetList("s", listOf(SetEntry("a"), SetEntry("b")))))
        from.put("patches/Mosaic/p.json", PatchStore.json.encodeToString(Patch.serializer(),
            Patch("Mosaic", "p", emptyMap(), mapOf("sample" to "samples/kick.wav"))))
        from.put("session.json", SongStore.encode(song("a", "samples/kick.wav")))
        val to = File(dir, "synced")
        to.put("samples/kick.wav", "theirs")
        to.put("samples/hat.wav", "same")
        to.put("songs/a.json", SongStore.encode(song("a", "samples/theirs.wav")))
        EngineAssets.useRoot(null)
        val r = FilesFolder.transfer(from, to)
        assertNull(r.problem)
        assertEquals("samples/kick 2.wav", r.renamed["samples/kick.wav"])
        assertEquals("songs/a 2.json", r.renamed["songs/a.json"])
        // Their song is untouched, mine points at my copy of the sample and has its new name.
        assertEquals("samples/theirs.wav", SongStore.decode(File(to, "songs/a.json").readText()).tracks[0].machine.settings["p00_sample"])
        val mine = SongStore.decode(File(to, "songs/a 2.json").readText())
        assertEquals("a 2", mine.name)
        assertEquals("samples/kick 2.wav", mine.tracks[0].machine.settings["p00_sample"])
        assertEquals("samples/kick.wav.bak", mine.tracks[0].machine.settings["other"])
        val b = File(to, "songs/b.json").readText()
        assertEquals("samples/hat.wav", SongStore.decode(b).tracks[0].machine.settings["p00_sample"])
        assertEquals(listOf("a 2", "b"), SetStore.decode(File(to, "sets/s.acset").readText()).songs.map { it.song })
        val patch = PatchStore.json.decodeFromString(Patch.serializer(), File(to, "patches/Mosaic/p.json").readText())
        assertEquals("samples/kick 2.wav", patch.settings["sample"])
        // The local session follows too.
        val session = SongStore.decode(SongStore.sessionFile().readText())
        assertEquals("a 2", session.name)
        assertEquals("samples/kick 2.wav", session.tracks[0].machine.settings["p00_sample"])
    }

    @Test fun anOpenSongFollowsTheRenamesToo() {
        val base = SongStore.blank("a")
        val song = base.copy(tracks = base.tracks.mapIndexed { i, t ->
            if (i == 0) t.copy(machine = t.machine.copy(settings = mapOf("p00_sample" to "samples/kick.wav"))) else t
        })
        val editor = SongEditor(song) { _, _ -> }
        val names = FilesFolder.Renames(mapOf("samples/kick.wav" to "samples/kick 2.wav", "songs/a.json" to "songs/a 2.json"))
        editor.rewrite(names::song)
        assertEquals("a 2", editor.song.name)
        assertEquals("samples/kick 2.wav", editor.song.tracks[0].machine.settings["p00_sample"])
        val set = names.set(SetList("s", listOf(SetEntry("a"), SetEntry("b"))))
        assertEquals(listOf("a 2", "b"), set.songs.map { it.song })
    }
}
