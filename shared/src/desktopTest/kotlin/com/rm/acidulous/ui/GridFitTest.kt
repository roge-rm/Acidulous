package com.rm.acidulous.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GridFitTest {
    // The base sizes in MainScreen.kt, dp.
    private val trackW = 96f
    private val cellW = 84f
    private val dividerW = 76f
    private val addW = 28f

    @Test fun twoSongsGoSideBySideOnAnUprightTablet() {
        assertTrue(deckSplit(800f, 6))
    }

    @Test fun twoSongsShareOneScrollOnATabletSideways() {
        assertFalse(deckSplit(1200f, 6))
    }

    @Test fun bothBlocksShowTheirTracksAndFirstScene() {
        for (gridH in listOf(700f, 1000f, 2000f)) {
            val (zx, zy) = gridFit(800f, gridH, 3f, 6, 6, 9, split = true)
            val half = (800f - dividerW) / 2
            assertTrue("height $gridH", (trackW + cellW) * zx <= half)
            assertTrue(zx >= 1f && zy >= 1f)
            assertTrue(zy <= zx * 1.6f + 1e-4f && zx <= zy * 1.6f + 1e-4f)
        }
    }

    @Test fun sideBySideCellsGrowWithTheHeight() {
        // A tall grid: the height wants 3x, so the width follows to keep a tile.
        val (zx, zy) = gridFit(800f, 2000f, 3f, 6, 6, 9, split = true)
        assertEquals(3f / 1.6f, zx, 1e-4f)
        assertEquals(3f, zy, 1e-4f)
    }

    @Test fun splitCountsTheSlimAddSceneColumn() {
        // 96 + 84 * 6 + 28 + 76 + 96 + 84 = 884: one dp short splits, the full width doesn't.
        assertTrue(deckSplit(883f, 6))
        assertFalse(deckSplit(884f, 6))
    }

    @Test fun twoSongsOnOneScrollFitBothBlocks() {
        val (zx, _) = gridFit(1600f, 700f, 3f, 3, 3, 4, split = false)
        assertTrue((trackW * 2 + cellW * 6) * zx + addW + dividerW <= 1600f * 0.98f + 1e-3f)
    }

    @Test fun oneSongFitIsUnchanged() {
        val gridW = 800f
        val gridH = 1000f
        val (zx, zy) = gridFit(gridW, gridH, 3f, 6, null, 9, split = false)
        var ex = ((gridW * 0.98f - addW) / (trackW + cellW * 6)).coerceIn(1f, 3f)
        var ey = (gridH * 0.98f / (54f + 56f * 10)).coerceIn(1f, 3f)
        ex = ex.coerceAtMost(ey * 1.6f)
        ey = ey.coerceAtMost(ex * 1.6f)
        assertEquals(ex, zx, 1e-5f)
        assertEquals(ey, zy, 1e-5f)
    }
}
