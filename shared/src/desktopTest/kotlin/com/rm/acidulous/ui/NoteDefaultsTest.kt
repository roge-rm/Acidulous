package com.rm.acidulous.ui

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class NoteDefaultsTest {
    @Test fun newNoteIsBelowAccent() {
        assertEquals(90, NoteDefaults.VELOCITY)
        assertFalse(NoteDefaults.isAccent(NoteDefaults.VELOCITY))
        assertTrue(NoteDefaults.isAccent(NoteDefaults.ACCENT_ON))
        assertFalse(NoteDefaults.isAccent(99))
        assertTrue(NoteDefaults.isAccent(100))
    }

    @Test fun lastNoteFallsBackToGridAndDefault() {
        val none = LastNote()
        assertEquals(120, none.lengthOr(120))
        assertEquals(90, none.velocityOr())
    }

    @Test fun lastNoteIsRemembered() {
        val last = LastNote().withLength(360).withVelocity(64)
        assertEquals(360, last.lengthOr(120))
        assertEquals(64, last.velocityOr())
        // Held to the room left in the clip, and to valid values.
        assertEquals(100, last.lengthOr(120, room = 100))
        assertEquals(127, LastNote().withVelocity(300).velocityOr())
        assertEquals(1, LastNote().withLength(0).lengthOr(120))
    }

    @Test fun resizeZoneReachesPastShortNotes() {
        // A 10 px note, 16 px minimum zone, 12 px reach: left edge at 100.
        assertTrue(onResizeEdge(109f, 100f, 110f, 16f, 12f))
        assertTrue(onResizeEdge(120f, 100f, 110f, 16f, 12f))
        assertFalse(onResizeEdge(123f, 100f, 110f, 16f, 12f))
        // The left half of a short note still moves it.
        assertFalse(onResizeEdge(102f, 100f, 110f, 16f, 12f))
        // No reach asked for, so only inside counts.
        assertFalse(onResizeEdge(112f, 100f, 110f, 16f, 0f))
        // A long note keeps its 35% zone up to 48 px.
        assertTrue(onResizeEdge(360f, 0f, 400f, 16f, 12f))
        assertFalse(onResizeEdge(340f, 0f, 400f, 16f, 12f))
    }

    @Test fun firstKeyFollowsTheScale() {
        assertEquals(60, firstKeyShown(4, null))
        assertEquals(60, firstKeyShown(4, emptySet()))
        // D minor pentatonic-ish set without C: first note from C4 is D4.
        assertEquals(62, firstKeyShown(4, setOf(2, 5, 7, 9)))
        assertEquals(60, firstKeyShown(4, setOf(0, 2, 4)))
    }
}
