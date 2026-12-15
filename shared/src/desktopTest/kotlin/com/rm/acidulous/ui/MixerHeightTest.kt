package com.rm.acidulous.ui

import androidx.compose.ui.unit.dp
import com.rm.acidulous.model.MixGroup
import com.rm.acidulous.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixerHeightTest {
    private val song = Song(name = "s")

    @Test fun `the editor's mixer keeps to the fx band when one row fits`() {
        assertEquals(420.dp, editorMixerMax(song, 420.dp))
    }

    @Test fun `a short band still holds one row at the shortest fader`() {
        assertEquals(mixerMinHeight(song), editorMixerMax(song, 300.dp))
        assertTrue(mixerMinHeight(song) < mixerBarHeight(song))
    }

    @Test fun `a group adds the output row`() {
        val grouped = song.copy(master = song.master.copy(groups = listOf(MixGroup())))
        assertEquals(mixerMinHeight(song) + 40.dp, mixerMinHeight(grouped))
    }

    // A compact strip less its knobs is 58 dp, the output sharing the mute
    // and solo row. Each knob is its dial and 22 dp of words.
    @Test fun `a phone sideways gets compact strips that fit`() {
        for (h in listOf(180, 200, 230, 255)) {
            val dial = compactKnobDial(h.dp)
            assertNotNull("height $h", dial)
            assertTrue("height $h", 58f + 3 * (dial!!.value + 22f) <= h + 1e-3f)
            assertTrue(dial.value >= 14f)
        }
    }

    @Test fun `compact knobs stop growing at their largest`() {
        assertEquals(26.dp, compactKnobDial(400.dp))
    }

    @Test fun `too short even for compact strips scrolls instead`() {
        assertNull(compactKnobDial(160.dp))
    }
}
