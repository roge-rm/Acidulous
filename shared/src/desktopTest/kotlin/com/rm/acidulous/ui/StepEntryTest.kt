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
}
