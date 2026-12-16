package com.rm.acidulous.desktop

import com.rm.acidulous.EngineDecks
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.model.Change
import com.rm.acidulous.model.ChangeSettings
import com.rm.acidulous.model.DemoSmoulder
import com.rm.acidulous.model.DemoSong
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.SongQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * What the app's meters read (master peak, loudness, track peaks, note
 * counts) from the real engine while the queue loads, unloads and changes
 * songs: the open song keeps sounding and metering on either engine deck.
 */
class DeckMetersTest {

    companion object {
        private val out = File("build/deck-meters-test").absoluteFile

        @BeforeClass @JvmStatic
        fun startEngine() {
            out.deleteRecursively()
            EngineAssets.install(File(out, "files"), File(out, "cache").apply { mkdirs() })
            EngineLinesTool.start(out, EngineAssets.userRoot())
        }

        @AfterClass @JvmStatic
        fun stopEngine() = NativeEngine.stop()
    }

    private val editor = SongEditor(Song(name = "")) { s, _ -> EngineSync.sync(s) }

    private class Reading(val peak: Float, val lufs: Float, val rackPeak: Float, val notes: Int)

    /** What the meters show over [ms] of play, polled as the app polls them. */
    private suspend fun read(queue: SongQueue, ms: Long): Reading {
        var peak = 0f
        var lufs = -120f
        var rackPeak = 0f
        val notesFrom = NativeEngine.notesOn(0)
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            queue.poll(editor.song)
            peak = maxOf(peak, NativeEngine.readPeakLevel())
            lufs = maxOf(lufs, NativeEngine.loudness()[0])
            for (r in editor.song.tracks.indices) rackPeak = maxOf(rackPeak, NativeEngine.readRackPeak(r))
            delay(80)
        }
        return Reading(peak, lufs, rackPeak, NativeEngine.notesOn(0) - notesFrom)
    }

    private fun assertSounds(what: String, r: Reading) {
        println("$what: peak ${r.peak}, momentary ${r.lufs} LUFS, track peak ${r.rackPeak}, ${r.notes} notes")
        assertTrue("$what meters: peak ${r.peak}, track ${r.rackPeak}", r.peak > 0.01f && r.rackPeak > 0.01f)
        assertTrue("$what reads its loudness: ${r.lufs}", r.lufs > -60f)
        assertTrue("$what counts its notes", r.notes > 0)
    }

    private suspend fun open(song: Song) {
        editor.replace(song, push = false)
        EngineSync.sync(song)
        EngineSync.loadsDone()
    }

    @Test
    fun theOpenSongSoundsOnEitherDeckAsSongsComeAndGo() = runBlocking {
        val smoulder = DemoSmoulder.build()
        // Squelch's intro alone, so the change comes soon.
        val squelch = DemoSong.build().let { it.copy(scenes = listOf(it.scenes.first()), loopSong = false) }
        val queue = SongQueue(EngineDecks, { if (it == DemoSmoulder.NAME) smoulder else squelch }, Dispatchers.Unconfined, main = editor)

        // A queued song with more tracks, unloaded: the open song's tracks stay.
        open(smoulder)
        queue.queue("Squelch").getOrThrow()!!
        EngineSync.loadsDone()
        NativeEngine.transportPlay(0)
        assertSounds("Smoulder with Squelch queued", read(queue, 1500))
        queue.unload()
        EngineSync.loadsDone()
        assertSounds("Smoulder after Squelch is unloaded", read(queue, 1500))
        NativeEngine.transportStop()

        // An overlap change from Squelch into Smoulder, the old song playing out and unloading.
        open(squelch)
        queue.queue(DemoSmoulder.NAME).getOrThrow()!!.settings = ChangeSettings(Change.Overlap, overlapBars = 1)
        EngineSync.loadsDone()
        NativeEngine.transportPlay(0)
        assertSounds("Squelch on deck 0", read(queue, 1500))
        val until = System.currentTimeMillis() + 40_000
        while (queue.active && System.currentTimeMillis() < until) {
            queue.poll(editor.song)
            delay(80)
        }
        assertEquals("the open song moved to engine deck 1", 1, queue.playingDeck)
        assertEquals(DemoSmoulder.NAME, editor.song.name)
        assertSounds("Smoulder on deck 1", read(queue, 3000))
        NativeEngine.transportStop()
    }
}
