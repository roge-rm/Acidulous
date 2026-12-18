package com.rm.acidulous.midi.launchpad

import com.rm.acidulous.midi.exquis.ExquisSurface
import com.rm.acidulous.midi.exquis.ExquisSurface.padOf
import com.rm.acidulous.midi.exquis.XqPage
import com.rm.acidulous.midi.exquis.XqState
import com.rm.acidulous.midi.launchpad.LaunchpadPro.Button
import com.rm.acidulous.midi.launchpad.LaunchpadPro.Control
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Launchpad and Exquis with a second song loaded beside the open one, fed MIDI as the devices send it. */
class TwoSongsTest {
    private val red = Rgb.of(127, 0, 0)
    private val blue = Rgb.of(0, 0, 127)
    private val open = listOf(LpTrack(red, clips = setOf(0, 1, 2)), LpTrack(blue, clips = setOf(2)))
    // The second song: six scenes, its first track playing scene 1.
    private val second = LpSong(
        listOf(LpTrack(blue, clips = setOf(0, 1, 5), playingScene = 1), LpTrack(red, clips = setOf(3)), LpTrack(red, clips = setOf(0))),
        scenes = 6,
    )
    private val two = LpView(tracks = open, scenes = 3, clipMode = true, other = second, crossfader = 0.5f)
    private val session = LpState(page = LpPage.Session)

    /** A pad press as note-on [note], as LaunchpadController reads it. */
    private fun note(view: LpView, state: LpState, note: Int) =
        Surface.press(view, state, LaunchpadPro.padOf(note)!!, 100)

    /** A button press as CC [cc]. */
    private fun cc(view: LpView, state: LpState, cc: Int) =
        Surface.press(view, state, LaunchpadPro.controlOfCc(cc)!!, 127)

    private fun padNote(row: Int, col: Int) = LaunchpadPro.ledOf(Control.Pad(row, col))

    @Test
    fun `the second song's block follows the divider`() {
        assertEquals(10, Surface.columns(two))
        assertEquals(LpColumn.Open(2), Surface.column(two, 2))
        assertEquals(LpColumn.Divider, Surface.column(two, 3))
        assertEquals(LpColumn.Other(0), Surface.column(two, 4))
        assertEquals(3, Surface.rows(two))
        val leds = Surface.render(two, session)
        // Top row is track 1: the open song's clips, the grey divider, then the second song's.
        assertEquals(Rgb.scale(red, 0.3f), leds[padNote(7, 0)])
        assertEquals(Surface.DIVIDER, leds[padNote(7, 3)])
        assertEquals(Rgb.scale(blue, 0.3f), leds[padNote(7, 4)])
        assertEquals(Surface.pulse(blue, 0f), leds[padNote(7, 5)])
        // Its third track, which the open song doesn't have.
        assertEquals(Rgb.scale(red, 0.3f), leds[padNote(5, 4)])
        // Scene buttons: green for the open song, grey on the divider, violet for the second.
        assertEquals(Rgb.scale(Rgb.GREEN, 0.25f), leds[LaunchpadPro.ledOf(Control.Track(0))])
        assertEquals(Surface.DIVIDER, leds[LaunchpadPro.ledOf(Control.Track(3))])
        assertEquals(Rgb.scale(Surface.OTHER_SCENE, 0.3f), leds[LaunchpadPro.ledOf(Control.Track(4))])
        assertEquals(Surface.pulse(Surface.OTHER_SCENE, 0f), leds[LaunchpadPro.ledOf(Control.Track(5))])
    }

    @Test
    fun `paging right goes across the divider to the second song's last scene`() {
        var s = session
        repeat(5) { s = cc(two, s, Button.Right.cc).first }
        // Ten columns, eight in view.
        assertEquals(2, s.sceneOffset)
        val leds = Surface.render(two, s)
        assertEquals(Rgb.OFF, leds[Button.Right.cc])
        assertEquals(Rgb.WHITE, leds[Button.Left.cc])
        assertEquals(Surface.DIVIDER, leds[padNote(7, 1)])
        // The last column is the second song's sixth scene.
        assertEquals(Rgb.scale(blue, 0.3f), leds[padNote(7, 7)])
        // Down reaches the second song's third track.
        repeat(3) { s = cc(two, s, Button.Down.cc).first }
        assertEquals(0, s.trackOffset)
    }

    @Test
    fun `a pad on the second song launches there and selects its track`() {
        val (_, acts) = note(two, session, padNote(7, 5))
        assertEquals(listOf(LpAction.SelectTrack(0, true), LpAction.LaunchClip(0, 1, true)), acts)
        // The open song's pads stay the open song's.
        assertEquals(listOf(LpAction.SelectTrack(0), LpAction.LaunchClip(0, 1)), note(two, session, padNote(7, 1)).second)
        // The divider does nothing.
        assertEquals(emptyList<LpAction>(), note(two, session, padNote(7, 3)).second)
        // Clear held clears the second song's clip.
        val clearing = session.copy(held = setOf(Button.Clear))
        assertEquals(listOf(LpAction.ClearClip(0, 0, true)), note(two, clearing, padNote(7, 4)).second)
    }

