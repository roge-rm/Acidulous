package com.rm.acidulous.ui

import com.rm.acidulous.engine.ParamInfo
import com.rm.acidulous.model.EngineParams
import org.junit.Test
import org.junit.Assert.assertEquals

class DragMathTest {
    private val density = 2.5f
    private val knobUnit = DragMath.KNOB_RANGE_DP * density

    @Test fun knobFullRangeIs200Dp() {
        val d = RelativeDrag(0f, knobUnit)
        assertEquals(1f, d.by(200f * density, false), 1e-5f)
    }

    @Test fun fineModeIsAQuarterSpeed() {
        val d = RelativeDrag(0.5f, knobUnit)
        assertEquals(0.5f + 0.25f * 0.2f, d.by(0.2f * knobUnit, true), 1e-5f)
    }

    @Test fun fineCanSwitchMidDrag() {
        val d = RelativeDrag(0f, 100f)
        d.by(10f, false)
        assertEquals(0.1f + 0.025f, d.by(10f, true), 1e-5f)
    }

    @Test fun overshootHasToComeBack() {
        val d = RelativeDrag(0.9f, 100f)
        d.by(50f, false)
        assertEquals(1.0f, d.by(-40f, false).coerceIn(0f, 1f), 1e-5f)
    }

    @Test fun faderMovesFromWhereItWasNotTheTouch() {
        // Touched anywhere, a 10% drag on a 300 px fader moves the value by 10% from its start.
        val d = RelativeDrag(0.4f, 300f)
        assertEquals(0.5f, d.by(30f, false), 1e-5f)
    }

    @Test fun stepPitchIsASemitonePer6Dp() {
        val d = RelativeDrag(60f, DragMath.STEP_DP * density)
        assertEquals(63, Math.round(d.by(3 * DragMath.STEP_DP * density, false)))
    }

    @Test fun volumeDb() {
        assertEquals("0.0 dB", EngineParams.volumeDbText(EngineParams.volume01(1f)))
        assertEquals("-6.0 dB", EngineParams.volumeDbText(EngineParams.volume01(0.5012f)))
        assertEquals("+3.5 dB", EngineParams.volumeDbText(1f))
        assertEquals("-inf", EngineParams.volumeDbText(0f))
    }

    @Test fun gainDb() {
        assertEquals("0.0 dB", EngineParams.gainDbText(1f))
        assertEquals("+12.0 dB", EngineParams.gainDbText(3.981f))
        assertEquals("-inf", EngineParams.gainDbText(0f))
    }

    @Test fun panAndPercentText() {
        assertEquals("C", EngineParams.panText(0f))
        assertEquals("L50", EngineParams.panText(-0.5f))
        assertEquals("R100", EngineParams.panText(1f))
        assertEquals("40%", EngineParams.percentText(0.4f))
    }

    @Test fun resetGoesToTheParameterDefault() {
        val p = ParamInfo("cutoff", 20f, 20000f, 1000f, 1, 0, "Hz")
        assertEquals(p.unmap(1000f), p.defaultNormalized, 1e-6f)
    }
}
