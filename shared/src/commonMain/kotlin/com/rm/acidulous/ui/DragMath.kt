package com.rm.acidulous.ui

/**
 * The maths of a drag on a knob, fader or step, kept apart from the gesture so
 * it can be tested.
 */
object DragMath {
    /** Full range of a knob, in dp of travel. */
    const val KNOB_RANGE_DP = 200f

    /** One semitone in the step editor's pitch drag, in dp. */
    const val STEP_DP = 6f

    /** Speed in fine mode: Shift held, or a second finger down. */
    const val FINE = 0.25f
}

/**
 * A value that moves by how far a drag has gone since it started, not to where
 * the pointer is. [unitPx] is the travel that moves the value by 1.0.
 *
 * Travel adds up unclamped, so a drag past the end has to come back before the
 * value moves; callers clamp what they read.
 */
class RelativeDrag(start: Float, private val unitPx: Float) {
    private var raw = start

    /** Moves by [deltaPx] (positive raises it), a quarter as far when [fine], and returns the unclamped value. */
    fun by(deltaPx: Float, fine: Boolean): Float {
        raw += deltaPx / unitPx * (if (fine) DragMath.FINE else 1f)
        return raw
    }
}
