package com.rm.acidulous.desktop

import androidx.compose.ui.window.WindowPlacement
import com.rm.acidulous.util.FilePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.Rectangle
import java.io.File

class WindowPrefsTest {
    private val screen = Rectangle(0, 0, 1920, 1080)

    @Test
    fun savesAndLoadsMaximised() {
        val file = File.createTempFile("window", ".properties").apply { deleteOnExit() }
        WindowPrefs(100, 50, 1000, 700, WindowPlacement.Maximized).save(FilePrefs(file))
        assertEquals(WindowPrefs(100, 50, 1000, 700, WindowPlacement.Maximized), WindowPrefs.load(FilePrefs(file)))
    }

    @Test
    fun fullScreenKeepsWhatF11GoesBackTo() {
        val file = File.createTempFile("window", ".properties").apply { deleteOnExit() }
        WindowPrefs(null, null, 1000, 700, WindowPlacement.Fullscreen, WindowPlacement.Maximized).save(FilePrefs(file))
        val back = WindowPrefs.load(FilePrefs(file))!!
        assertEquals(WindowPlacement.Fullscreen, back.placement)
        assertEquals(WindowPlacement.Maximized, back.before)
        assertNull(back.x)
    }

    @Test
    fun nothingSavedIsNull() {
        val file = File.createTempFile("window", ".properties").apply { delete() }
        assertNull(WindowPrefs.load(FilePrefs(file)))
    }

    @Test
    fun offEveryScreenDropsThePosition() {
        val fit = WindowPrefs(3000, 200, 1000, 700, WindowPlacement.Floating).fitted(listOf(screen))
        assertNull(fit.x)
        assertNull(fit.y)
    }

    @Test
    fun onScreenKeepsItAndShrinksToFit() {
        val fit = WindowPrefs(100, 50, 2500, 1400, WindowPlacement.Floating).fitted(listOf(screen))
        assertEquals(WindowPrefs(100, 50, 1920, 1080, WindowPlacement.Floating), fit)
    }

    @Test
    fun onTheSecondScreen() {
        val fit = WindowPrefs(2000, 100, 800, 600, WindowPlacement.Floating)
            .fitted(listOf(screen, Rectangle(1920, 0, 1280, 1024)))
        assertEquals(2000, fit.x)
    }

    @Test
    fun placedFillsTheScreenItWasOn() {
        val second = Rectangle(1920, 0, 1280, 1024)
        val screens = listOf(screen, second)
        val work = listOf(Rectangle(0, 0, 1920, 1040), Rectangle(1920, 0, 1280, 984))
        assertNull(WindowPrefs(2000, 100, 800, 600, WindowPlacement.Floating).placedOn(screens, work))
        assertEquals(work[1], WindowPrefs(2000, 100, 800, 600, WindowPlacement.Maximized).placedOn(screens, work))
        assertEquals(second, WindowPrefs(2000, 100, 800, 600, WindowPlacement.Fullscreen).placedOn(screens, work))
        assertEquals(work[0], WindowPrefs(null, null, 800, 600, WindowPlacement.Maximized).placedOn(screens, work))
    }
}
