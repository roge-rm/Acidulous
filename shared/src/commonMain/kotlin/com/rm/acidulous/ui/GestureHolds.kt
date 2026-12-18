package com.rm.acidulous.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.rm.acidulous.model.GestureHold
import com.rm.acidulous.model.GestureHolds

/** One control's gesture hold, ended if the control leaves the screen mid-drag. */
@Composable
fun rememberGestureHold(): GestureHold {
    val hold = remember { GestureHold() }
    DisposableEffect(hold) { onDispose { hold.end() } }
    return hold
}

/** A hold per control name, all ended if the panel leaves the screen mid-drag. */
@Composable
fun rememberGestureHolds(): GestureHolds {
    val holds = remember { GestureHolds() }
    DisposableEffect(holds) { onDispose { holds.endAll() } }
    return holds
}
