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

    // Stacked: two songs one above the other.
    private val sceneH = 54f
    private val cellH = 56f
    private val band = 40f

    @Test fun autoStacksUprightOnly() {
        assertTrue(stackDecks(TwoSongs.Auto, ScreenShape.Tall))
        assertFalse(stackDecks(TwoSongs.Auto, ScreenShape.Wide))
        assertFalse(stackDecks(TwoSongs.Auto, ScreenShape.Square))
    }

    // The Fire HD 8 is 1280 x 800 px at 213 dpi, about 961 x 601 dp, and
    // with its status and navigation bars showing about 961 x 529.
    @Test fun autoIsSideBySideOnTheFireSideways() {
        for (h in listOf(601f, 529f)) {
            assertEquals(ScreenShape.Wide, shapeOf(961f, h))
            assertFalse(stackDecks(TwoSongs.Auto, shapeOf(961f, h)))
        }
        assertEquals(ScreenShape.Tall, shapeOf(601f, 961f))
        assertTrue(stackDecks(TwoSongs.Auto, shapeOf(601f, 961f)))
    }

    @Test fun theChoiceOverridesTheShape() {
        for (shape in ScreenShape.entries) {
            assertTrue(stackDecks(TwoSongs.Stacked, shape))
            assertFalse(stackDecks(TwoSongs.SideBySide, shape))
        }
    }

    @Test fun twoLongSongsGetHalfEach() {
        val (a, b) = stackHeights(640f, band, 900f, 700f)
        assertEquals(300f, a, 1e-4f)
        assertEquals(300f, b, 1e-4f)
    }

    @Test fun aShortSongLeavesItsRoomToTheOther() {
        val (a, b) = stackHeights(640f, band, 200f, 900f)
        assertEquals(200f, a, 1e-4f)
        assertEquals(400f, b, 1e-4f)
        val (a2, b2) = stackHeights(640f, band, 900f, 150f)
        assertEquals(450f, a2, 1e-4f)
        assertEquals(150f, b2, 1e-4f)
    }

    @Test fun twoShortSongsTakeWhatTheyNeed() {
        val (a, b) = stackHeights(640f, band, 200f, 250f)
        assertEquals(200f, a, 1e-4f)
        assertEquals(250f, b, 1e-4f)
    }

    @Test fun stackedNeverOverflows() {
        for (gridH in listOf(0f, 30f, 300f, 640f, 1200f)) for (needA in listOf(0f, 100f, 900f)) for (needB in listOf(0f, 100f, 900f)) {
            val (a, b) = stackHeights(gridH, band, needA, needB)
            assertTrue(a >= 0f && b >= 0f)
            assertTrue(a + b + band <= maxOf(gridH, band) + 1e-3f)
        }
    }

    @Test fun aPhoneShowsThreeRowsOfEachSong() {
        // A Pixel 5 upright: 851 dp less the header, crossfader and bottom bar.
        val gridH = 600f
        val need = sceneH + cellH * 10
        val (a, b) = stackHeights(gridH, band, need, need)
        assertTrue("A shows ${(a - sceneH) / cellH} rows", (a - sceneH) / cellH >= 3f)
        assertTrue("B shows ${(b - sceneH) / cellH} rows", (b - sceneH) / cellH >= 3f)
    }

    @Test fun stackedFitUsesHalfTheHeightAndTheFullWidth() {
        // An upright tablet: 800 by 1100 dp, 6 tracks, 6 and 4 scenes.
        val (zx, zy) = gridFit(800f, 1100f, 3f, 6, 4, 6, split = false, stacked = true)
        val half = (1100f - band) / 2
        assertTrue(zy > 1f)
        assertTrue((sceneH + cellH * 7) * zy <= half + 1e-3f)
        assertTrue((trackW + cellW * 6) * zx + addW <= 800f + 1e-3f)
        assertTrue(zx >= 1f && zy >= 1f)
        assertTrue(zy <= zx * 1.6f + 1e-4f && zx <= zy * 1.6f + 1e-4f)
    }
}
