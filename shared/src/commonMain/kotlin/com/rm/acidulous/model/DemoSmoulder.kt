package com.rm.acidulous.model

import com.rm.acidulous.model.DemoKit.BAR
import com.rm.acidulous.model.DemoKit.E
import com.rm.acidulous.model.DemoKit.Q
import com.rm.acidulous.model.DemoKit.S
import com.rm.acidulous.model.DemoKit.chord
import com.rm.acidulous.model.DemoKit.clip
import com.rm.acidulous.model.DemoKit.duckUnder
import com.rm.acidulous.model.DemoKit.fx
import com.rm.acidulous.model.DemoKit.machine
import com.rm.acidulous.model.DemoKit.ramp
import com.rm.acidulous.model.DemoKit.steps

/**
 * Smoulder, the second demo song: deep house at 122 bpm in D Dorian, made to
 * mix with Squelch in a live set. D Dorian has the same notes as Squelch's A
 * minor, so the two blend without a transpose, and the tempo glide from 126
 * is easy to hear.
 *
 * The intro is drums alone and the outro drums and bass, so either end
 * overlaps another song. In between: congas and bass, then Rhodes chords
 * with the filter opening, then an organ, strings and a sung hook, a break
 * with no kick, and the peak.
 *
 * The chords are Dm9 G9 Fmaj9 Em7, voiced without roots so the bass has
 * the bottom.
 */
object DemoSmoulder {

    const val NAME = "Smoulder"

    // Hexbeat: kick, rim, snare, clap, three toms, hats, crash, ride, cowbell, clave.
    private const val KICK = 36
    private const val RIM = 37
    private const val SNARE = 38
    private const val CLAP = 39
    private const val HAT = 43
    private const val OPEN_HAT = 44
    private const val CRASH = 45
    private const val RIDE = 46

    // Palm's Latin Kit: conga bass, open, slap and muted, the high conga, bongos.
    private const val C_BASS = 36
    private const val C_OPEN = 37
    private const val C_SLAP = 38
    private const val C_MUTED = 39
    private const val C_HIGH = 40
    private const val BONGO = 42

    /** Dm9, G9, Fmaj9, Em7, a bar each, rootless around middle C. */
    private val CHORDS = listOf(
        listOf(53, 57, 60, 64),
        listOf(53, 57, 59, 62),
        listOf(52, 55, 57, 60),
        listOf(52, 55, 59, 62),
    )

    /** The roots under them: D, G, F, E. */
    private val ROOTS = listOf(38, 43, 41, 40)

    // --- the drums -------------------------------------------------------------------

    /**
     * Four to the floor with the hats on the offbeats. Claps come in with
     * the groove, the ride with the peak, and the break drops the kick.
     */
    private fun drums(
        bars: Int,
        kick: Boolean = true,
        clap: Boolean = true,
        ride: Boolean = false,
        crash: Boolean = false,
    ): List<Note> {
        val out = ArrayList<Note>()
        for (b in 0 until bars) {
            val o = b * BAR
            for (beat in 0 until 4) {
                if (kick) out += Note(o + beat * Q, 60, KICK, 118)
                if (clap && beat % 2 == 1) out += Note(o + beat * Q, 60, CLAP, 96)
                out += Note(o + beat * Q + E, 40, if (beat == 3) OPEN_HAT else HAT, if (beat == 3) 72 else 88)
                out += Note(o + beat * Q + 3 * S, 20, HAT, 44, chance = 70)
                if (ride) out += Note(o + beat * Q, 60, RIDE, 60)
            }
            // A rim pushing into every second bar, and a snare pickup into every fourth.
            if (b % 2 == 1) out += Note(o + 3 * Q + 3 * S, 30, RIM, 66)
            if (b % 4 == 3 && kick) out += Note(o + 3 * Q + E, 30, SNARE, 70, chance = 60)
        }
        if (crash) out += Note(0, 2 * Q, CRASH, 90)
        return out
    }

    /** Sixteenth shakers, leaning on the offbeat, with a tambourine on two and four at the peak. */
    private fun shaker(bars: Int, tambourine: Boolean = false): List<Note> {
        val out = ArrayList<Note>()
        for (b in 0 until bars) {
            val o = b * BAR
            for (s in 0 until 16) out += Note(o + s * S, 30, OPEN_HAT, listOf(70, 50, 104, 58)[s % 4])
            if (tambourine) for (beat in listOf(1, 3)) out += Note(o + beat * Q, 40, SNARE, 70)
        }
        return out
    }

