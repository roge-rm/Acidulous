package com.rm.acidulous.ui

import com.rm.acidulous.model.Signature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueBandTest {
    @Test fun aBarOfFourFourAt120IsTwoSeconds() {
        assertEquals(1f, barsIn(2000f, 120f, Signature(4, 4)), 1e-4f)
    }

    @Test fun eighthNoteBarsAreCountedInEighths() {
        // 6/8 is three quarter notes a bar: 1.5 s at 120.
        assertEquals(1f, barsIn(1500f, 120f, Signature(6, 8)), 1e-4f)
        // 7/8, three and a half: 1.75 s.
        assertEquals(1f, barsIn(1750f, 120f, Signature(7, 8)), 1e-4f)
    }

    @Test fun theBandFollowsATempoChange() {
        // Two bars at 120 then two at 60: four bars in all.
        val sig = Signature(4, 4)
        var bars = 0f
        repeat(2) { bars += barsIn(2000f, 120f, sig) }
        repeat(2) { bars += barsIn(4000f, 60f, sig) }
        assertEquals(VACANT_BARS, bars, 1e-4f)
    }
}

class LooperUndosTest {
    @Test fun entriesStayWithTheirDeckWhenSongsSwapRoles() {
        val undos = LooperUndos()
        var undone = ""
        undos.of(0, "A")[0 to "s1"] = { undone = "A" }
        // B's deck has nothing for the same cell, whichever song is open.
        assertTrue(undos.of(1, "B").isEmpty())
        undos.of(0, "A").remove(0 to "s1")!!()
        assertEquals("A", undone)
    }

    @Test fun anotherSongOnTheDeckStartsEmpty() {
        val undos = LooperUndos()
        val a = undos.of(1, "A")
        a[2 to "s"] = {}
        val c = undos.of(1, "C")
        assertSame(a, c)
        assertTrue(c.isEmpty())
    }
}
