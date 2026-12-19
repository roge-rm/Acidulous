package com.rm.acidulous.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit

/** The icons a transport pill can show. */
enum class BarIcon { Undo, Redo, Panel, Record, Armed, Play, Stop }

/**
 * A transport pill's icon, drawn on a 24 unit square centred on 12,12 and
 * shown [size] across. Each shape is centred by eye, so the play triangle
 * sits a little right of its box. [click] adds a note beside the record
 * circle, with the pair centred together.
 */
@Composable
fun BarIconView(icon: BarIcon, colour: Color, size: TextUnit, click: Boolean = false) {
    // Unspecified takes the button's content colour, which is faint when disabled.
    val ink = colour.takeOrElse { LocalContentColor.current }
    val side = with(LocalDensity.current) { size.toDp() }
    Canvas(Modifier.size(side)) {
        scale(this.size.minDimension / 24f, pivot = Offset.Zero) { drawBarIcon(icon, ink, click) }
    }
}

private fun DrawScope.drawBarIcon(icon: BarIcon, ink: Color, click: Boolean) {
    val line = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val c = 12f
    when (icon) {
        BarIcon.Undo -> undoArrow(ink, line)
        BarIcon.Redo -> scale(-1f, 1f, pivot = Offset(c, c)) { undoArrow(ink, line) }
        // Up on the left, down on the right.
        BarIcon.Panel -> {
            arrow(ink, line, x = c - 4f, from = c + 8f, to = c - 8f)
            arrow(ink, line, x = c + 4f, from = c - 8f, to = c + 8f)
        }
        BarIcon.Record, BarIcon.Armed -> {
            // With the click on, the circle and note share the centre.
            val x = if (click) c - 4.5f else c
            val r = if (click) 6.5f else 8f
            if (icon == BarIcon.Armed) drawCircle(ink, r, Offset(x, c))
            else drawCircle(ink, r - 1f, Offset(x, c), style = line)
            if (click) note(ink, c + 5.5f)
        }
        // A triangle 16 tall and 14 wide. Its box is moved 1.5 right, so the
        // weight of the shape rather than its box sits on the centre.
        BarIcon.Play -> {
            val left = c - 7f + 1.5f
            drawPath(Path().apply {
                moveTo(left, c - 8f); lineTo(left + 14f, c); lineTo(left, c + 8f); close()
            }, ink)
            // A thin outline over the fill rounds its corners.
            drawPath(Path().apply {
                moveTo(left, c - 8f); lineTo(left + 14f, c); lineTo(left, c + 8f); close()
            }, ink, style = Stroke(width = 1f, join = StrokeJoin.Round))
        }
        BarIcon.Stop -> drawRoundRect(ink, Offset(c - 6.5f, c - 6.5f), Size(13f, 13f), CornerRadius(1.5f))
    }
}

/**
 * An arrow curving anticlockwise over the top from the lower right, its
 * head on the left pointing down.
 */
private fun DrawScope.undoArrow(ink: Color, line: Stroke) {
    val cx = 13.75f
    val cy = 13.75f
    val r = 8f
    // From 40 degrees below the right, round over the top to the left.
    drawArc(ink, 40f, -220f, false, Offset(cx - r, cy - r), Size(2 * r, 2 * r), style = line)
    // The head, on the arc's left end at cx - r, pointing down.
    val tip = cx - r
    drawPath(Path().apply {
        moveTo(tip - 4.5f, cy - 1f); lineTo(tip + 4.5f, cy - 1f); lineTo(tip, cy + 5.5f); close()
    }, ink)
}

/** A vertical arrow at [x], its shaft from [from] and its head at [to]. */
private fun DrawScope.arrow(ink: Color, line: Stroke, x: Float, from: Float, to: Float) {
    val dir = if (to < from) -1f else 1f
    val head = 6f
    drawLine(ink, Offset(x, from), Offset(x, to - dir * head * 0.6f), line.width, StrokeCap.Round)
    drawPath(Path().apply {
        moveTo(x, to); lineTo(x - 4f, to - dir * head); lineTo(x + 4f, to - dir * head); close()
    }, ink)
}

/** An eighth note with its head's centre at [x], the stem up and a flag. */
private fun DrawScope.note(ink: Color, x: Float) {
    val headY = 15.5f
    drawOval(ink, Offset(x - 2.6f, headY - 2f), Size(5.2f, 4f))
    val stemX = x + 2.1f
    drawLine(ink, Offset(stemX, headY), Offset(stemX, 5.5f), 1.4f)
    drawPath(Path().apply {
        moveTo(stemX, 5.5f); cubicTo(stemX + 1f, 8f, stemX + 4f, 8.5f, stemX + 3f, 11.5f)
    }, ink, style = Stroke(width = 1.4f, cap = StrokeCap.Round))
}