    /**
     * A conga part over two bars: muted heel and toe, a slap on two, open
     * tones on the offbeats and a bongo that only plays some of the time.
     */
    private fun congas(bars: Int): List<Note> {
        val out = ArrayList<Note>()
        for (b in 0 until bars) {
            val o = b * BAR
            out += Note(o, 40, C_MUTED, 60)
            out += Note(o + S, 40, C_MUTED, 44)
            out += Note(o + Q, 40, C_SLAP, 84)
            out += Note(o + Q + E, 40, C_MUTED, 50)
            out += Note(o + 2 * Q + E, 60, C_OPEN, 84)
            out += Note(o + 2 * Q + 3 * S, 60, C_OPEN, 76)
            out += Note(o + 3 * Q, 40, C_SLAP, 74)
            out += Note(o + 3 * Q + E, 60, if (b % 2 == 0) C_HIGH else C_OPEN, 88)
            out += Note(o + 3 * S, 40, BONGO, 64, chance = 50)
            if (b % 2 == 1) out += Note(o + 2 * Q, 80, C_BASS, 72)
        }
        return out
    }

    // --- the bass, the keys and the organ ---------------------------------------------

    /** Round sub notes off the kick: on the and of one and three, with a fifth before the next bar. */
    private fun bass(bars: Int): List<Note> = (0 until bars).flatMap { b ->
        val o = b * BAR
        val root = ROOTS[b % ROOTS.size]
        listOf(
            Note(o + E, 3 * S - 10, root, 112),
            Note(o + Q + E, S - 10, root, 84),
            Note(o + 2 * Q + E, 3 * S - 10, root, 108),
            Note(o + 3 * Q + S, S - 10, root + 7, 80),
            Note(o + 3 * Q + E, E - 10, root + 12, 90),
        )
    }

    /** Rhodes chords held most of the bar, with a soft push on the and of four. */
    private fun keys(bars: Int, velocity: Int = 96): List<Note> = (0 until bars).flatMap { b ->
        val c = CHORDS[b % CHORDS.size]
        chord(b * BAR, 3 * Q - 20, c, velocity) + chord(b * BAR + 3 * Q + E, S, c, velocity - 18)
    }

    /** Organ stabs between the kicks. */
    private fun organ(bars: Int): List<Note> = (0 until bars).flatMap { b ->
        val c = CHORDS[b % CHORDS.size].map { it + 12 }
        listOf(3 * S to 96, Q + E to 80, 2 * Q + 3 * S to 90, 3 * Q + E to 74).flatMap { (at, v) ->
            chord(b * BAR + at, S + 20, c, v)
        }
    }

    /** The chords held a bar each, for the strings. */
    private fun held(bars: Int, velocity: Int): List<Note> = (0 until bars).flatMap { b ->
        chord(b * BAR, BAR - 20, CHORDS[b % CHORDS.size].map { it - 12 } + CHORDS[b % CHORDS.size].last(), velocity)
    }

    // --- the hook --------------------------------------------------------------------

    /** Two bars, sung on the vowel: up to C and down through the chord to D. */
    private fun hook(bars: Int): List<Note> {
        val phrase = listOf(
            Note(E, 3 * S, 69, 96), Note(Q + E, 2 * S, 72, 104), Note(2 * Q, 2 * S, 69, 88), Note(2 * Q + E, 6 * S, 67, 96),
            Note(BAR + E, 2 * S, 65, 92), Note(BAR + Q, 2 * S, 64, 88), Note(BAR + Q + E, Q + E, 62, 100),
        )
        return (0 until bars step 2).flatMap { pair -> phrase.map { it.copy(tick = it.tick + pair * BAR) } }
            .filter { it.tick < bars * BAR }
    }

    // --- the song --------------------------------------------------------------------

