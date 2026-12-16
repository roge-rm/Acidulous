package com.rm.acidulous.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/**
 * True when the window is wider than it is tall.
 *
 * Uses the window size instead of `Configuration.ORIENTATION`, which is about
 * the device and is wrong in split screen and on foldables.
 */
@Composable
fun isLandscape(): Boolean = screenShape() == ScreenShape.Wide

/**
 * The window's shape. Square screens (the Titan Pocket's 716 x 720, the
 * Clicks Communicator's 1080 x 1280) get their own layout since neither the
 * tall nor the wide one fits them.
 */
enum class ScreenShape { Tall, Wide, Square }

/**
 * This window's shape. Square means the long side is less than [SquareRatio]
 * times the short side and the short side is phone sized. [SquareShortMax]
 * keeps 4:3 tablets on the normal layouts, which work fine there.
 */
@Composable
fun screenShape(): ScreenShape {
    val size = LocalWindowInfo.current.containerSize
    if (size.width <= 0 || size.height <= 0) return ScreenShape.Tall
    return with(androidx.compose.ui.platform.LocalDensity.current) {
        shapeOf(size.width.toDp().value, size.height.toDp().value)
    }
}

/** The shape of a window [widthDp] by [heightDp]: see [screenShape]. */
fun shapeOf(widthDp: Float, heightDp: Float): ScreenShape {
    val long = maxOf(widthDp, heightDp)
    val short = minOf(widthDp, heightDp)
    return when {
        long / short < SquareRatio && short < SquareShortMax.value -> ScreenShape.Square
        widthDp > heightDp -> ScreenShape.Wide
        else -> ScreenShape.Tall
    }
}

/** The Clicks is 1.19; the squarest ordinary phone is past 1.9. */
private const val SquareRatio = 1.4f
private val SquareShortMax = 600.dp

/**
 * True on a tablet: the short side is at least [LargeShortMin], the same line
 * as Android's `sw600dp`. Used by the editor and the song grid.
 */
@Composable
fun largeScreen(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    if (size.width <= 0 || size.height <= 0) return false
    val shortDp = with(androidx.compose.ui.platform.LocalDensity.current) { minOf(size.width, size.height).toDp() }
    return shortDp >= LargeShortMin
}

private val LargeShortMin = 600.dp

/**
 * Gives [content] the size it's actually laid out in as the window size.
 *
 * On Android the window size comes from WindowMetricsCalculator, which on
 * the Fire HD 8 (Android 9) still gave the old size after a rotation the
 * activity handles itself, so sideways got the upright layout and the other
 * way round. The size the root is measured at is always the current one.
 */
@Composable
fun MeasuredWindow(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(androidx.compose.ui.Modifier.fillMaxSize()) {
        val outer = LocalWindowInfo.current
        val measured = if (constraints.hasBoundedWidth && constraints.hasBoundedHeight) {
            androidx.compose.ui.unit.IntSize(constraints.maxWidth, constraints.maxHeight)
        } else {
            outer.containerSize
        }
        val info = androidx.compose.runtime.remember(outer, measured) {
            object : androidx.compose.ui.platform.WindowInfo {
                override val isWindowFocused get() = outer.isWindowFocused
                override val keyboardModifiers get() = outer.keyboardModifiers
                override val containerSize get() = measured
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalWindowInfo provides info) { content() }
    }
}
