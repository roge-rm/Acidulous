package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import com.rm.acidulous.ui.theme.Acid
import kotlinx.coroutines.delay

/**
 * A small triangle in the top right corner, on every button that does
 * something else when held. The same mark everywhere.
 */
fun Modifier.holdMark(): Modifier = composed {
    val colour = Acid.colors.textFaint
    drawWithContent {
        drawContent()
        val s = 6.dp.toPx()
        val inset = 3.dp.toPx()
        val right = size.width - inset
        val path = Path().apply {
            moveTo(right - s, inset)
            lineTo(right, inset)
            lineTo(right, inset + s)
            close()
        }
        drawPath(path, colour)
    }
}

/** The one tooltip showing, set by whichever control the pointer is over. */
private object Hints {
    var owner by mutableStateOf<Any?>(null)
    var text by mutableStateOf<String?>(null)
    var bounds by mutableStateOf(Rect.Zero)

    fun show(who: Any, what: String, where: Rect) { owner = who; text = what; bounds = where }
    fun hide(who: Any) { if (owner === who) { owner = null; text = null } }
}

/**
 * A name in a tooltip while a mouse is over this, on desktop and in the
 * browser. Nothing on a phone. Needs [HintHost] once in the app.
 */
fun Modifier.hint(text: String?): Modifier =
    if (text == null || !hoverTooltips) this else composed {
        val who = remember { Any() }
        val latest by rememberUpdatedState(text)
        var bounds by remember { mutableStateOf(Rect.Zero) }
        DisposableEffect(who) { onDispose { Hints.hide(who) } }
        this
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .pointerInput(who) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> Hints.show(who, latest, bounds)
                            PointerEventType.Exit, PointerEventType.Press -> Hints.hide(who)
                        }
                    }
                }
            }
    }

/** Draws the tooltip for [hint], after a short wait. */
@Composable
fun HintHost() {
    if (!hoverTooltips) return
    val text = Hints.text
    var shown by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text) {
        shown = false
        if (text != null) { delay(500); shown = true }
    }
    if (!shown || text == null) return
    val at = Hints.bounds
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    Popup(
        popupPositionProvider = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
            ): IntOffset {
                val x = (at.center.x.toInt() - popupContentSize.width / 2)
                    .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                // Below the control, or above it when there's no room.
                val below = at.bottom.toInt() + gap
                val y = if (below + popupContentSize.height <= windowSize.height) below
                    else (at.top.toInt() - gap - popupContentSize.height).coerceAtLeast(0)
                return IntOffset(x, y)
            }
        },
    ) {
        Text(
            text, color = Acid.colors.text, fontSize = AcidText.body,
            modifier = Modifier.background(Acid.colors.card, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
