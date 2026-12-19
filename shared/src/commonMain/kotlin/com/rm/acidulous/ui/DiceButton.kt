package com.rm.acidulous.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A die showing five, as a button with no label: [description] is for
 * TalkBack. Drawn in the content colour, so it suits a text field's trailing
 * icon.
 */
@Composable
fun DiceButton(description: String, onClick: () -> Unit) {
    val ink = LocalContentColor.current
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) {
            // A 24 unit square: a rounded face 18 across and five pips.
            val u = size.minDimension / 24f
            val stroke = 1.8f * u
            drawRoundRect(
                ink, topLeft = Offset(3f * u, 3f * u), size = Size(18f * u, 18f * u),
                cornerRadius = CornerRadius(4f * u), style = Stroke(stroke),
            )
            val r = 1.9f * u
            for ((x, y) in listOf(8f to 8f, 16f to 8f, 12f to 12f, 8f to 16f, 16f to 16f)) {
                drawCircle(ink, r, Offset(x * u, y * u))
            }
        }
    }
}

