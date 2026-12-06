package com.rm.acidulous.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Fades the content out at an edge that has more scrolled off past it. Goes before the scroll
 * modifier, like [scrollbar]; the fade shows what's behind the container.
 */
fun Modifier.edgeFade(state: ScrollState, vertical: Boolean = true, length: Dp = 18.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val max = state.maxValue
        if (max <= 0 || max == Int.MAX_VALUE) return@drawWithContent
        val size1 = if (vertical) size.height else size.width
        val len = minOf(length.toPx(), size1 / 2f)
        if (len <= 0f) return@drawWithContent
        val clear = Color.Transparent
        if (state.value > 0) {
            val brush = if (vertical) Brush.verticalGradient(listOf(clear, Color.Black), 0f, len)
                else Brush.horizontalGradient(listOf(clear, Color.Black), 0f, len)
            drawRect(brush, blendMode = BlendMode.DstIn)
        }
        if (state.value < max) {
            val brush = if (vertical) Brush.verticalGradient(listOf(Color.Black, clear), size1 - len, size1)
                else Brush.horizontalGradient(listOf(Color.Black, clear), size1 - len, size1)
            drawRect(brush, blendMode = BlendMode.DstIn)
        }
    }

/** Where a scroll position rests: the stop nearest [value], with every stop held within the scroll's range. Null when there are none. */
internal fun nearestStop(stops: Collection<Int>, value: Int, max: Int): Int? =
    stops.map { it.coerceIn(0, max.coerceAtLeast(0)) }.minByOrNull { abs(it - value) }

/** The cards of a scrolling panel report their start here, so a fling can come to rest on one. */
internal class CardStops(private val vertical: Boolean) {
    private var container = Offset.Zero
    private val starts = HashMap<Any, Int>()
    private val sizes = HashMap<Any, Int>()
    private var view = Int.MAX_VALUE
    var scrolled: () -> Int = { 0 }

    fun container(c: LayoutCoordinates) {
        container = c.positionInRoot()
        view = if (vertical) c.size.height else c.size.width
    }
    fun report(key: Any, c: LayoutCoordinates) {
        val p = c.positionInRoot() - container
        starts[key] = (if (vertical) p.y else p.x).toInt() + scrolled()
        sizes[key] = if (vertical) c.size.height else c.size.width
    }
    fun forget(key: Any) { starts.remove(key); sizes.remove(key) }
    fun all(): Collection<Int> = starts.values

    /** Whether [value] is inside a card longer than the view, or [target] is the start of one. */
    fun inLongCard(value: Int, target: Int, max: Int): Boolean = starts.any { (k, start) ->
        val size = sizes[k] ?: return@any false
        size > view && (start.coerceIn(0, max.coerceAtLeast(0)) == target || value in start..(start + size - view))
    }
}

internal val LocalCardStops = androidx.compose.runtime.compositionLocalOf<CardStops?> { null }

/** A card's report to the scroller it sits in. */
@Composable
internal fun Modifier.reportsCard(): Modifier {
    val stops = LocalCardStops.current ?: return this
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { stops.forget(key) } }
    return onGloballyPositioned { stops.report(key, it) }
}

/** Slower releases than this (px/s) stay where they are. */
private const val SNAP_MIN_VELOCITY = 300f

private class SnapFling(val state: ScrollState, val stops: CardStops, val inner: FlingBehavior) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val left = with(inner) { performFling(initialVelocity) }
        if (abs(initialVelocity) < SNAP_MIN_VELOCITY) return left
        val target = nearestStop(stops.all(), state.value, state.maxValue) ?: return left
        if (stops.inLongCard(state.value, target, state.maxValue)) return left
        var done = 0f
        animate(0f, (target - state.value).toFloat()) { v, _ -> scrollBy(v - done); done = v }
        return left
    }
}

/**
 * A scrolling row or column of cards that comes to rest on a card's start, with a fade at an edge
 * that's cut off. The cards say where they start with [reportsCard].
 */
@Composable
internal fun Modifier.cardScroll(state: ScrollState, vertical: Boolean, stops: CardStops): Modifier {
    stops.scrolled = { state.value }
    val snap = SnapFling(state, stops, ScrollableDefaults.flingBehavior())
    val base = onGloballyPositioned { stops.container(it) }
        .scrollbar(state, vertical, com.rm.acidulous.ui.theme.Acid.colors.scrollbar)
        .edgeFade(state, vertical)
    return if (vertical) base.verticalScroll(state, flingBehavior = snap) else base.horizontalScroll(state, flingBehavior = snap)
}

@Composable
fun Modifier.verticalScrollFaded(state: ScrollState): Modifier =
    scrollbar(state, true, com.rm.acidulous.ui.theme.Acid.colors.scrollbar).edgeFade(state, true).verticalScroll(state)

@Composable
fun Modifier.horizontalScrollFaded(state: ScrollState): Modifier =
    scrollbar(state, false, com.rm.acidulous.ui.theme.Acid.colors.scrollbar).edgeFade(state, false).horizontalScroll(state)
