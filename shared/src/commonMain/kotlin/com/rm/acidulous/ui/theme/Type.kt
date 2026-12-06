package com.rm.acidulous.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Set of Material typography styles to start with
val Typography = Typography(
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )
    /* Other default text styles to override
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
    */
)

/**
 * The sizes text is set in: caption for the small print under a control,
 * label on chips, tabs and knob names, body in menus, dialogs and rows, title
 * for a heading. Big readouts and glyphs keep their own sizes.
 *
 * Words: bars and chips are lowercase, menus and dialogs sentence case. A
 * window that edits nothing closes with Done, one that edits has OK and Cancel.
 */
object AcidText {
    val caption = 10.sp
    val label = 11.sp
    val body = 12.sp
    val title = 14.sp
}
