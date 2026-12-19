package com.rm.acidulous

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.model.DemoSong
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.util.System
import com.rm.acidulous.util.IO

/**
 * What [App] works on, held once for the whole process so a second window
 * (the bottom screen of a two-screen handheld) plays the same song through
 * the same editor. Snapshot state, so both compositions see each change.
 * Main thread only.
 *
 * [App] still decides when the song is loaded: a new activity restores the
 * session over whatever is here, as before.
 */
object AppState {
    // Referential, not structural: Song equality is by value (rev is left out
    // of equals on purpose), so a value-equal load or edit would otherwise be
    // silently dropped.
    val song: MutableState<Song> = mutableStateOf(DemoSong.build(), referentialEqualityPolicy())

    private var lastPushMs = 0L

    val editor = SongEditor(song.value) { edited, pushNow ->
        song.value = edited
        // Taps and gesture ends push at once. Mid-gesture updates throttle to ~15 Hz.
        val now = System.nanoTime() / 1_000_000L
        if (pushNow || now - lastPushMs >= 66) {
            EngineSync.sync(edited)
            lastPushMs = now
        }
    }

    /**
     * The song queued to play next, on the other deck. Its settings are kept
     * on it for the change, and the set's crossfader on the queue.
     */
    val queue = com.rm.acidulous.model.SongQueue(
        EngineDecks, com.rm.acidulous.model.SongStore::load, kotlinx.coroutines.Dispatchers.IO,
        main = editor, write = { com.rm.acidulous.model.SongStore.save(it) },
    ).also { q -> com.rm.acidulous.engine.NativeEngine.onSetStop = { q.stopped() } }

    /**
     * The track hardware notes, typed notes and the second screen play: the
     * one of the last opened clip, whether or not its editor is still open.
     */
    val midiTrack: MutableState<Int> = mutableStateOf(0)

    /** The song [midiTrack] is in: [com.rm.acidulous.model.SongDeck.OPEN] or a queued song's id. */
    val midiSong: MutableState<Long> = mutableStateOf(com.rm.acidulous.model.SongDeck.OPEN)

    /** The song played notes go to, from [midiSong]. */
    val playedDeck: com.rm.acidulous.model.SongDeck get() = queue.deckOf(midiSong.value)

    /** The app rack played notes go to: [midiTrack] of [playedDeck]. */
    fun playedRack(): Int = playedDeck.rack(midiTrack.value)

    /** The song and track app rack [rack] plays, or null if no song is there. */
    fun songTrackOf(rack: Int): Pair<com.rm.acidulous.model.SongDeck, Int>? {
        val deck = queue.deckOfRack(rack) ?: return null
        return deck to deck.trackOf(rack)
    }

    /** What the main screen shows. [App] saves and restores it; the second screen follows it. */
    internal val screen: MutableState<Screen> = mutableStateOf(Screen.Main)

    /**
     * What [App] owns that the second screen's panels need: meters, the click,
     * and the machine panel's patch and file actions. Set while [App] is
     * composed, null otherwise.
     */
    val hooks: MutableState<TopHooks?> = mutableStateOf(null)

    /**
     * A second screen the app can use is attached right now. Set by the
     * platform; the settings show the second-screen switch only then.
     */
    val secondScreenPresent: MutableState<Boolean> = mutableStateOf(false)

    /** The transport is running, for screens that show things only while it does. */
    val transportPlaying: MutableState<Boolean> = mutableStateOf(false)

    /** The companion is up and showing right now, so the main screen can hand things to it. */
    val secondScreenShown: MutableState<Boolean> = mutableStateOf(false)

    /** The place a song just left on the song screen (see MainScreen), -1 for none. */
    val vacantSlot: androidx.compose.runtime.MutableIntState = androidx.compose.runtime.mutableIntStateOf(-1)

    /** Set by the song screen while the second screen's deck B tab is up: place B's grid to draw there. */
    val deckB: MutableState<com.rm.acidulous.ui.DeckBHost?> = mutableStateOf(null)

    /** A panel action is running that the second screen asked for, so what it opens goes there. */
    var fromBottom: Boolean = false

    /** App rack (see SongDeck), pad and whether the sample editor is on the second screen. */
    val sampleEdit: MutableState<Triple<Int, Int, Boolean>?> = mutableStateOf(null)

    /** App rack, scene and whether the SoundFont's preset list is for the second screen. */
    val presetChoice: MutableState<PresetChoice?> = mutableStateOf(null)

    /** The app rack whose Nexus graph the second screen shows, with its scene. */
    val patchEdit: MutableState<Pair<Int, String>?> = mutableStateOf(null)

    /** The second screen's own file pickers, so a system picker opens on its display. Set while it is composed. */
    var bottomPickers: BottomPickers? = null

    /**
     * A file picker started from the second screen has not come back yet. The
     * result goes to the activity that started it, so that screen stays alive
     * until it does, even when it is being closed.
     */
    var bottomPickPending: Boolean = false

    /** What [App] does with a file chosen in either screen's picker. Set while [App] is composed. */
    var pickerResults: PickerResults? = null

    private val pads = HashMap<String, MutableState<Int>>()

    /** The pad a track's panel shows, shared by the editor and the second screen. */
    fun selectedPad(trackId: String): MutableState<Int> = pads.getOrPut(trackId) { mutableStateOf(0) }

    // What a track plays at, by track id, so the editor's keys and the second
    // screen's agree. Kept for the process, not saved with the song.
    private val octaves = HashMap<String, MutableState<Int>>()
    private val mods = HashMap<String, MutableState<Float>>()

    /** The keyboard's octave for a track: its first key is note 12 x (octave + 1). */
    fun octave(trackId: String): MutableState<Int> = octaves.getOrPut(trackId) { mutableStateOf(3) }

