package com.rm.acidulous.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import com.rm.acidulous.ui.theme.Acid

/** How much of its colour an on toggle fills with. One value for every on/off/bypass chip and pad. */
internal const val TOGGLE_ON_ALPHA = 0.3f

/** The fill of an on/off toggle: its colour tinted when on, the raised surface when off. */
@Composable
internal fun toggleFill(on: Boolean, colour: Color): Color =
    if (on) colour.copy(alpha = TOGGLE_ON_ALPHA) else Acid.colors.raised

/** The text of an on/off toggle. */
@Composable
internal fun toggleInk(on: Boolean, colour: Color): Color = if (on) colour else Acid.colors.textMid

/**
 * Lays the content out at least [min] square, centred, so what's drawn can stay smaller than its
 * touch area. Put it after the clickable so the click covers the whole area.
 */
internal fun Modifier.reach(min: Dp = 36.dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val m = min.roundToPx()
    val w = maxOf(placeable.width, m.coerceIn(constraints.minWidth, constraints.maxWidth))
    val h = maxOf(placeable.height, m.coerceIn(constraints.minHeight, constraints.maxHeight))
    layout(w, h) { placeable.place((w - placeable.width) / 2, (h - placeable.height) / 2) }
}
