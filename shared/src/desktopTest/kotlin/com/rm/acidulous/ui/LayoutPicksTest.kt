package com.rm.acidulous.ui

import com.rm.acidulous.model.Clip
import com.rm.acidulous.model.Lane
import com.rm.acidulous.model.Machine
import com.rm.acidulous.model.LanePoint
import com.rm.acidulous.model.Track
import com.rm.acidulous.model.UnitSlot
import com.rm.acidulous.model.withEffectsSwapped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPicksTest {
    @Test fun splitStaysBetweenTheLimits() {
        assertEquals(MIXER_SPLIT_MIN, clampMixerSplit(0.01f, 1000, 100), 1e-6f)
        assertEquals(MIXER_SPLIT_MAX, clampMixerSplit(0.99f, 1000, 100), 1e-6f)
        assertEquals(0.5f, clampMixerSplit(0.5f, 1000, 100), 1e-6f)
    }

    @Test fun splitLeavesTheGridItsMinimum() {
        // 1000 px shared, the grid needs 400: the panel can take at most 0.6.
        assertEquals(0.6f, clampMixerSplit(0.75f, 1000, 400), 1e-6f)
        // Nothing fits, so the floor wins.
        assertEquals(MIXER_SPLIT_MIN, clampMixerSplit(0.5f, 1000, 900), 1e-6f)
    }

    @Test fun shortRowsNameOnlyCsAndTheRoot() {
        assertTrue(gutterShows(61, null, 14f))
        assertTrue(gutterShows(60, null, 8f))
        assertFalse(gutterShows(61, null, 8f))
        assertTrue(gutterShows(62, 2, 8f))
        assertFalse(gutterShows(63, 2, 8f))
    }

    @Test fun gutterTextShrinksWithTheRow() {
        assertEquals(10f, gutterTextSp(20f), 1e-6f)
        assertEquals(8f, gutterTextSp(10f), 1e-6f)
        assertEquals(6f, gutterTextSp(3f), 1e-6f)
    }

    @Test fun typesGroupUnderHeadings() {
        val g = groupFxTypes(listOf("Reverb", "Compressor", "Delay", "Shifter", "Eq", "Mystery", "Gate"))
        assertEquals(listOf("dynamics", "time", "filter", "pitch", "space", "other"), g.map { it.first })
        assertEquals(listOf("Compressor", "Gate"), g[0].second)
        assertEquals(listOf("Mystery"), g[5].second)
    }

    @Test fun emptyHeadingsAreLeftOut() {
        assertEquals(listOf("space"), groupFxTypes(listOf("Venue", "Width")).map { it.first })
    }

    @Test fun movingASlotTakesItsAutomation() {
        val lane = Lane(listOf(LanePoint(0, 0.5f)))
        val track = Track(
            "t", "t", Machine("Reflux"),
            effects = listOf(UnitSlot("Delay"), UnitSlot("Reverb")),
            clips = mapOf("a" to Clip(automation = mapOf("effect1:mix" to lane, "machine:cutoff" to lane))),
        )
        val moved = track.withEffectsSwapped(0, 1)
        assertEquals("Reverb", moved.effectAt(0).type)
        assertEquals("Delay", moved.effectAt(1).type)
        assertEquals(setOf("effect2:mix", "machine:cutoff"), moved.clips["a"]!!.automation.keys)
    }

    @Test fun movingOffTheEndChangesNothing() {
        val track = Track("t", "t", Machine("Reflux"), effects = listOf(UnitSlot("Delay")))
        assertEquals(track, track.withEffectsSwapped(0, 9))
    }

    @Test fun snapGoesToTheNearestCard() {
        assertEquals(120, nearestStop(listOf(0, 120, 260), 140, 400))
        assertEquals(260, nearestStop(listOf(0, 120, 260), 200, 400))
        // A card past the end of the scroll is held at the end.
        assertEquals(300, nearestStop(listOf(0, 500), 290, 300))
        assertNull(nearestStop(emptyList(), 0, 100))
    }
}
