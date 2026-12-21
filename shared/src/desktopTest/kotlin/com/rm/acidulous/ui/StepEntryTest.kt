package com.rm.acidulous.ui

import com.rm.acidulous.model.Note
import org.junit.Assert.assertEquals
import org.junit.Test

class StepEntryTest {
    @Test fun placesAGridStepLongNoteAtTheCursor() {
        val out = StepEntry.placed(listOf(Note(48, 24, 60, 90)), 24, 64, 100, 24)
        assertEquals(listOf(Note(24, 24, 64, 100), Note(48, 24, 60, 90)), out)
    }

    @Test fun replacesANoteOfThatPitchStartingThere() {
        val out = StepEntry.placed(listOf(Note(0, 96, 60, 40), Note(0, 24, 64, 40)), 0, 60, 100, 24)
        assertEquals(listOf(Note(0, 24, 64, 40), Note(0, 24, 60, 100)), out)
    }

    @Test fun keepsANoteOfThatPitchStartingElsewhere() {
        val out = StepEntry.placed(listOf(Note(0, 48, 60, 40)), 24, 60, 100, 24)
        assertEquals(2, out.size)
    }

    @Test fun advancesAStepAndStopsAtTheEnd() {
        assertEquals(24, StepEntry.next(0, 24, 384))
        assertEquals(360, StepEntry.next(336, 24, 384))
        assertEquals(360, StepEntry.next(360, 24, 384))
    }

    @Test fun aChordGoesAtTheHeldNotesStep() {
        assertEquals(24, StepEntry.stepFor(48, chord = true, lastStep = 24))
        assertEquals(48, StepEntry.stepFor(48, chord = false, lastStep = 24))
        assertEquals(48, StepEntry.stepFor(48, chord = true, lastStep = null))
    }

    @Test fun scrollsAContiguousWindowToThePitch() {
        val rows = IntArray(12) { 59 - it } // 48..59
        assertEquals(0, StepEntry.pitchScroll(55, 48, rows, null))
        assertEquals(5, StepEntry.pitchScroll(64, 48, rows, null))
        assertEquals(-8, StepEntry.pitchScroll(40, 48, rows, null))
    }

    @Test fun scrollsTheUsedViewToANewRow() {
        val used = listOf(36, 40, 43, 48, 52, 55, 60) // 60 just added
        val shown = intArrayOf(55, 52, 48, 43) // lowest 43
        assertEquals(used[3] - 43, StepEntry.pitchScroll(60, 43, shown, used))
        assertEquals(36 - 43, StepEntry.pitchScroll(36, 43, shown, used))
        assertEquals(0, StepEntry.pitchScroll(52, 43, shown, used))
    }

    @Test fun aPitchBetweenFoldRowsStays() {
        assertEquals(0, StepEntry.pitchScroll(61, 60, intArrayOf(64, 62, 60), null))
    }
}
