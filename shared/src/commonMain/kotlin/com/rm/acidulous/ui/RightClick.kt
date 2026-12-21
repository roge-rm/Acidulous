package com.rm.acidulous.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Right click does what a long press does, for a mouse on the desktop, web or
 * a tablet. Touch and pens never count, so a stylus button isn't a right click.
 */
internal fun PointerEvent.isRightClick(): Boolean =
    buttons.isSecondaryPressed && changes.any { it.type == PointerType.Mouse && it.changedToDown() }

/**
 * awaitFirstDown that also takes the right mouse button, which Compose's own
 * skips, so a right click reaches [isRightClick]. Other mouse buttons are
 * still ignored.
 */
internal suspend fun AwaitPointerEventScope.awaitFirstDownAnyButton(
    requireUnconsumed: Boolean = true,
    pass: PointerEventPass = PointerEventPass.Main,
): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent(pass)
        val mouse = event.changes.any { it.type == PointerType.Mouse }
        if (mouse && !event.buttons.isPrimaryPressed && !event.buttons.isSecondaryPressed) continue
        if (event.changes.all { if (requireUnconsumed) it.changedToDown() else it.changedToDownIgnoreConsumed() }) {
            return event.changes[0]
        }
    }
}

/** Consumes the rest of a press until every button is up. */
internal suspend fun AwaitPointerEventScope.swallowPress(pass: PointerEventPass = PointerEventPass.Main) {
    while (true) {
        val event = awaitPointerEvent(pass)
        event.changes.forEach { it.consume() }
        if (event.changes.none { it.pressed }) break
    }
}

/**
 * A right click runs [action] at once with where it landed, in this node's
 * pointer scope so it can measure against its size as a tap handler does.
 * Put it before the tap and long-press handlers in the chain: it watches the
 * Initial pass (parent to child) and consumes the whole press, so the tap
 * underneath never sees it. Left button and touch pass through.
 */
fun Modifier.onRightClickAt(action: PointerInputScope.(at: Offset) -> Unit): Modifier = composed {
    val cb by rememberUpdatedState(action)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDownAnyButton(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!currentEvent.isRightClick()) return@awaitEachGesture
            down.consume()
            cb(this@pointerInput, down.position)
            swallowPress(PointerEventPass.Initial)
        }
    }
}

/** [onRightClickAt] for a long press that doesn't need the position. */
fun Modifier.onRightClick(action: () -> Unit): Modifier = onRightClickAt { action() }