    /** Where a track's mod wheel was left, 0..1. */
    fun modWheel(trackId: String): MutableState<Float> = mods.getOrPut(trackId) { mutableStateOf(0f) }
}

/**
 * The queue's way to the engine. The queue speaks of engine decks; [EngineSync]
 * and the screens of the open song's deck (0) and the queued one's (1).
 */
object EngineDecks : com.rm.acidulous.model.DeckHost {
    private fun app(deck: Int) = if (deck == com.rm.acidulous.engine.NativeEngine.playingDeck) 0 else 1
    override fun sync(song: Song, deck: Int) { EngineSync.syncDeck(song, app(deck)) }
    override fun transpose(deck: Int, semitones: Int) = EngineSync.setDeckTranspose(app(deck), semitones)
    override fun loaded(song: Song, deck: Int) = EngineSync.pushUnnamedDefaults(song, app(deck))
    override fun clear(deck: Int) = EngineSync.clearDeck(app(deck))
    override fun queuing() = com.rm.acidulous.engine.NativeEngine.setLoopLast(false)
    override fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long, jumpScene: Int) =
        com.rm.acidulous.engine.NativeEngine.setFollow(deck, leader, offsetTicks, glideTicks, jumpScene)
    override fun followState(deck: Int): Int = com.rm.acidulous.engine.NativeEngine.followState(deck)
    override fun quiet(deck: Int): Boolean = com.rm.acidulous.engine.NativeEngine.deckQuiet(deck)
    override fun lead(deck: Int, glideTicks: Long) = com.rm.acidulous.engine.NativeEngine.setLeadDeck(deck, glideTicks)
    override fun swap(deck: Int) {
        EngineSync.swapDecks()
        com.rm.acidulous.engine.NativeEngine.playingDeck = deck
    }
    override fun open(deck: Int) = com.rm.acidulous.engine.NativeEngine.setOpenDeck(deck)
    override fun crossfader(x: Float) = com.rm.acidulous.engine.NativeEngine.setCrossfader(x)
    override fun songFader(deck: Int, volume: Float, mute: Boolean) = com.rm.acidulous.engine.NativeEngine.setSongFader(deck, volume, mute)
    override fun setPerform(deck: Int) = com.rm.acidulous.engine.NativeEngine.setSetPerformDeck(deck)
    override fun performTarget(deck: Int, target: Int) = EngineSync.setDeckPerformTarget(app(deck), target)
    override fun stopClips(deck: Int) {
        if (app(deck) == 0) com.rm.acidulous.engine.NativeEngine.stopAllClips()
        else com.rm.acidulous.engine.NativeEngine.deckStopAllClips(app(deck))
    }
    override fun stop(deck: Int) = com.rm.acidulous.engine.NativeEngine.deckStop(app(deck))
    override fun launchClip(deck: Int, track: Int, sceneId: Long) =
        com.rm.acidulous.engine.NativeEngine.launchClip(app(deck) * com.rm.acidulous.engine.NativeEngine.DECK_RACKS + track, sceneId)
    override fun launchScene(deck: Int, sceneId: Long) {
        if (app(deck) == 0) com.rm.acidulous.engine.NativeEngine.launchScene(sceneId)
        else com.rm.acidulous.engine.NativeEngine.deckLaunchScene(app(deck), sceneId)
    }
    override fun cancelLaunch(deck: Int, track: Int) =
        com.rm.acidulous.engine.NativeEngine.cancelLaunch(app(deck) * com.rm.acidulous.engine.NativeEngine.DECK_RACKS + track)
    override fun start(deck: Int) {
        val a = app(deck)
        if (a != 0 && !com.rm.acidulous.engine.NativeEngine.deckIsPlaying(a)) com.rm.acidulous.engine.NativeEngine.deckPlay(a)
    }
    override fun drop(deck: Int, at: com.rm.acidulous.model.DropAt) =
        com.rm.acidulous.engine.NativeEngine.dropClips(deck, at == com.rm.acidulous.model.DropAt.LoopEnd)
    override fun clipsSounding(deck: Int): Boolean = com.rm.acidulous.engine.NativeEngine.engineDeckClipsSounding(deck)
}

/** See [AppState.hooks]. The functions read [App]'s state when they run. */
class TopHooks(
    /** Read by the meters, not where the mixer is built. */
    val rackPeaks: () -> FloatArray,
    val masterPeak: () -> Float,
    val clickOn: () -> Boolean,
    val onClick: (Boolean) -> Unit,
    val panel: com.rm.acidulous.ui.PanelActions,
    /** What the perform pages hold, shared with the top screen's. */
    val perform: com.rm.acidulous.ui.PerformState,
    val playing: () -> Boolean,
    /** The scene playing. Read in a derivedStateOf, since the position changes every poll. */
    val scene: () -> Int,
    /** Clip mode: each track's launcher, the open song's and the second song's. Read in a derivedStateOf too. */
    val launchStates: () -> List<com.rm.acidulous.engine.LaunchState> = { emptyList() },
    val otherLaunches: () -> List<com.rm.acidulous.engine.LaunchState> = { emptyList() },
)

/** [rack] is the app rack (see SongDeck), so the choice goes to the song it was asked for. */
class PresetChoice(val rack: Int, val presets: List<String>, val bottom: Boolean)

class BottomPickers(
    val sample: (Array<String>) -> Unit,
    val kit: (Array<String>) -> Unit,
    val soundFont: (Array<String>) -> Unit,
    val zones: (Array<String>) -> Unit,
)

class PickerResults(
    val sample: (Doc?) -> Unit,
    val kit: (List<Doc>) -> Unit,
    val soundFont: (Doc?) -> Unit,
    val zones: (List<Doc>) -> Unit,
)
