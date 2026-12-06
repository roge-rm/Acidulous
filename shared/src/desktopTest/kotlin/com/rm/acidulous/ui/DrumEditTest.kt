package com.rm.acidulous.ui

import com.rm.acidulous.model.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrumEditTest {
    private fun hit(tick: Int, pitch: Int, v: Int = 90) = Note(tick, 30, pitch, v)

    @Test fun tapAddsAndClears() {
        assertEquals(90, DrumEdit.tapped(null, 0, 36, false)!!.velocity)
        assertEquals(110, DrumEdit.tapped(null, 0, 36, true)!!.velocity)
        assertNull(DrumEdit.tapped(hit(0, 36), 0, 36, false))
    }

    @Test fun tapWithAccentOnAccentsThenClears() {
        val plain = hit(0, 36)
        val accented = DrumEdit.tapped(plain, 0, 36, true)!!
        assertEquals(110, accented.velocity)
        assertNull(DrumEdit.tapped(accented, 0, 36, true))
    }

    @Test fun dragCrossesEveryStepEitherWay() {
        assertEquals(listOf(2, 3, 4, 5), DrumEdit.stepsBetween(2, 5).toList())
        assertEquals(listOf(2, 3, 4, 5), DrumEdit.stepsBetween(5, 2).toList())
    }

    @Test fun paintSetsOnlyEmptyStepsOnItsRow() {
        val base = listOf(hit(120, 36, 110), hit(0, 38))
        val out = DrumEdit.painted(base, 36, listOf(0, 120, 240), true, 90)
        assertEquals(listOf(0, 0, 120, 240), out.map { it.tick })
        // The hit already there keeps its accent, the other row is untouched.
        assertEquals(110, out.first { it.tick == 120 }.velocity)
        assertEquals(1, out.count { it.pitch == 38 })
        assertEquals(3, out.count { it.pitch == 36 })
    }

    @Test fun paintClearsOnlyItsRow() {
        val base = listOf(hit(0, 36), hit(120, 36), hit(0, 38))
        val out = DrumEdit.painted(base, 36, listOf(0, 120), false, 90)
        assertEquals(listOf(hit(0, 38)), out)
    }

    @Test fun paintIsTheSameWhateverTheDragSoFar() {
        // The gesture re-applies the whole set to its base each move.
        val base = listOf(hit(0, 36))
        val a = DrumEdit.painted(base, 38, listOf(0, 120), true, 90)
        val b = DrumEdit.painted(base, 38, listOf(120, 0), true, 90)
        assertEquals(a, b)
    }

    @Test fun rectangleTakesHitsInsideInEitherDirection() {
        val notes = listOf(hit(0, 36), hit(120, 36), hit(120, 38), hit(240, 42), hit(360, 36))
        val rows = listOf(36, 38, 42)
        val r = DrumEdit.inRectangle(notes, rows, 0, 1, 0, 120, 0, 1)
        assertEquals(setOf(0 to 36, 120 to 36, 120 to 38), r)
        assertEquals(r, DrumEdit.inRectangle(notes, rows, 1, 0, 0, 120, 1, 0))
    }

    @Test fun rectangleFollowsTheWindowAndSkipsOffGridHits() {
        val notes = listOf(hit(480, 36), hit(500, 36), hit(600, 36))
        val r = DrumEdit.inRectangle(notes, listOf(36), 0, 0, 480, 120, 0, 2)
        assertEquals(setOf(480 to 36, 600 to 36), r)
        assertTrue(DrumEdit.inRectangle(notes, listOf(36), 5, 6, 480, 120, 0, 2).isEmpty())
    }
}
