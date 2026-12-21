package com.rm.acidulous.desktop

import androidx.compose.ui.window.WindowPlacement
import com.rm.acidulous.util.PrefStore
import java.awt.GraphicsEnvironment
import java.awt.Rectangle

/**
 * The main window as it was left: the last floating (unmaximised) bounds, in
 * dp, which on desktop are AWT's screen units, and how it was placed. [before]
 * is what F11 goes back to when [placement] is full screen.
 */
internal data class WindowPrefs(
    val x: Int?,
    val y: Int?,
    val width: Int,
    val height: Int,
    val placement: WindowPlacement,
    val before: WindowPlacement = WindowPlacement.Floating,
) {
    fun save(store: PrefStore) {
        store.edit().apply {
            if (x != null && y != null) putInt(KEY_X, x).putInt(KEY_Y, y) else remove(KEY_X).remove(KEY_Y)
            putInt(KEY_W, width)
            putInt(KEY_H, height)
            putString(KEY_PLACEMENT, placement.name)
            putString(KEY_BEFORE, before.name)
        }.apply()
    }

    /**
     * Fitted to [screens]: the size no bigger than the largest one, and the
     * position dropped (the platform picks one) when the title bar wouldn't
     * be on any of them, like after a monitor is unplugged.
     */
    fun fitted(screens: List<Rectangle>): WindowPrefs {
        if (screens.isEmpty()) return this
        val w = width.coerceIn(MIN_SIZE, screens.maxOf { it.width }.coerceAtLeast(MIN_SIZE))
        val h = height.coerceIn(MIN_SIZE, screens.maxOf { it.height }.coerceAtLeast(MIN_SIZE))
        val left = x
        val top = y
        val onScreen = left != null && top != null && run {
            // The top strip of the window, where it can be grabbed and moved.
            val grab = Rectangle(left, top, w, TITLE_STRIP)
            screens.any { s ->
                val i = s.intersection(grab)
                !i.isEmpty && i.width >= minOf(MIN_VISIBLE, w) && i.height >= minOf(MIN_VISIBLE, TITLE_STRIP)
            }
        }
        return copy(x = if (onScreen) x else null, y = if (onScreen) y else null, width = w, height = h)
    }

    /**
     * The area it fills when maximised (the screen's work area, [work]) or
     * full screen (the whole screen), on the screen its title bar was on, or
     * the first one. Null when it's floating.
     */
    fun placedOn(screens: List<Rectangle>, work: List<Rectangle>): Rectangle? {
        if (placement == WindowPlacement.Floating || screens.isEmpty()) return null
        val left = x
        val top = y
        val i = if (left != null && top != null) {
            screens.indexOfFirst { it.contains(left + minOf(width, MIN_VISIBLE) / 2, top + TITLE_STRIP / 2) }.coerceAtLeast(0)
        } else 0
        return if (placement == WindowPlacement.Maximized) work.getOrNull(i) ?: screens[i] else screens[i]
    }

    companion object {
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private const val KEY_W = "width"
        private const val KEY_H = "height"
        private const val KEY_PLACEMENT = "placement"
        private const val KEY_BEFORE = "before"
        private const val MIN_SIZE = 200
        private const val TITLE_STRIP = 32
        private const val MIN_VISIBLE = 64

        /** What was saved, or null on a first run. */
        fun load(store: PrefStore): WindowPrefs? {
            val w = store.getInt(KEY_W, 0)
            val h = store.getInt(KEY_H, 0)
            if (w <= 0 || h <= 0) return null
            val x = store.getString(KEY_X, null)?.toIntOrNull()
            val y = store.getString(KEY_Y, null)?.toIntOrNull()
            return WindowPrefs(
                x = if (x != null && y != null) x else null,
                y = if (x != null && y != null) y else null,
                width = w,
                height = h,
                placement = placementOf(store.getString(KEY_PLACEMENT, null)),
                before = placementOf(store.getString(KEY_BEFORE, null)).takeIf { it != WindowPlacement.Fullscreen }
                    ?: WindowPlacement.Floating,
            )
        }

        private fun placementOf(name: String?) =
            WindowPlacement.entries.firstOrNull { it.name == name } ?: WindowPlacement.Floating

        /** [placedOn] with this display's screens. */
        fun placedBounds(prefs: WindowPrefs): Rectangle? = runCatching {
            val configs = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration }
            val work = configs.map { c ->
                val bounds = c.bounds
                val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(c)
                Rectangle(
                    bounds.x + insets.left,
                    bounds.y + insets.top,
                    bounds.width - insets.left - insets.right,
                    bounds.height - insets.top - insets.bottom,
                )
            }
            prefs.placedOn(configs.map { it.bounds }, work)
        }.getOrNull()

        /** Every screen's bounds, in AWT's units. Empty if there's no display. */
        fun screens(): List<Rectangle> = runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
        }.getOrDefault(emptyList())
    }
}