    @Test
    fun `scene buttons act on their own song`() {
        assertEquals(listOf(LpAction.PlayScene(1)), cc(two, session, 102).second)
        assertEquals(emptyList<LpAction>(), cc(two, session, 104).second)
        assertEquals(listOf(LpAction.PlayScene(0, true)), cc(two, session, 105).second)
    }

    @Test
    fun `track buttons follow the song last pressed`() {
        val played = two.copy(played = 0, playedOther = true)
        val leds = Surface.render(played, session)
        // The second song's three tracks, its first lit as played.
        assertEquals(blue, leds[LaunchpadPro.ledOf(Control.Scene(0))])
        assertEquals(Rgb.scale(red, 0.2f), leds[LaunchpadPro.ledOf(Control.Scene(2))])
        val muting = session.copy(held = setOf(Button.Mute))
        assertEquals(listOf(LpAction.ToggleMute(2, true)), Surface.press(played, muting, Control.Scene(2), 127).second)
    }

    @Test
    fun `perform pads play the played song's track and let go there`() {
        val perform = LpState(page = LpPage.Perform)
        val played = two.copy(played = 2, playedOther = true)
        val (held, on) = Surface.press(played, perform, Control.Pad(7, 2), 100)
        assertEquals(listOf(LpAction.PerformParam("repeat", 3 / 5f, track = 2, other = true)), on)
        // Let go after the played track moved to the open song: it still goes where it was held.
        val moved = two.copy(played = 1)
        assertEquals(listOf(LpAction.PerformParam("repeat", 0f, track = 2, other = true)), Surface.release(held, Control.Pad(7, 2)).second)
        val (_, open) = Surface.press(moved, perform, Control.Pad(4, 1), 100)
        assertEquals(listOf(LpAction.PerformParam("killlow", 1f, track = 1, other = false)), open)
    }

    @Test
    fun `with one song, or in song mode, nothing reaches across`() {
        val one = two.copy(other = null, crossfader = null)
        assertEquals(3, Surface.columns(one))
        assertEquals(LpColumn.None, Surface.column(one, 3))
        assertEquals(Rgb.OFF, Surface.render(one, session)[padNote(7, 3)])
        val songMode = two.copy(clipMode = false)
        assertEquals(3, Surface.columns(songMode))
        assertEquals(Rgb.OFF, Surface.render(songMode, session)[padNote(7, 3)])
    }

    @Test
    fun `Fixed Length jumps to the other song's block and back, with focus`() {
        // From the open song's second scene to the second song's second scene, from any page.
        val (there, acts) = cc(two, LpState(page = LpPage.Note, sceneOffset = 1), Button.FixedLength.cc)
        assertEquals(LpPage.Session, there.page)
        assertEquals(2, there.sceneOffset) // column 5 would leave the view short; the last full view
        assertEquals(listOf(LpAction.FocusSong(true)), acts)
        assertEquals(Surface.pulse(blue, 0f), Surface.render(two, there)[padNote(7, 3)])
        // Lit in the colour of the song it goes to.
        assertEquals(Surface.OTHER_SCENE, Surface.render(two, session)[Button.FixedLength.cc])
        val focused = two.copy(focusOther = true)
        assertEquals(Rgb.GREEN, Surface.render(focused, there)[Button.FixedLength.cc])
        val (back, backActs) = cc(focused, there, Button.FixedLength.cc)
        assertEquals(0, back.sceneOffset)
        assertEquals(listOf(LpAction.FocusSong(false)), backActs)
        // A longer second song keeps the scene: open scene 1 to its scene 1.
        val long = two.copy(other = second.copy(scenes = 20))
        assertEquals(5, cc(long, session.copy(sceneOffset = 1), Button.FixedLength.cc).first.sceneOffset)
        // With one song it's dark and does nothing.
        val one = two.copy(other = null, crossfader = null)
        assertEquals(Rgb.OFF, Surface.render(one, session)[Button.FixedLength.cc])
        assertEquals(session to emptyList<LpAction>(), cc(one, session, Button.FixedLength.cc))
    }

    @Test
    fun `the view follows the focus to a song with none of its columns showing`() {
        // An open song of eight scenes fills the Launchpad's view; fifteen columns in all.
        val wide = two.copy(scenes = 8)
        val focused = wide.copy(focusOther = true)
        assertEquals(7, Surface.follow(focused, 0, 8))
        // Back on the open song from there: its scene 7 still shows, so the view stays.
        assertNull(Surface.follow(wide, 7, 8))
        // Already on the focused song, or a straddling view that shows some of it.
        assertNull(Surface.follow(focused, 7, 8))
        assertNull(Surface.follow(two.copy(focusOther = true), 0, 8))
        // The Exquis shows five: open scene 2 goes to the second song's scene 2, and back.
        assertEquals(10, Surface.follow(focused, 2, ExquisSurface.scenesShown(xq)))
        assertEquals(1, Surface.follow(wide, 10, ExquisSurface.scenesShown(xq)))
        // With one song, or in song mode, nothing moves.
        assertNull(Surface.follow(focused.copy(other = null, crossfader = null), 0, 8))
        assertNull(Surface.follow(focused.copy(clipMode = false), 0, 8))
    }

