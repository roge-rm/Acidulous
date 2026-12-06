package com.rm.acidulous.ui

import androidx.compose.ui.unit.dp
import com.rm.acidulous.model.MixGroup
import com.rm.acidulous.model.Song
import org.junit.Assert.assertEquals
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
}