    fun build(): Song {
        val intro = Scene(id = "s-intro", name = "Intro", repeat = 2)
        val groove = Scene(id = "s-groove", name = "Groove", repeat = 2)
        val keysIn = Scene(id = "s-keys", name = "Keys", repeat = 2)
        val hookIn = Scene(id = "s-hook", name = "Hook", repeat = 2)
        val breakdown = Scene(id = "s-break", name = "Break")
        val peak = Scene(id = "s-peak", name = "Peak", repeat = 2)
        val outro = Scene(id = "s-outro", name = "Outro", repeat = 2)

        // The Rhodes filter, normalised, opening over the keys scene.
        val keysOpen = mapOf(laneKey("machine", "f1_freq") to ramp(0 to 0.30f, 4 * BAR - 1 to 0.62f))
        // An echo throw on the last beat of the break, back at rest before the peak.
        val throwAtTheEnd = mapOf(
            laneKey("perform", "y") to steps(0 to 0f, 4 * BAR - Q to 0.7f, 4 * BAR - 10 to 0f),
        )

        return Song(
            name = NAME,
            tempo = 122f,
            swing = 58f,
            key = SongKey(root = 2, scale = 1), // D Dorian
            loopSong = true,
            tracks = listOf(
                Track(
                    id = "t-drums", name = "Drums",
                    machine = machine("Hexbeat", "Laidback"),
                    clips = mapOf(
                        intro.id to clip(4, drums(4, clap = false)),
                        groove.id to clip(4, drums(4)),
                        keysIn.id to clip(4, drums(4)),
                        hookIn.id to clip(4, drums(4)),
                        breakdown.id to clip(4, drums(4, kick = false, clap = false)) { copy(automation = throwAtTheEnd) },
                        peak.id to clip(4, drums(4, ride = true, crash = true)),
                        outro.id to clip(4, drums(4)),
                    ),
                    mixer = Mixer(volume = 0.84f, sendReverb = 0.05f),
                ),
                Track(
                    id = "t-shaker", name = "Shaker",
                    machine = machine("Hexbeat", "Shakers"),
                    clips = mapOf(
                        intro.id to clip(1, shaker(1)),
                        groove.id to clip(1, shaker(1)),
                        keysIn.id to clip(1, shaker(1)),
                        hookIn.id to clip(1, shaker(1)),
                        breakdown.id to clip(1, shaker(1)),
                        peak.id to clip(1, shaker(1, tambourine = true)),
                        outro.id to clip(1, shaker(1)),
                    ),
                    mixer = Mixer(volume = 0.95f, pan = 0.25f, sendReverb = 0.12f),
                ),
                Track(
                    id = "t-congas", name = "Congas",
                    machine = machine("Palm", "Latin Kit"),
                    clips = mapOf(
                        groove.id to clip(2, congas(2)),
                        keysIn.id to clip(2, congas(2)),
                        hookIn.id to clip(2, congas(2)),
                        breakdown.id to clip(2, congas(2)),
                        peak.id to clip(2, congas(2)),
                    ),
                    mixer = Mixer(volume = 0.50f, pan = -0.3f, sendReverb = 0.16f, sendDelay = 0.08f),
                ),
                Track(
                    id = "t-bass", name = "Bass",
                    machine = machine("Trinity", "Round Sub"),
                    effects = listOf(duckUnder(track = 1, depth = 0.6f)),
                    clips = mapOf(
                        groove.id to clip(4, bass(4)),
                        keysIn.id to clip(4, bass(4)),
                        hookIn.id to clip(4, bass(4)),
                        peak.id to clip(4, bass(4)),
                        outro.id to clip(4, bass(4)),
                    ),
                    mixer = Mixer(volume = 0.88f),
                ),
                Track(
                    id = "t-keys", name = "Keys",
                    machine = machine("Trinity", "Round EP"),
                    effects = listOf(fx("Chorus", "Keys Chorus")),
                    clips = mapOf(
                        keysIn.id to clip(4, keys(4)) { copy(automation = keysOpen) },
                        hookIn.id to clip(4, keys(4, 88)),
                        breakdown.id to clip(4, keys(4, 100)),
                        peak.id to clip(4, keys(4, 86)),
                    ),
                    mixer = Mixer(volume = 0.80f, pan = -0.15f, sendReverb = 0.22f, sendDelay = 0.14f),
                ),
                Track(
                    id = "t-organ", name = "Organ",
                    machine = machine("Manual", "Smoke"),
                    clips = mapOf(hookIn.id to clip(4, organ(4)), peak.id to clip(4, organ(4))),
                    mixer = Mixer(volume = 0.42f, pan = 0.2f, sendReverb = 0.18f, sendDelay = 0.22f),
                ),
                Track(
                    id = "t-strings", name = "Strings",
                    machine = machine("Divisi", "Silk"),
                    effects = listOf(duckUnder(track = 1)),
                    clips = mapOf(
                        hookIn.id to clip(4, held(4, 64)),
                        breakdown.id to clip(4, held(4, 78)),
                        peak.id to clip(4, held(4, 64)),
                    ),
                    mixer = Mixer(volume = 0.70f, pan = 0.1f, sendReverb = 0.30f),
                ),
                Track(
                    id = "t-vox", name = "Vox",
                    machine = machine("Diction", "Soul"),
                    effects = listOf(fx("Delay", "Dub")),
                    clips = mapOf(
                        hookIn.id to clip(2, hook(2)),
                        breakdown.id to clip(2, hook(2)),
                        peak.id to clip(2, hook(2)),
                    ),
                    mixer = Mixer(volume = 0.30f, sendReverb = 0.28f, sendDelay = 0.16f),
                ),
            ),
            scenes = listOf(intro, groove, keysIn, hookIn, breakdown, peak, outro),
            master = Master(
                volume = 0.64f,
                sends = listOf(fx("Reverb", "Warm Hall"), fx("Delay", "Dub")),
                inserts = listOf(fx("Eq", "Warmth"), fx("Compressor", "Mix Glue")),
            ),
        )
    }
}