    // --- The Exquis -----------------------------------------------------------------

    private val xq = XqState(page = XqPage.Session)

    @Test
    fun `the Exquis pages across the divider with knob 1`() {
        var s = xq
        repeat(20) { s = ExquisSurface.turn(two, s, 0, 1).first }
        // Ten columns, five across.
        assertEquals(5, s.sceneOffset)
        val leds = ExquisSurface.render(two, s)
        // The top row is the second song's scenes 1 to 5; scene 1 plays.
        assertEquals(Surface.pulse(blue, 0f), leds[padOf(10, 0)])
        assertEquals(Rgb.scale(blue, 0.3f), leds[padOf(10, 4)])
        assertEquals(listOf(LpAction.SelectTrack(0, true), LpAction.LaunchClip(0, 5, true)), ExquisSurface.pad(two, s, padOf(10, 4), true).second)
        assertEquals(listOf(LpAction.PlayScene(1, true)), ExquisSurface.pad(two, s, padOf(0, 0), true).second)
        // At the start, the divider is the fourth pad.
        assertEquals(Surface.DIVIDER, ExquisSurface.render(two, xq)[padOf(10, 3)])
    }

    @Test
    fun `clicking knob 3 on Session jumps to the other song and back`() {
        val push = ExquisSurface.ENCODER_PUSH_FIRST + ExquisSurface.JUMP_KNOB
        val (there, acts) = ExquisSurface.button(two, xq, push, true)
        assertEquals(4, there.sceneOffset)
        assertEquals(listOf(LpAction.FocusSong(true)), acts)
        assertEquals(Surface.OTHER_SCENE, ExquisSurface.render(two, xq)[ExquisSurface.ENCODER_FIRST + ExquisSurface.JUMP_KNOB])
        val (back, backActs) = ExquisSurface.button(two.copy(focusOther = true), there, push, true)
        assertEquals(0, back.sceneOffset)
        assertEquals(listOf(LpAction.FocusSong(false)), backActs)
        val one = two.copy(other = null, crossfader = null)
        assertEquals(xq to emptyList<LpAction>(), ExquisSurface.button(one, xq, push, true))
        assertEquals(Rgb.OFF, ExquisSurface.render(one, xq)[ExquisSurface.ENCODER_FIRST + ExquisSurface.JUMP_KNOB])
    }

    @Test
    fun `knob 4 on Session is the crossfader while two songs are loaded`() {
        val fader = ExquisSurface.CROSSFADER_KNOB
        // As the Exquis sends it: CC 110 + knob, 64 plus the clicks.
        val turned = ExquisSurface.turn(two, xq, ExquisSurface.ENCODER_FIRST + fader - ExquisSurface.ENCODER_FIRST, 69 - 64).second
        assertEquals(1, turned.size)
        assertEquals(0.6f, (turned[0] as LpAction.Crossfader).value, 1e-4f)
        assertEquals(listOf(LpAction.Crossfader(0f)), ExquisSurface.turn(two.copy(crossfader = 0.01f), xq, fader, -3).second)
        // A click centres it.
        assertEquals(listOf(LpAction.Crossfader(0.5f)), ExquisSurface.button(two, xq, ExquisSurface.ENCODER_PUSH_FIRST + fader, true).second)
        // Lit green towards the open song, violet towards the other.
        val atOpen = ExquisSurface.render(two.copy(crossfader = 0f), xq)[ExquisSurface.ENCODER_FIRST + fader]
        val atOther = ExquisSurface.render(two.copy(crossfader = 1f), xq)[ExquisSurface.ENCODER_FIRST + fader]
        assertEquals(Rgb.GREEN, atOpen)
        assertEquals(Surface.OTHER_SCENE, atOther)
        // With one song it's free as before, and other pages keep their knobs.
        val one = two.copy(other = null, crossfader = null)
        assertTrue(ExquisSurface.turn(one, xq, fader, 5).second.isEmpty())
        assertEquals(Rgb.OFF, ExquisSurface.render(one, xq)[ExquisSurface.ENCODER_FIRST + fader])
        val mixer = ExquisSurface.turn(two, XqState(page = XqPage.Mixer), fader, 5).second
        assertFalse(mixer.any { it is LpAction.Crossfader })
        assertNotEquals(listOf(LpAction.Crossfader(0.5f)), ExquisSurface.button(two, XqState(page = XqPage.Play), ExquisSurface.ENCODER_PUSH_FIRST + fader, true).second)
    }
}
