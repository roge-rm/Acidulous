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
}
