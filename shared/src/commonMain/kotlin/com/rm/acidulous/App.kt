package com.rm.acidulous

import com.rm.acidulous.io.*

import com.rm.acidulous.util.IO

import com.rm.acidulous.util.System

import com.rm.acidulous.util.Math

import com.rm.acidulous.util.format

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.engine.LaunchState
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.engine.Position
import com.rm.acidulous.engine.Recorder
import com.rm.acidulous.engine.uniqueIn
import com.rm.acidulous.model.withImpulseChanged
import com.rm.acidulous.model.samplesInUse
import com.rm.acidulous.model.FilesFolder
import com.rm.acidulous.model.DemoSmoulder
import com.rm.acidulous.model.DemoSong
import com.rm.acidulous.model.Patch
import com.rm.acidulous.model.PatchStore
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.SongStore
import com.rm.acidulous.model.cleared
import com.rm.acidulous.model.clipLengthTicks
import com.rm.acidulous.model.duplicateScene
import com.rm.acidulous.model.durationSeconds
import com.rm.acidulous.model.emptyClipFor
import com.rm.acidulous.model.marksFrom
import com.rm.acidulous.model.passSeconds
import com.rm.acidulous.model.splitTake
import com.rm.acidulous.model.recordedSteps
import com.rm.acidulous.model.updateClip
import com.rm.acidulous.model.withParam
import com.rm.acidulous.model.withSetting
import com.rm.acidulous.model.withTake
import com.rm.acidulous.model.withRecorded
import com.rm.acidulous.ui.shownSong
import com.rm.acidulous.model.stack
import com.rm.acidulous.model.writeTextSafely
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.BiasArm
import com.rm.acidulous.ui.EditScreen
import com.rm.acidulous.ui.MainScreen
import com.rm.acidulous.ui.PresetHost
import com.rm.acidulous.ui.TakePeaks
import com.rm.acidulous.ui.theme.AcidulousTheme
import com.rm.acidulous.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/**
 * Everything above [App]: the interface scale, the theme, the Scaffold and
 * the splash. This is all the platform draws. [onLightTheme] is told whether
 * the theme is light, for whatever the platform draws around the app (on
 * Android, the colour of the status and navigation bar icons).
 */
@Composable
fun AppRoot(onLightTheme: (Boolean) -> Unit = {}) {
    ScaledTheme {
        // For the platform's own bars.
        val light = !com.rm.acidulous.ui.theme.Acid.colors.dark
        androidx.compose.runtime.LaunchedEffect(light) { onLightTheme(light) }
        Scaffold(
            // Whether anything in the app has focus, so an arrow can find
            // somewhere to start from when nothing does (see KeyHub.preview).
            modifier = Modifier.fillMaxSize()
                .then(androidx.compose.ui.Modifier.onFocusChanged { com.rm.acidulous.ui.KeyHub.anyFocused = it.hasFocus }),
            containerColor = com.rm.acidulous.ui.theme.Acid.colors.bg,
            // The bars are hidden, so their insets are only space the app
            // gives up while they show. A camera cutout is, but only the
            // sides and bottom are taken here, because each screen's header
            // lays itself out around the hole in the top strip (see ui/Cutout.kt).
            contentWindowInsets = com.rm.acidulous.ui.AppContentInsets,
        ) { innerPadding ->
            App(Modifier.padding(innerPadding))
        }
        // Over the Scaffold, not inside it. The splash is a screen rather
        // than a window (see ui/SplashScreen.kt for why the system's own
        // shows nothing), and a Scaffold's content slot only draws one
        // child. In a Box of its own it's on top.
        //
        // The app is composed underneath the whole time, so the engine
        // starts during the splash rather than after it.
        //
        // It fades in from the system's flat ink, and out into the app.
        val splash = androidx.compose.runtime.remember {
            androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true }
        }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(com.rm.acidulous.ui.SplashMillis)
            splash.targetState = false
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = splash,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(com.rm.acidulous.ui.SplashFadeIn)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(com.rm.acidulous.ui.SplashFadeOut)),
        ) { com.rm.acidulous.ui.SplashScreen() }
    }
}

/**
 * The interface scale, the theme and the language, around [content]. Every
 * window the app opens on a screen of its own goes inside one of these.
 */
@Composable
fun ScaledTheme(
    chosenScale: Float = com.rm.acidulous.ui.UiPrefs.uiScale,
    /** The smallest long edge the content can be laid out in. */
    minLongEdgeDp: Float = com.rm.acidulous.ui.MinLongEdgeDp,
    content: @Composable () -> Unit,
) = com.rm.acidulous.ui.MeasuredWindow { ScaledThemeInside(chosenScale, minLongEdgeDp, content) }

@Composable
private fun ScaledThemeInside(chosenScale: Float, minLongEdgeDp: Float, content: @Composable () -> Unit) {
    // One density above everything.
    //
    // The interface scale multiplies the density rather than each size, so
    // every `dp` and `sp` in the tree goes through this one `Density` and the
    // whole app scales together. Composition locals reach into a `Dialog`'s
    // subcomposition too, so windows scale with it.
    //
    // Outside `AcidulousTheme` because the splash and the Scaffold's insets
    // are inside it and should scale too. Always computed from `base` rather
    // than from `LocalDensity`, or the multiplier would compound on every
    // recomposition.
    //
    // At a bigger scale the app just sees less screen (at 1.3 a Pixel 5
    // reports 302 x 655 dp instead of 393 x 851), which every screen already
    // handles. ui/UiScale.kt limits the scale to what the screen allows.
    val base = androidx.compose.ui.platform.LocalDensity.current
    // The window's size, whatever the platform calls its window.
    val windowPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val scale = com.rm.acidulous.ui.appliedScale(
        chosenScale,
        minOf(windowPx.width, windowPx.height) / base.density,
        maxOf(windowPx.width, windowPx.height) / base.density,
        minLongEdgeDp,
    )
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides
            androidx.compose.ui.unit.Density(base.density * scale, base.fontScale),
        com.rm.acidulous.ui.LocalUiScale provides scale,
        // The unscaled density goes along too, because Compose gives every
        // window drawn over this one a fresh density and it has to reapply
        // the scale itself. See ui/UiScale.kt.
        com.rm.acidulous.ui.LocalBaseDensity provides base,
    ) {
    AcidulousTheme(com.rm.acidulous.ui.UiPrefs.theme) {
    // Everything is built again in a new language: strings are read as screens are made.
    androidx.compose.runtime.key(com.rm.acidulous.ui.UiPrefs.language) {
        content()
    }
    }
    }
}

private const val TAG = "Acidulous.UI"

/** How long B is held on the song screen before the app asks whether to quit. */
private const val QUIT_HOLD_MS = 2000L

/** Remembers that the demo has been opened once: see the start of [App]. */
private const val FIRST_RUN = "first_run"
private const val DEMO_OPENED = "demo_opened"
/** Remembers that the second demo has been put with the songs once. */
private const val DEMO_SMOULDER_SAVED = "demo_smoulder_saved"

/**
 * What the file picker offers when asked for audio.
 *
 * Only the four formats the app can read, with no match-anything wildcard
 * (which made the picker show every file on the device). Each is named
 * specifically as well as by family, because providers disagree: `audio/wav`,
 * `audio/x-wav` and `audio/vnd.wave` are all the same file to different parts
 * of Android.
 *
 * It's a hint, not a check. A provider that reports nothing useful hides the
 * file, and one that reports the wrong type offers something we can't read.
 * The real check is the decoder, which looks at the bytes (see `sniff`).
 */
private val AUDIO_TYPES = arrayOf(
    "audio/*",
    "audio/wav", "audio/x-wav", "audio/vnd.wave", "audio/wave",
    "audio/aiff", "audio/x-aiff",
    "audio/flac", "audio/x-flac",
    "audio/mpeg", "audio/mp3", "audio/x-mp3", "audio/mpeg3",
)

/** A track of a song, kept while a picker is open. Its song is looked up again when the file comes back. */
private class TrackAt(val deck: com.rm.acidulous.model.SongDeck, val track: Int) {
    fun edit(f: (com.rm.acidulous.model.Track) -> com.rm.acidulous.model.Track) { deck.editor?.edit(track, f = f) }
    fun track(): com.rm.acidulous.model.Track? = deck.editor?.song?.tracks?.getOrNull(track)
}

/** What the main screen shows; see [AppState.screen]. */
internal sealed class Screen {
    object Main : Screen()
    /** [song] is the [com.rm.acidulous.model.SongDeck.song] the track is in: the open song, or the queued one. */
    data class Edit(val track: Int, val sceneId: String, val song: Long = com.rm.acidulous.model.SongDeck.OPEN) : Screen()
    // Nexus's graph needs a whole screen. A node canvas can't fit in the
    // strip under the piano roll.
    data class Patch(val track: Int, val sceneId: String, val song: Long = com.rm.acidulous.model.SongDeck.OPEN) : Screen()

    companion object {
        /**
         * The activity keeps itself across a rotation (see the manifest), so
         * this only runs if Android really recreated it (process death, or
         * "don't keep activities"). Either way the screen comes back.
         */
        val Saver: Saver<MutableState<Screen>, Any> = listSaver<MutableState<Screen>, Any>(
            save = { state ->
                when (val v = state.value) {
                    // A queued song isn't kept across a restart in this form, so only the open song's.
                    is Edit -> if (v.song == com.rm.acidulous.model.SongDeck.OPEN) listOf("edit", v.track, v.sceneId) else listOf("main")
                    is Patch -> if (v.song == com.rm.acidulous.model.SongDeck.OPEN) listOf("patch", v.track, v.sceneId) else listOf("main")
                    else -> listOf("main")
                }
            },
            // Into AppState's, so the second screen sees it.
            restore = { saved ->
                AppState.screen.apply {
                    value = when (saved.firstOrNull()) {
                        "edit" -> Edit(saved[1] as Int, saved[2] as String)
                        "patch" -> Patch(saved[1] as Int, saved[2] as String)
                        else -> Main
                    }
                }
            },
        )
    }
}

@Composable
fun App(modifier: Modifier = Modifier) {
    // Read through this rather than the context, so text follows a change of language.
    val resources = AppStrings

    // The song and its editor are the process's, so the second screen shares them.
    var song by AppState.song
    val editor = AppState.editor
    val recorder = remember { Recorder() }
    // Record quantise and replace, as set in Settings, record.
    androidx.compose.runtime.SideEffect {
        recorder.quantise = com.rm.acidulous.ui.UiPrefs.recordQuantise
        recorder.strength = com.rm.acidulous.ui.UiPrefs.recordStrength / 100f
        recorder.replace = com.rm.acidulous.ui.UiPrefs.recordReplace
    }
    // AppState's, so the second screen follows it. A new activity starts on
    // the song screen, as before.
    var screen by rememberSaveable(saver = Screen.Saver) { AppState.screen.apply { value = Screen.Main } }
    // Hardware notes go to the track of the last opened clip, which is the
    // one being worked on whether or not its editor is still open.
    // Saved here so it comes back after process death, like the screen.
    var midiTrack by rememberSaveable(
        saver = Saver<MutableState<Int>, Int>({ it.value }, { AppState.midiTrack.apply { value = it } }),
    ) { AppState.midiTrack }
    LaunchedEffect(screen) {
        (screen as? Screen.Edit)?.let { midiTrack = it.track; AppState.midiSong.value = it.song }
        // The app rack: the queued song's tracks are 16-31.
        com.rm.acidulous.midi.MidiHub.target = { AppState.playedRack() }
        com.rm.acidulous.midi.MidiHub.deckBase = { AppState.queue.focusedDeck.base.takeIf { it >= 0 } ?: 0 }
        com.rm.acidulous.ui.KeyHub.target = { AppState.playedRack() }
    }
    // Notes go back to the open song when the song they were played on is gone.
    val playedGone = AppState.playedDeck.gone
    LaunchedEffect(playedGone) {
        if (playedGone) AppState.midiSong.value = com.rm.acidulous.model.SongDeck.OPEN
    }
    // The song and track app rack [rack] plays: the open song's, or the queued one's for 16-31.
    fun songAndTrack(rack: Int): Pair<com.rm.acidulous.model.Song, com.rm.acidulous.model.Track>? {
        val (deck, track) = AppState.songTrackOf(rack) ?: return null
        val inSong = deck.shownSong() ?: return null
        return inSong.tracks.getOrNull(track)?.let { inSong to it }
    }
    // An Exquis shows the scale of the track it plays, the same one the roll
    // would show: its own Scale modifier, or else the song's key. The routing
    // decides which track, the same rule its notes follow.
    val exquisAt = songAndTrack(com.rm.acidulous.midi.MidiHub.trackForChannel(com.rm.acidulous.midi.MidiHub.exquisChannel))
    val exquisTrack = exquisAt?.second
    val exquisScale = exquisAt?.let { (inSong, t) ->
        com.rm.acidulous.model.Scales.rootFor(inSong, t) to com.rm.acidulous.model.Scales.activeFor(inSong, t)
    }
    LaunchedEffect(exquisScale) {
        com.rm.acidulous.midi.MidiHub.showScale(exquisScale?.first, exquisScale?.second)
    }
    // On a drum machine it shows the drums instead: the pads that play one.
    val exquisDrums = exquisTrack?.machine?.takeIf {
        com.rm.acidulous.model.MachineUi.kindOf(it) == com.rm.acidulous.model.MachineKind.Drums
    }?.let { m ->
        // In the order the app lays out its pads, kick first.
        com.rm.acidulous.model.MachineUi.padOrder(m.type, com.rm.acidulous.model.MachineUi.voicesOf(m)).map { it.note }
    }
    LaunchedEffect(exquisDrums) { com.rm.acidulous.midi.MidiHub.showDrums(exquisDrums) }
    // Typed notes go where hardware notes do. On a drum machine they're its
    // pads in order rather than a scale.
    androidx.compose.runtime.SideEffect {
        // A controller's notes follow the track's scale chip, or else the song's key.
        com.rm.acidulous.ui.KeyHub.scaleOf = { rack ->
            songAndTrack(rack)?.let { (inSong, t) ->
                com.rm.acidulous.model.Scales.activeFor(inSong, t)?.let { classes ->
                    (com.rm.acidulous.model.Scales.rootFor(inSong, t) ?: classes.minOrNull() ?: 0) to classes
                }
            }
        }
        com.rm.acidulous.ui.KeyHub.drumVoices = { rack ->
            songAndTrack(rack)?.second?.machine?.let { m ->
                if (com.rm.acidulous.model.MachineUi.kindOf(m) == com.rm.acidulous.model.MachineKind.Drums) {
                    com.rm.acidulous.model.MachineUi.voicesOf(m).map { it.note }
                } else null
            }
        }
    }
    // With nothing focused, an arrow focuses the screen's first control (see
    // KeyHub.fallback). Moving to the next with nothing focused does that.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    androidx.compose.runtime.SideEffect {
        // A touch puts Compose in touch mode, where focus moves but no ring
        // shows. On the desktop a key doesn't put it back, so a move does.
        fun keyboardMode() {
            if (inputMode.inputMode != androidx.compose.ui.input.InputMode.Keyboard) {
                inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
        }
        com.rm.acidulous.ui.KeyHub.focusFirst = {
            keyboardMode()
            focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)
        }
        com.rm.acidulous.ui.KeyHub.moveFocus = { arrow ->
            val d = androidx.compose.ui.focus.FocusDirection
            val (way, back) = when (arrow) {
                com.rm.acidulous.ui.KeyCodes.KEYCODE_DPAD_UP -> d.Up to d.Down
                com.rm.acidulous.ui.KeyCodes.KEYCODE_DPAD_DOWN -> d.Down to d.Up
                com.rm.acidulous.ui.KeyCodes.KEYCODE_DPAD_LEFT -> d.Left to d.Right
                else -> d.Right to d.Left
            }
            keyboardMode()
            // At the edge it wraps round: as far the other way as it goes,
            // so the far side of a row or column is one press away.
            focusManager.moveFocus(way) || run {
                var steps = 0
                while (steps < 64 && focusManager.moveFocus(back)) steps++
                steps > 0
            }
        }
    }
    // A controller's sticks, each frame while one is off centre (see Pad).
    androidx.compose.runtime.LaunchedEffect(com.rm.acidulous.ui.Pad.active) {
        if (!com.rm.acidulous.ui.Pad.active) {
            com.rm.acidulous.ui.Pad.tick(0f) // lets go of a turn
            return@LaunchedEffect
        }
        var last = 0L
        while (com.rm.acidulous.ui.Pad.active) {
            androidx.compose.runtime.withFrameNanos { t ->
                if (last != 0L) com.rm.acidulous.ui.Pad.tick(((t - last) / 1e9).toFloat().coerceAtMost(0.1f))
                last = t
            }
        }
        com.rm.acidulous.ui.Pad.tick(0f)
    }
    // The keys every screen handles the same way.
    com.rm.acidulous.ui.KeyScope(
        com.rm.acidulous.ui.KeyAction.PlayMode to { com.rm.acidulous.ui.KeyHub.togglePlayMode() },
        com.rm.acidulous.ui.KeyAction.Panic to { com.rm.acidulous.ui.panicEverything() },
        com.rm.acidulous.ui.KeyAction.KeysHelp to { com.rm.acidulous.ui.KeyHub.showingKeys = true },
        // No Back here: on the song screen back leaves the app, and Esc is
        // pressed too casually for that. The editor decides what back does.
    )
    com.rm.acidulous.ui.KeyHub.actionMenu?.let { actions ->
        com.rm.acidulous.ui.KeyActionMenu(actions, onDismiss = { com.rm.acidulous.ui.KeyHub.actionMenu = null })
    }
    if (com.rm.acidulous.ui.KeyHub.showingKeys) {
        com.rm.acidulous.ui.KeysOverlay(onDismiss = { com.rm.acidulous.ui.KeyHub.showingKeys = false })
    }

    // Importing a sample: the system picker, a copy into user/samples/, and
    // the pad's setting pointing at it. The engine loads it on the next sync.
    // (track, settings key): Forage keys a sample per pad, Pollen has one.
    val scope = rememberCoroutineScope()

    // Mosaic's instrument: a SoundFont preset, or WAVs turned into zones.
    var mapTarget by remember { mutableStateOf<TrackAt?>(null) }
    var presetChoice by AppState.presetChoice
    var mapBottom by remember { mutableStateOf(false) }
    var mapBusy by remember { mutableStateOf(false) }

    fun copyIn(uri: Doc, folder: String, fallback: String): com.rm.acidulous.io.File {
        val display = AppHost.current.docName(uri, fallback)
        val safe = display.replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifEmpty { fallback }
        return com.rm.acidulous.model.FilesFolder.writing {
            val dir = File(EngineAssets.userRoot(), folder).apply { mkdirs() }
            val dest = File(dir, safe)
            AppHost.current.copyFromDoc(uri, dest)
            dest
        }
    }

    // Something the user did that didn't work. The engine reports decode
    // failures from a worker, so this switches to the main thread before it
    // touches Compose state.
    var problem by remember { mutableStateOf<String?>(null) }
    /** The file the microphone is writing to while a Bias lane is armed. */
    var biasTakeFile by remember { mutableStateOf<com.rm.acidulous.io.File?>(null) }
    DisposableEffect(Unit) {
        EngineSync.onProblem = { message, args ->
            com.rm.acidulous.util.postToMain { problem = AppStrings.getString(message, *args) }
        }
        onDispose { EngineSync.onProblem = null }
    }
    // Holding B on the song screen for two seconds asks whether to quit, as
    // a controller has no other way out of the app. Not in a browser tab,
    // which the app can't close.
    var askQuit by remember { mutableStateOf(false) }
    LaunchedEffect(com.rm.acidulous.ui.Pad.backHeld) {
        if (!com.rm.acidulous.ui.Pad.backHeld || !AppHost.current.canQuit || screen !is Screen.Main) return@LaunchedEffect
        kotlinx.coroutines.delay(QUIT_HOLD_MS)
        if (screen is Screen.Main) askQuit = true
    }
    if (askQuit) {
        com.rm.acidulous.ui.PlainDialog(
            title = stringResource(Res.string.quit_ask),
            onDismiss = { askQuit = false },
            confirmLabel = stringResource(Res.string.quit),
            onConfirm = { askQuit = false; com.rm.acidulous.ui.SetRecorder.stop(); AppHost.current.quit() },
        ) {}
    }
    com.rm.acidulous.ui.SetRecordingNotice()
    problem?.let { message ->
        com.rm.acidulous.ui.PlainDialog(
            title = stringResource(Res.string.app_load_failed_title),
            onDismiss = { problem = null },
            dismissLabel = stringResource(Res.string.done),
        ) {
            Text(message, fontSize = 13.sp, color = com.rm.acidulous.ui.theme.Acid.colors.textHi)
            Text(
                stringResource(Res.string.app_load_formats),
                fontSize = 12.sp, color = com.rm.acidulous.ui.theme.Acid.colors.textDim,
            )
        }
    }


    /**
     * What an import is doing, while it does it.
     *
     * Decoding a long mp3 takes seconds off the main thread, so this shows
     * that something is happening. [done] and [total] are for a kit, which is
     * thirteen of these in a row.
     */
    var converting by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
    converting?.let { (what, done, total) ->
        com.rm.acidulous.ui.PlainDialog(
            title = if (total > 1) stringResource(Res.string.app_converting_of, done, total) else stringResource(Res.string.app_converting),
            onDismiss = {},           // it finishes or fails; there is nothing to cancel
            dismissLabel = "",
            spacing = 10.dp,
        ) {
            Text(what, fontSize = 13.sp, color = com.rm.acidulous.ui.theme.Acid.colors.textHi)
            // A real progress bar for a kit, since files done out of files
            // asked for is real progress. Indeterminate for one file, since
            // it's one blocking decode with no position to show.
            if (total > 1) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { done.toFloat() / total.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }

    /**
     * One pad's sample, open over whatever is underneath.
     *
     * A window rather than a screen so trimming a sound doesn't take the
     * editor away (see SampleDialog). Holds the track as well as the pad,
     * because it belongs to the track it was opened from even if the
     * selection moves.
     */
    // A queued song: its change is armed, the decks swap as it starts, and
    // the old song unloads once it has played out. Wherever the screen is.
    val queueActive = AppState.queue.active
    LaunchedEffect(queueActive) {
        if (!queueActive) return@LaunchedEffect
        while (isActive) {
            val scene = Position.unpack(NativeEngine.positionPacked).scene
            AppState.queue.poll(AppState.editor.song, com.rm.acidulous.ui.UiPrefs.clipMode, scene, NativeEngine.isPlaying)
            delay(100)
        }
    }
    // Settings > two songs, on the queue.
    val keepOld = com.rm.acidulous.ui.UiPrefs.keepOldBars
    val openOnTop = com.rm.acidulous.ui.UiPrefs.openOnTop
    val focusAfter = com.rm.acidulous.ui.UiPrefs.focusAfterChange
    LaunchedEffect(keepOld, openOnTop, focusAfter) {
        AppState.queue.keepOldBars = keepOld
        AppState.queue.openOnTop = openOnTop
        AppState.queue.focusAfterChange = focusAfter
    }
    // After a swap the open song is another one, so an editor on the old one
    // closes. One on the song that became the open one stays (SongDeck follows it).
    val playingDeck = AppState.queue.playingDeck
    var shownDeck by remember { mutableStateOf(playingDeck) }
    LaunchedEffect(playingDeck) {
        if (shownDeck == playingDeck) return@LaunchedEffect
        shownDeck = playingDeck
        val s = screen
        if (s is Screen.Edit && s.song == com.rm.acidulous.model.SongDeck.OPEN) screen = Screen.Main
        if (s is Screen.Patch && s.song == com.rm.acidulous.model.SongDeck.OPEN) screen = Screen.Main
        if (AppState.midiSong.value == AppState.queue.openedId) AppState.midiSong.value = com.rm.acidulous.model.SongDeck.OPEN
    }
    // A screen on a song that's been unloaded goes back to the grid.
    val screenGone = when (val s = screen) {
        is Screen.Edit -> AppState.queue.deckOf(s.song).gone
        is Screen.Patch -> AppState.queue.deckOf(s.song).gone
        else -> false
    }
    LaunchedEffect(screenGone) { if (screenGone) screen = Screen.Main }
    var sampleEditAt by AppState.sampleEdit
    // A track deleted under an open window would leave it pointing at nothing,
    // and the keys would play a track that isn't there any more.
    LaunchedEffect(song.tracks.size) {
        if (sampleEditAt?.first?.let { songAndTrack(it) == null } == true) sampleEditAt = null
        if (AppState.midiSong.value == com.rm.acidulous.model.SongDeck.OPEN && song.tracks.isNotEmpty() && midiTrack !in song.tracks.indices) midiTrack = song.tracks.size - 1
    }
    // The editor draws nothing for a track or scene that's gone, and its back
    // button goes with it, so leave it for the grid instead.
    val screenSong = (screen as? Screen.Edit)?.let { s -> AppState.queue.deckOf(s.song).shownSong() } ?: song
    LaunchedEffect(screenSong.tracks.size, screenSong.scenes) {
        val s = screen as? Screen.Edit ?: return@LaunchedEffect
        if (s.track !in screenSong.tracks.indices || screenSong.scenes.none { it.id == s.sceneId }) screen = Screen.Main
    }
    // A window the second screen asked for is drawn there, unless it has gone.
    val bottomUp = AppState.secondScreenShown.value
    sampleEditAt?.takeIf { !it.third || !bottomUp }?.let { (rack, pad) ->
        com.rm.acidulous.ui.ForRack(rack) { inSong, track, trackEditor ->
            com.rm.acidulous.ui.SampleDialog(
                track = inSong.tracks[track],
                trackIndex = track,
                pad = pad,
                editor = trackEditor,
                onBack = { sampleEditAt = null },
            )
        }
    }

    /** Tell the user when only the start of a long file was imported. */
    fun noteTruncated(names: List<String>, seconds: Int = NativeEngine.PAD_SECONDS) {
        if (names.isEmpty()) return
        val long = if (seconds >= 120) AppStrings.getQuantityString(Res.plurals.app_minutes, seconds / 60, seconds / 60)
            else AppStrings.getQuantityString(Res.plurals.app_seconds, seconds, seconds)
        problem = AppStrings.getString(Res.string.app_truncated, long, names.joinToString(AppStrings.getString(Res.string.list_separator)))
    }

    /**
     * A file the user chose, copied in and made readable.
     *
     * Everything imported lands in `samples/` as a WAV whatever it was, so
     * nothing after this needs to know about the other formats. Decoding
     * takes a while, so it happens off the main thread and [then] is called
     * back on it with the path to store, or not at all after saying why.
     */
    /** Runs an import; [Incoming.running] counts it until it ends, however it ends. */
    fun launchImport(block: suspend () -> Unit) {
        Incoming.running++
        scope.launch {
            try { block() } finally { Incoming.running-- }
        }
    }

    fun bringIn(uri: Doc, fallback: String, maxSeconds: Int = NativeEngine.PAD_SECONDS,
                then: (String) -> Unit) {
        launchImport {
            converting = Triple(AppHost.current.docName(uri, fallback), 1, 1)
            val result = try {
                withContext(Dispatchers.IO) {
                    com.rm.acidulous.model.FilesFolder.holding {
                        runCatching { copyIn(uri, "samples", fallback) }.mapCatching { dest ->
                            val converted = NativeEngine.importAudio(dest.absolutePath, maxSeconds)
                            if (converted.isFailure) { dest.delete(); throw converted.exceptionOrNull()!! }
                            converted.getOrThrow()
                        }
                    }
                }
            } finally {
                // Whatever happened, close the window. A modal that outlives
                // its work is worse than none.
                converting = null
            }
            result
                .onSuccess { imported ->
                    then("samples/" + File(imported.path).name)
                    if (imported.truncated) noteTruncated(listOf(File(imported.path).name), maxSeconds)
                }
                .onFailure { problem = AppStrings.getString(Res.string.app_file_failed, it.message) }
        }
    }

    var importTarget by remember { mutableStateOf<Pair<TrackAt, String>?>(null) }
    val onSampleDoc: (Doc?) -> Unit = onSampleDoc@{ uri ->
        val (at, key) = importTarget ?: return@onSampleDoc
        importTarget = null
        if (uri == null) return@onSampleDoc
        // A slice source is one file for the whole machine, so it may be a
        // whole track. See SLICE_SECONDS.
        val seconds = if (key == "slice_sample") NativeEngine.SLICE_SECONDS else NativeEngine.PAD_SECONDS
        bringIn(uri, "sample.wav", seconds) { rel -> at.edit { t -> t.withSetting(key, rel) } }
    }
    val samplePicker = rememberOpenDocument(onSampleDoc)

    // A whole kit in one go: fills pads from the selected one onwards, in the
    // order the file names sort, which is how kit folders are usually
    // numbered. Works like Mosaic's multi-select zones.
    var kitTarget by remember { mutableStateOf<Pair<TrackAt, Int>?>(null) }
    val onKitDocs: (List<Doc>) -> Unit = onKitDocs@{ uris ->
        val (at, firstPad) = kitTarget ?: return@onKitDocs
        kitTarget = null
        if (uris.isEmpty()) return@onKitDocs
        scope.launch {
            val named = uris.map { uri ->
                AppHost.current.docName(uri, "sample.wav") to uri
            }.sortedBy { it.first.lowercase() }
            val assigned = mutableListOf<Pair<String, String>>()
            val refused = mutableListOf<String>()
            val shortened = mutableListOf<String>()
            val wanted = named.size.coerceAtMost(13 - firstPad)
            try {
                named.forEachIndexed { i, (display, uri) ->
                    val pad = firstPad + i
                    if (pad > 12) return@forEachIndexed
                    // Set before each file, so a kit counts up instead of
                    // sitting on "1 of 13".
                    converting = Triple(display, i + 1, wanted)
                    withContext(Dispatchers.IO) {
                        com.rm.acidulous.model.FilesFolder.holding { runCatching {
                            val dest = copyIn(uri, "samples", display)
                            val converted = NativeEngine.importAudio(dest.absolutePath)
                            if (converted.isFailure) { dest.delete(); throw converted.exceptionOrNull()!! }
                            val imported = converted.getOrThrow()
                            if (imported.truncated) shortened += display
                            assigned += "p%02d_sample".format(pad) to "samples/" + File(imported.path).name
                        }.onFailure { refused += display } }
                    }
                }
            } finally {
                converting = null
            }
            // One edit for the whole kit, so thirteen samples are one undo
            // and one autosave.
            if (assigned.isNotEmpty()) {
                at.edit { t ->
                    var next = t
                    for ((key, rel) in assigned) next = next.withSetting(key, rel)
                    next
                }
            }
            // Loading a kit shouldn't lose twelve files because one can't be
            // read. The rest load and this says which one didn't.
            if (refused.isNotEmpty()) {
                problem = AppStrings.getString(Res.string.app_files_refused, refused.joinToString(AppStrings.getString(Res.string.list_separator)))
            } else {
                noteTruncated(shortened)
            }
        }
    }
    val kitPicker = rememberOpenDocuments(onKitDocs)


    var status by remember { mutableStateOf("starting…") }

    val onSoundFontDoc: (Doc?) -> Unit = onSoundFontDoc@{ uri ->
        val at = mapTarget ?: return@onSoundFontDoc
        mapTarget = null
        if (uri == null) return@onSoundFontDoc
        runCatching {
            val dest = copyIn(uri, "soundfonts", "instrument.sf2")
            val rel = "soundfonts/${dest.name}"
            at.edit { t -> t.withSetting("zones", null).withSetting("sf2", rel).withSetting("sf2preset", "0") }
            // Listing presets reads the file, so it waits for a worker.
            mapBusy = true
            scope.launch {
                val presets = withContext(Dispatchers.IO) { NativeEngine.soundFontPresets(dest.absolutePath) }
                mapBusy = false
                if (presets.isEmpty()) {
                    val why = withContext(Dispatchers.IO) { NativeEngine.soundFontError(dest.absolutePath) }
                    Log.w(TAG, "soundfont ${dest.name}: ${why.ifEmpty { "no presets" }}")
                } else if (presets.size > 1) {
                    presetChoice = PresetChoice(at.deck.rack(at.track), presets, mapBottom)
                }
            }
        }.onFailure { Log.w(TAG, "soundfont import failed", it) }
    }
    val soundFontPicker = rememberOpenDocument(onSoundFontDoc)

    val onZoneDocs: (List<Doc>) -> Unit = onZoneDocs@{ uris ->
        val at = mapTarget ?: return@onZoneDocs
        mapTarget = null
        if (uris.isEmpty()) return@onZoneDocs
        // Undispatched: on Android this runs straight through right here. In
        // a browser it waits on the imports.
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { runCatching {
            val existing = com.rm.acidulous.model.Zones.decode(at.track()?.machine?.settings?.get("zones"))
            val added = com.rm.acidulous.model.FilesFolder.holding { uris.mapNotNull { uri ->
                val dest = copyIn(uri, "samples", "sample.wav")
                val converted = NativeEngine.importAudio(dest.absolutePath)
                if (converted.isFailure) { dest.delete(); null }
                else com.rm.acidulous.model.Zone(path = "samples/" + File(converted.getOrThrow().path).name)
            } }
            at.edit { t ->
                t.withSetting("sf2", null).withSetting("sf2preset", null)
                    .withSetting("zones", com.rm.acidulous.model.Zones.encode(existing + added))
            }
        }.onFailure { Log.w(TAG, "zone import failed", it) } }
    }
    val zoneSamplePicker = rememberOpenDocuments(onZoneDocs)

    // Where the playhead is, which is also what "this scene" means.
    var position by remember { mutableStateOf(Position(0, 0, 0)) }
    // Beats left of a count-in, or 0 when not counting in.
    var countInBeats by remember { mutableStateOf(0) }
    // Whole seconds since play, from the engine's count of what it played.
    var elapsedSeconds by remember { mutableStateOf(0) }

    // Exporting: the dialog chooses what and in which format, the system
    // picker gives somewhere to put it, and the engine renders into the cache
    // first. The engine renders to a path and SAF only gives a stream, so
    // the copy at the end is the only way across.
    var exportState by remember { mutableStateOf<com.rm.acidulous.ui.ExportState?>(null) }
    var exportAsk by remember { mutableStateOf(false) }
    var exportWanted by remember { mutableStateOf(com.rm.acidulous.ui.ExportOptions()) }
    // The song an export writes: the focused one, taken when the export is asked for.
    var exportFrom by remember { mutableStateOf<com.rm.acidulous.model.SongDeck?>(null) }

    fun safeName(text: String): String =
        text.replace(Regex("[^A-Za-z0-9 _-]"), "_").trim().ifEmpty { "export" }

    /**
     * A song zip's engine.txt, or null where engine lines can't be recorded
     * (the browser) or the recording failed. Recorded dry on the main thread,
     * where EngineSync's memory is used; nothing reaches the engine.
     */
    suspend fun songEngineLines(of: com.rm.acidulous.model.Song, frozenAudio: Boolean = false): String? =
        if (!com.rm.acidulous.util.canRecordEngineLines) null
        else runCatching { withContext(Dispatchers.Main) { com.rm.acidulous.model.SongEngine.record(of, EngineAssets.userRoot(), frozenAudio).text } }
            .onFailure { Log.w(TAG, "engine lines for ${of.name}: ${it.message}") }.getOrNull()

    /**
     * One pass of a scene, in seconds, ignoring repeats. A scene export is
     * its first pass, which is also its last only if it plays once, and only
     * the last pass has the tempo ramp.
     */
    fun sceneSeconds(scene: com.rm.acidulous.model.Scene): Float = song.passSeconds(scene, last = scene.repeat <= 1)

    /** How long the export will be, for the progress bar. */
    fun expectedSeconds(options: com.rm.acidulous.ui.ExportOptions): Float {
        if (!options.format.audio) return 0.1f
        val body = if (options.what == com.rm.acidulous.ui.ExportWhat.Scene) {
            song.scenes.getOrNull(position.scene)?.let { sceneSeconds(it) } ?: song.durationSeconds()
        } else {
            song.durationSeconds()
        }
        return body + options.tailSeconds
    }

    // Renders or writes into the cache. Returns the files in the order they
    // should be delivered, and an error if it didn't get that far.
    suspend fun produceExport(options: com.rm.acidulous.ui.ExportOptions): Pair<List<File>, String> =
        withContext(Dispatchers.IO) {
            // Either song: a render plays its own deck, its master the mix and its racks the stems.
            val deck = exportFrom?.takeIf { !it.gone } ?: AppState.queue.openDeck
            val song = deck.editor?.song ?: song
            // The render takes the engine off the device, which would cut the other song off.
            if (options.format.audio && NativeEngine.deckIsPlaying(1 - deck.deck)) {
                return@withContext emptyList<File>() to AppStrings.getString(Res.string.app_export_other_playing)
            }
            NativeEngine.setRenderDeck(deck.deck)
            val base = safeName(song.name)
            val cache = EngineAssets.cacheRoot()
            val scene = if (options.what == com.rm.acidulous.ui.ExportWhat.Scene) position.scene else 0
            val limit = if (options.what == com.rm.acidulous.ui.ExportWhat.Scene) {
                song.scenes.getOrNull(position.scene)?.let { sceneSeconds(it) } ?: 0f
            } else {
                0f
            }
            // A normalised export measures first: the same render into no
            // file, then a gain to reach the target, but never past a true
            // peak of -1 dBTP, which lossy encoders need as headroom.
            // Listening through a phrase would be all the render heard. The
            // engine drops it too, this keeps the editor in step.
            withContext(Dispatchers.Main) { com.rm.acidulous.ui.Listening.stop() }
            var gainDb = 0f
            if (options.normalise && options.format.audio) {
                // A render starts from the song (see pushForRender). Runs on
                // the main thread, the only one that may send parameters.
                withContext(Dispatchers.Main) { EngineSync.pushForRender(song, deck.base) }
                val m = NativeEngine.measureLoudness(options.tailSeconds, scene, limit)
                    ?: return@withContext emptyList<File>() to AppStrings.getString(Res.string.app_export_unmeasured)
                if (m[0] > -70f) gainDb = minOf(com.rm.acidulous.ui.NORMALISE_LUFS - m[0], -1f - m[1])
                Log.i(TAG, "normalise: measured %.1f LUFS, %.1f dBTP; gain %.1f dB".format(m[0], m[1], gainDb))
            }
            NativeEngine.setRenderGain(gainDb)
            // Again after the measuring pass, whose lanes moved things.
            if (options.format.audio) withContext(Dispatchers.Main) { EngineSync.pushForRender(song, deck.base) }
            try { when (options.format) {
                com.rm.acidulous.ui.ExportFormat.Midi -> {
                    val file = File(cache, "$base.mid")
                    runCatching { com.rm.acidulous.model.MidiFile.write(song, file); listOf(file) to "" }
                        .getOrElse { emptyList<File>() to (it.message ?: AppStrings.getString(Res.string.app_export_midi_failed)) }
                }
                com.rm.acidulous.ui.ExportFormat.Bundle -> {
                    val file = File(cache, "$base.zip")
                    runCatching {
                        // The WAVs are only any use with engine lines to mount them.
                        val lines = songEngineLines(song, options.frozenAudio)
                        com.rm.acidulous.model.SongBundle.write(
                            song, EngineAssets.userRoot(), file, lines,
                            freezeRoot = if (options.frozenAudio && lines != null) EngineAssets.freezeRoot() else null,
                        )
                        listOf(file) to ""
                    }.getOrElse { emptyList<File>() to (it.message ?: AppStrings.getString(Res.string.app_export_bundle_failed)) }
                }
                com.rm.acidulous.ui.ExportFormat.Aac -> {
                    // The platform encoder reads a file, so render to a
                    // 16-bit WAV first and transcode that.
                    val pcm = File(cache, "export-pcm.wav")
                    val out = File(cache, "$base.m4a")
                    val rendered = NativeEngine.renderSong(
                        pcm.absolutePath, options.tailSeconds, format = 0, bits = 16,
                        startScene = scene, maxSeconds = limit,
                    )
                    if (rendered.isNotEmpty()) {
                        pcm.delete()
                        emptyList<File>() to rendered
                    } else {
                        val error = AppHost.current.encodeAac(pcm, out, options.rate * 1000)
                        pcm.delete()
                        if (error.isEmpty()) listOf(out) to "" else emptyList<File>() to error
                    }
                }
                else -> {
                    val engineFormat = options.format.engineFormat
                    // MP3 has no bit depth, so `bits` carries its bitrate
                    // instead. See Mp3Writer.
                    val depth = if (options.format.lossy) options.rate else options.bits
                    if (options.what == com.rm.acidulous.ui.ExportWhat.Stems) {
                        // A stem is what reaches the master, so a track routed
                        // into a group is in the group's stem and not its own,
                        // or the stems would add up to more than the mix.
                        val groups = song.master.groups
                        val racks = song.tracks.indices.filter {
                            val t = song.tracks[it]
                            t.machine.type.isNotEmpty() && t.mixer.output !in 1..groups.size
                        }
                        if (racks.isEmpty()) {
                            emptyList<File>() to AppStrings.getString(Res.string.app_export_no_tracks)
                        } else {
                            // The mix comes too, as file 00. It costs one more
                            // sink in a pass that's happening anyway, and stems
                            // without their mix are hard to check. Each group
                            // is also its own stem, with its tracks in it. -2
                            // is the first group to the engine.
                            val files = listOf(File(cache, "00 Mix${options.format.extension}")) +
                                racks.map {
                                    File(cache, "%02d %s%s".format(it + 1, safeName(song.tracks[it].name), options.format.extension))
                                } +
                                groups.indices.map {
                                    File(cache, "G%d %s%s".format(it + 1, safeName(groups[it].name), options.format.extension))
                                }
                            val ids = intArrayOf(-1) + racks.map { deck.base + it }.toIntArray() + IntArray(groups.size) { -2 - it }
                            val error = NativeEngine.renderStems(
                                files.map { it.absolutePath }.toTypedArray(), ids,
                                options.tailSeconds, engineFormat, depth, scene, limit,
                            )
                            if (error.isEmpty()) files to "" else emptyList<File>() to error
                        }
                    } else {
                        val file = File(cache, "$base${options.format.extension}")
                        val error = NativeEngine.renderSong(
                            file.absolutePath, options.tailSeconds, engineFormat, depth, scene, limit,
                        )
                        if (error.isEmpty()) listOf(file) to "" else emptyList<File>() to error
                    }
                }
            } } finally {
                NativeEngine.setRenderGain(0f)
                NativeEngine.setRenderDeck(0)
            }
        }

    fun finish(
        options: com.rm.acidulous.ui.ExportOptions, files: List<File>, error: String, where: String,
        /** Where the files went, for the share button. */
        written: List<Doc> = emptyList(),
    ) {
        exportState = if (error.isEmpty()) {
            com.rm.acidulous.ui.ExportState.Done(
                NativeEngine.renderedSeconds, NativeEngine.renderedPeak, where, files.size,
                options.format.label,
                if (options.format.audio && !options.format.lossy) options.bits else 0,
                if (options.format.lossy) options.rate else 0,
                uris = written,
                mime = options.format.mime,
            )
        } else {
            com.rm.acidulous.ui.ExportState.Failed(error)
        }
        Log.i(TAG, "export ${if (error.isEmpty()) "ok" else "failed: $error"}: ${files.size} file(s), " +
            "%.2f s, peak %.3f".format(NativeEngine.renderedSeconds, NativeEngine.renderedPeak))
        for (f in files) f.delete()
    }

    /** One file: the picker already made the document, so just fill it. */
    val filePicker = rememberCreateDocument { uri ->
        if (uri == null) return@rememberCreateDocument
        val options = exportWanted
        val expected = expectedSeconds(options)
        exportState = com.rm.acidulous.ui.ExportState.Running(0f, expected)
        scope.launch {
            val ticker = launch {
                while (true) {
                    delay(100)
                    exportState = com.rm.acidulous.ui.ExportState.Running(NativeEngine.renderedSeconds, expected)
                }
            }
            val (files, error) = produceExport(options)
            val copyError = if (error.isNotEmpty()) error else withContext(Dispatchers.IO) {
                runCatching {
                    AppHost.current.copyToDoc(files.first(), uri)
                    ""
                }.getOrElse { it.message ?: AppStrings.getString(Res.string.app_export_copy_failed) }
            }
            ticker.cancel()
            finish(options, files, copyError, AppHost.current.placeName(uri), listOf(uri))
        }
    }

    /** Stems: several files, so the picker gives a folder instead. */
    val folderPicker = rememberOpenFolder { tree ->
        if (tree == null) return@rememberOpenFolder
        val options = exportWanted
        val expected = expectedSeconds(options)
        exportState = com.rm.acidulous.ui.ExportState.Running(0f, expected)
        scope.launch {
            val ticker = launch {
                while (true) {
                    delay(100)
                    exportState = com.rm.acidulous.ui.ExportState.Running(NativeEngine.renderedSeconds, expected)
                }
            }
            val (files, error) = produceExport(options)
            val created = mutableListOf<Doc>()
            val copyError = if (error.isNotEmpty()) error else withContext(Dispatchers.IO) {
                runCatching {
                    for (file in files) {
                        val target = AppHost.current.createIn(tree, options.format.mime, file.name)
                            ?: error(AppStrings.getString(Res.string.app_export_create_failed, file.name))
                        created += target
                        AppHost.current.copyToDoc(file, target)
                    }
                    ""
                }.getOrElse { it.message ?: AppStrings.getString(Res.string.app_export_copy_failed) }
            }
            ticker.cancel()
            finish(options, files, copyError, AppHost.current.placeName(tree), created)
        }
    }

    DisposableEffect(Unit) {
        EngineSync.sampleRoot = EngineAssets.userRoot()
        EngineSync.freezeRoot = EngineAssets.freezeRoot()
        NativeEngine.setCacheRoot(EngineAssets.reelCache().absolutePath)
        // Trinity's wavetables take a moment to build, so do it off the main
        // thread now rather than stalling the first mount.
        com.rm.acidulous.util.runInBackground("Acidulous.Prewarm") { NativeEngine.prewarm() }
        EngineSync.forgetEngine()
        if (NativeEngine.start()) {
            // The engine keeps no preferences, so buffer size, voice limit,
            // quality and record format are pushed once the stream is up and
            // again whenever one changes.
            com.rm.acidulous.ui.UiPrefs.applyToEngine()
            // Link is turned on here, separately from applyToEngine, because
            // it takes the multicast lock. On if it was on when the app last
            // closed.
            if (com.rm.acidulous.ui.UiPrefs.linkWanted) {
                com.rm.acidulous.engine.LinkHub.chooseEnabled(true)
            }
            // Restore whatever was open. The demo opens once, on the first
            // run after installing, and is saved with the songs so it can be
            // opened again. After that, a session that won't load becomes a
            // new song rather than the demo.
            val restored = runCatching { SongStore.loadSession() }.getOrNull()
            val firstRun = AppHost.current.prefs(FIRST_RUN)
            val loaded = when {
                restored != null -> restored
                !firstRun.getBoolean(DEMO_OPENED, false) -> DemoSong.build().also {
                    if (!SongStore.exists(it.name)) SongStore.save(it)
                }
                else -> com.rm.acidulous.ui.UiPrefs.newSong(AppStrings.getString(Res.string.main_untitled))
            }
            firstRun.edit().putBoolean(DEMO_OPENED, true).apply()
            // The second demo goes in with the songs once, on a new install or
            // an update, so it can be opened or queued from the song list. One
            // that's been deleted stays deleted.
            if (!firstRun.getBoolean(DEMO_SMOULDER_SAVED, false)) {
                runCatching { if (!SongStore.exists(DemoSmoulder.NAME)) SongStore.save(DemoSmoulder.build()) }
                firstRun.edit().putBoolean(DEMO_SMOULDER_SAVED, true).apply()
            }
            editor.replace(loaded)
            // What's on file under this name is what the open song is compared to; a song never saved has nothing to lose yet.
            SongStore.baseline(loaded)?.let { editor.markSaved(it) } ?: editor.markUnsaved()
            // A queued song outlives the activity, and the new engine has nothing on its deck.
            AppState.queue.resync()
            // After a restart the queued song comes back from the session.
            runCatching { SongStore.loadQueued() }.getOrNull()?.let { s ->
                AppState.queue.restore(s, runCatching { SongStore.load(s.name) }.getOrNull())
            }
            // And "save changes?" for songs it wasn't answered for before the quit.
            AppState.queue.restoreQuestions(runCatching { SongStore.loadQuestions() }.getOrDefault(emptyList()))
            // And the set being played, where it was.
            runCatching { com.rm.acidulous.model.SetStore.loadSession() }.getOrNull()?.let { AppState.queue.restoreSet(it) }
            // And the set's mix: crossfader, song faders and where the perform effects run.
            runCatching { SongStore.loadMix() }.getOrNull()?.let { AppState.queue.restoreMix(it) }
            Log.i(TAG, if (restored != null) "resumed '${loaded.name}'" else "no session: opened '${loaded.name}'")
            status = "${NativeEngine.sampleRate / 1000}k · burst ${NativeEngine.framesPerBurst}"
        } else {
            status = "engine failed to start"
        }
        onDispose { NativeEngine.stop() }
    }

    var peak by remember { mutableStateOf(0f) }
    /** The worst callback seen since the transport last started. See the poll below. */
    var worstUs by remember { mutableStateOf(0) }
    var worstCpuUs by remember { mutableStateOf(0) }
    var wasPlaying by remember { mutableStateOf(false) }
    var lateAt by remember { mutableStateOf(0L) }
    var stalledAt by remember { mutableStateOf(0L) }
    var xrunsAt by remember { mutableStateOf(0L) }
    var lateSeen by remember { mutableStateOf(0L) }
    var strainUntil by remember { mutableStateOf(0L) }
    /** True while the engine is missing its deadline, right now. */
    var straining by remember { mutableStateOf(false) }
    // How long the automatic quality watcher has wanted each setting. 0 means
    // it doesn't want that one right now.
    var leanSince by remember { mutableStateOf(0L) }
    var fullSince by remember { mutableStateOf(0L) }
    /** Which tracks are a large enough share of a block to be worth freezing. */
    var rackHot by remember { mutableStateOf(BooleanArray(16)) }
    var lateCallbacks by remember { mutableStateOf(0L) }
    var stalled by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect { AppState.transportPlaying.value = playing }
    var bpm by remember { mutableStateOf(120f) }
    var armed by remember { mutableStateOf(false) }
    var loopScene by remember { mutableStateOf(false) }
    // The last song's last scene loops for Settings > two songs, in the engine only. See RunOut.
    var runOutLoop by remember { mutableStateOf(com.rm.acidulous.model.RunOutLoop(false)) }
    var runOutHeld by remember { mutableStateOf(false) }
    var stopAtEnd by remember { mutableStateOf(false) }
    var queuedScene by remember { mutableStateOf(-1) }
    // One per rack, read back each poll while clip mode is on. The engine
    // decides what's playing, like it does for queuedScene.
    val launchPacked = remember { LongArray(16) }
    var launchStates by remember { mutableStateOf(List(16) { LaunchState.idle }) }
    // The same for the song on the other deck, while there is one.
    val otherPacked = remember { LongArray(16) }
    var otherLaunches by remember { mutableStateOf(List(16) { LaunchState.idle }) }
    var notesOn by remember { mutableStateOf(0) }
    var notesOff by remember { mutableStateOf(0) }
    var load by remember { mutableStateOf(0f) }
    var xruns by remember { mutableStateOf(0L) }
    var fade by remember { mutableStateOf(1f) }
    var rackPeaks by remember { mutableStateOf(FloatArray(16)) }
    var clickOn by remember { mutableStateOf(false) }

    val sceneIdOf: (Long) -> String? = { id -> song.scenes.firstOrNull { it.engineId == id }?.id }
    // The other song's scene ids, for notes recorded on its deck.
    val otherSceneIdOf: (Long) -> String? = { id -> AppState.queue.otherCopy?.song?.scenes?.firstOrNull { it.engineId == id }?.id }
    fun applyRecorded(result: Recorder.Result) {
        if (result.song !== song) {
            result.song.tracks.forEachIndexed { i, t -> if (t !== song.tracks.getOrNull(i)) editor.recorded(i, t) }
        }
        if (result.push) EngineSync.sync(editor.song)
        // Notes played on the other song's tracks go into its own editor, which pushes its deck.
        val q = AppState.queue.otherCopy
        val other = result.other
        if (q != null && other != null && other !== q.song) {
            other.tracks.forEachIndexed { i, t -> if (t !== q.song.tracks.getOrNull(i)) q.editor.recorded(i, t, push = result.push) }
        }
    }
    // --- Freeze ---------------------------------------------------------
    // The render stops the audio stream while it runs, so it happens on a
    // worker with the transport stopped, one clip at a time, and the model is
    // only changed back on the main thread. Either song can be frozen, on its
    // own deck, but not while the other one plays: the stream going down
    // would cut it off.
    var freezeStatus by remember { mutableStateOf<String?>(null) }
    /** The freeze batch running, if any. Opening another song stops it first ([stopFreezing]). */
    val freezeJob = remember { arrayOfNulls<Job>(1) }
    /**
     * A Save as in progress. While it runs no freeze starts and song swaps
     * wait, since it copies renders and then rewrites the open song's ids.
     */
    val saveJob = remember { arrayOfNulls<Job>(1) }
    /** Bumped each time another song is opened, so a batch can tell its song has gone. */
    val songGeneration = remember { IntArray(1) }
    /**
     * Freezes [targets] one at a time. Freezes aren't undo steps, since a
     * freeze is a cache of the clip. [done] gets the renders that finished,
     * whenever the batch ends, even when a song swap stopped it.
     */
    fun freeze(
        targets: List<com.rm.acidulous.model.Freeze.Target>,
        deck: com.rm.acidulous.model.SongDeck = AppState.queue.openDeck,
        done: (List<com.rm.acidulous.model.Freeze.Rendered>) -> Unit = {},
    ) {
        if (targets.isEmpty() || freezeStatus != null || freezeJob[0]?.isActive == true || saveJob[0]?.isActive == true) return
        if (deck.gone) return
        if (NativeEngine.deckIsPlaying(1 - deck.deck)) {
            problem = AppStrings.getString(Res.string.app_freeze_other_playing)
            return
        }
        // Busy from the tap, so a second tap can't start a second batch.
        freezeStatus = AppStrings.getString(Res.string.app_freezing, 1, targets.size)
        freezeJob[0] = scope.launch {
            val generation = songGeneration[0]
            val rendered = ArrayList<com.rm.acidulous.model.Freeze.Rendered>()
            try {
                if (NativeEngine.isPlaying) {
                    NativeEngine.transportStop()
                    delay(120)
                }
                for ((i, t) in targets.withIndex()) {
                    if (!isActive || songGeneration[0] != generation) return@launch
                    // The song was unloaded, or the other one started.
                    val ed = deck.editor ?: return@launch
                    if (NativeEngine.deckIsPlaying(1 - deck.deck)) return@launch
                    freezeStatus = AppStrings.getString(Res.string.app_freezing, i + 1, targets.size)
                    // A freeze is a render, so it starts from the song too.
                    val song = ed.song
                    val base = deck.base
                    EngineSync.pushForRender(song, base)
                    // Not cancellable: the render can't be interrupted, and a
                    // song swap waits for it to finish before touching the engine.
                    val frozen = withContext(NonCancellable + Dispatchers.IO) {
                        com.rm.acidulous.model.Freeze.render(song, t, base)
                    } ?: continue
                    if (!isActive || songGeneration[0] != generation) {
                        File(EngineAssets.freezeRoot(), frozen.file).delete()
                        return@launch
                    }
                    song.tracks.getOrNull(t.track)?.let { rendered += com.rm.acidulous.model.Freeze.Rendered(it.id, t.sceneId, frozen) }
                    ed.editClipQuietly(t.track, t.sceneId) { it.copy(frozen = frozen) }
                }
                Log.i(TAG, "froze ${rendered.size} of ${targets.size} clip(s)")
            } finally {
                freezeStatus = null
                done(rendered)
            }
        }
    }
    /** Stops a freeze batch and waits for the render in progress. */
    suspend fun stopFreezing() {
        while (true) freezeJob[0]?.takeIf { it.isActive }?.cancelAndJoin() ?: break
    }
    val onFreeze: (com.rm.acidulous.model.SongDeck, List<com.rm.acidulous.model.Freeze.Target>) -> Unit = { deck, targets -> freeze(targets, deck) }

    /**
     * Deletes renders nothing uses: not the open song or its undo history,
     * the session or any saved song. A thawed or undone freeze keeps its file
     * until then, and a song that was never saved leaves its renders behind.
     * Runs when a song is opened. A file written after it
     * starts is never touched, so a freeze or a Save as running alongside is
     * safe, and if any saved song can't be read nothing is deleted.
     */
    fun sweepFreezes() {
        val open = editor.withHistory() + AppState.queue.otherCopy?.editor?.withHistory().orEmpty() + AppState.queue.questions()
        val since = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val root = EngineAssets.freezeRoot()
                val old = root.listFiles { it.isFile && it.lastModified() < since }?.map { it.name }.orEmpty()
                if (old.isEmpty()) return@runCatching
                val songs = SongStore.list().map { SongStore.load(it) } +
                    open + listOfNotNull(SongStore.sessionFile().takeIf { it.isFile }?.let { SongStore.decode(it.readText()) })
                val unused = com.rm.acidulous.model.Freeze.unused(old, songs)
                for (name in unused) File(root, name).delete()
                if (unused.isNotEmpty()) Log.i(TAG, "deleted ${unused.size} unused render(s)")
            }.onFailure { Log.w(TAG, "freeze sweep skipped", it) }
        }
    }

    /** The open song's tracks have new ids (old to new): settings kept by track id follow. */
    fun carryTrackIds(ids: Map<String, String>) {
        com.rm.acidulous.ui.UiPrefs.carryZooms(ids)
        com.rm.acidulous.ui.QuantiseMemory.carry(ids)
    }
    val onThaw: (com.rm.acidulous.model.SongDeck, List<com.rm.acidulous.model.Freeze.Target>) -> Unit = { deck, targets ->
        val ed = deck.editor
        if (ed != null) for (t in targets) {
            if (ed.song.tracks.getOrNull(t.track)?.clips?.get(t.sceneId)?.frozen == null) continue
            // The file stays until the sweep at the next song open, since a
            // song undo that brings back a deleted track can still name it.
            ed.editClipQuietly(t.track, t.sceneId) { it.copy(frozen = null) }
        }
    }

    /**
     * Give the engine a different song, from a standing start.
     *
     * Stop before the swap, not after: the scheduler is reading the old
     * song's scenes, and left running the playhead would carry on into the
     * new song at whatever is at those indices. Panic after, to clear the
     * tails the stop leaves ringing, and `forgetSounding` because a hub that
     * thinks a note is held will never send its note-off.
     *
     * The screen's copies of the transport state are cleared too. They'd
     * catch up from the engine within a frame, but the play button would
     * flicker.
     */
    fun swapSong(next: com.rm.acidulous.model.Song, then: () -> Unit = {}) {
        // A freeze batch has the engine mid-render, and a Save as is
        // rewriting the open song, so wait for both first.
        if (freezeJob[0]?.isActive == true || saveJob[0]?.isActive == true) {
            scope.launch {
                saveJob[0]?.join()
                stopFreezing()
                swapSong(next, then)
            }
            return
        }
        songGeneration[0]++
        AppState.queue.openReplaced()
        NativeEngine.transportStop()
        NativeEngine.queuedScene = -1
        NativeEngine.stopAtEnd = false
        editor.replace(next)
        // Every caller has saved it or just read it from a file.
        editor.markSaved()
        // Whatever the new song doesn't name goes back to its default, or a
        // rack that kept its machine would keep the last song's settings.
        EngineSync.pushUnnamedDefaults(next)
        // And back to the start, which stop doesn't do (it leaves the
        // playhead where it stopped). Without this a new song would open at
        // the old one's bar.
        NativeEngine.transportRewind()
        NativeEngine.panic()
        com.rm.acidulous.midi.MidiHub.forgetSounding()
        playing = false
        armed = false
        loopScene = false
        stopAtEnd = false
        queuedScene = -1
        sweepFreezes()
        then()
    }

    // --- Import: a MIDI file, a song bundle, or a sound ------------------------------

    /** What an import has to say: a title and a line. Not [problem], which is about audio. */
    var notice by remember { mutableStateOf<Pair<String, String>?>(null) }
    notice?.let { (title, message) ->
        com.rm.acidulous.ui.PlainDialog(title = title, onDismiss = { notice = null }, dismissLabel = stringResource(Res.string.done)) {
            Text(message, fontSize = 13.sp, color = com.rm.acidulous.ui.theme.Acid.colors.textHi)
        }
    }
    // The last run ended in a crash or a freeze: say so once and offer to
    // share the report. See CrashReports.
    var crashed by remember { mutableStateOf(AppHost.current.unreadCrashReport()) }
    crashed?.let { report ->
        com.rm.acidulous.ui.PlainDialog(
            title = stringResource(Res.string.app_crashed_title),
            onDismiss = { AppHost.current.markCrashReportRead(); crashed = null },
            dismissLabel = stringResource(Res.string.done),
            confirmLabel = stringResource(Res.string.app_crashed_share),
            onConfirm = {
                AppHost.current.markCrashReportRead()
                crashed = null
                AppHost.current.shareCrashReport(report)
            },
        ) {
            Text(
                deviceStringResource(Res.string.app_crashed_note, Res.string.app_crashed_note_desktop),
                fontSize = 13.sp, color = com.rm.acidulous.ui.theme.Acid.colors.textHi,
            )
        }
    }
    // The files folder from the last run couldn't be used: say so once.
    LaunchedEffect(FilesFolder.unusable) {
        FilesFolder.unusable?.let { path ->
            notice = AppStrings.getString(Res.string.settings_files_folder) to AppStrings.getString(Res.string.files_unusable, path)
            FilesFolder.unusable = null
        }
    }
    /** A MIDI file that's been read and is waiting for its import window: its name and its parts. */
    var midiImport by remember { mutableStateOf<Pair<String, com.rm.acidulous.model.MidiFile.Parsed>?>(null) }
    // Another file waits until a dialog that wants an answer has been closed.
    Incoming.dialogOpen = { notice != null || midiImport != null }

    /** A song name nothing saved already has: "Squelch", then "Squelch (2)". */
    fun freeSongName(wanted: String): String = SongStore.freeName(wanted)

    /** A preset file into the user's patches, and a notice of where they went. */
    suspend fun importPreset(uri: Doc, name: String, done: () -> Unit = {}) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(EngineAssets.cacheRoot(), Incoming.tempName("import", "acpreset"))
                AppHost.current.copyFromDoc(uri, tmp)
                try {
                    com.rm.acidulous.model.FilesFolder.holding { com.rm.acidulous.model.PresetFile.read(tmp, EngineAssets.userRoot()) }
                } finally {
                    tmp.delete()
                }
            }.getOrNull()
        }
        if (result == null) {
            notice = AppStrings.getString(Res.string.app_open_failed_title) to AppStrings.getString(Res.string.preset_not_a_preset, name)
        } else {
            if (result.media > 0) com.rm.acidulous.engine.EngineSync.voicesChanged()
            notice = AppStrings.getString(Res.string.preset_imported_title) to
                AppStrings.getString(Res.string.preset_imported, result.unit, result.names.joinToString(", ")) +
                    (if (result.missing.isEmpty()) "" else "\n" + AppStrings.getString(Res.string.preset_imported_missing, result.missing.joinToString(", ")))
        }
        done()
    }

    /**
     * One entry point for everything from outside, sorted by file name: the
     * system picker offers every file, and MIDI files, bundles and WAVs go to
     * different places. Files shared to the app or opened with it arrive
     * here too.
     */
    fun importFile(uri: Doc) {
        val name = AppHost.current.docName(uri, "file")
        val ext = name.substringAfterLast('.', "").lowercase()
        val stem = name.substringBeforeLast('.').ifBlank { AppStrings.getString(Res.string.app_imported) }
        when (ext) {
            "mid", "midi", "smf", "kar" -> launchImport {
                val parsed = withContext(Dispatchers.IO) {
                    runCatching { com.rm.acidulous.model.MidiFile.read(AppHost.current.readDoc(uri)) }
                }
                parsed.onSuccess { p ->
                    if (p.parts.isEmpty()) notice = AppStrings.getString(Res.string.app_import_empty_title) to AppStrings.getString(Res.string.app_import_empty, name)
                    else midiImport = stem to p
                }.onFailure { notice = AppStrings.getString(Res.string.app_open_failed_title) to AppStrings.getString(Res.string.app_open_failed, name, it.message) }
            }
            "acpreset" -> launchImport { importPreset(uri, name) }
            "zip" -> launchImport {
                // A song bundle, a voice someone shared from the voice page, or a preset file.
                var voice: String? = null
                var preset = false
                val song = withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = File(EngineAssets.cacheRoot(), Incoming.tempName("import", "zip"))
                        AppHost.current.copyFromDoc(uri, tmp)
                        try {
                            if (com.rm.acidulous.model.PresetFile.isPreset(tmp)) {
                                preset = true
                                null
                            } else if (com.rm.acidulous.model.voice.VoiceImport.kindOf(tmp) == com.rm.acidulous.model.voice.VoiceImport.Kind.Voice) {
                                voice = com.rm.acidulous.model.FilesFolder.holding { com.rm.acidulous.model.voice.VoiceImport.read(tmp, EngineAssets.userRoot()) }
                                null
                            } else {
                                com.rm.acidulous.model.FilesFolder.holding { com.rm.acidulous.model.SongBundle.read(tmp, EngineAssets.userRoot()) }
                            }
                        } finally {
                            tmp.delete()
                        }
                    }.getOrNull()
                }
                if (preset) {
                    importPreset(uri, name)
                } else if (voice != null) {
                    com.rm.acidulous.engine.EngineSync.voicesChanged()
                    notice = AppStrings.getString(Res.string.app_voice_imported_title) to AppStrings.getString(Res.string.app_voice_imported, voice)
                } else if (song == null) {
                    notice = AppStrings.getString(Res.string.app_open_failed_title) to AppStrings.getString(Res.string.app_not_a_bundle, name)
                } else {
                    // Freezes don't come in a bundle, so its frozen clips are rendered again here.
                    val arrival = com.rm.acidulous.model.SongBundle.arrive(song)
                    val named = arrival.song.copy(name = freeSongName(song.name))
                    SongStore.save(named)
                    swapSong(named) {
                        carryTrackIds(arrival.ids)
                        // The renders go into the saved song as they're done, even if
                        // another song is opened before the batch gets through.
                        freeze(arrival.refreeze) { rendered ->
                            if (rendered.isNotEmpty()) runCatching {
                                SongStore.save(com.rm.acidulous.model.Freeze.withRenders(SongStore.load(named.name), rendered))
                            }.onFailure { Log.w(TAG, "couldn't save the renders of ${named.name}", it) }
                        }
                    }
                }
            }
            // The longest any machine takes (the ten minutes a slicer can
            // hold), since it's not known yet what this sound is for.
            "wav", "wave", "aif", "aiff", "aifc", "flac", "mp3" ->
                bringIn(uri, "sample.wav", NativeEngine.SLICE_SECONDS) { rel ->
                    notice = AppStrings.getString(Res.string.app_sound_added_title) to AppStrings.getString(Res.string.app_sound_added, rel.substringAfterLast('/'))
                }
            // A tuning: checked by reading it, then kept as the file it is.
            "scl" -> launchImport {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val text = AppHost.current.readDoc(uri).decodeToString()
                        val tuning = com.rm.acidulous.model.Tunings.parseScl(text, stem)
                        val dir = com.rm.acidulous.model.TuningStore.directory(EngineAssets.userRoot())
                        com.rm.acidulous.model.FilesFolder.writing {
                            File(dir, stem.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + ".scl").writeTextSafely(text)
                        }
                        tuning
                    }
                }
                result.onSuccess {
                    notice = AppStrings.getString(Res.string.app_tuning_added_title) to
                        AppStrings.getQuantityString(Res.plurals.app_tuning_added, it.cents.size, it.name, it.cents.size)
                }.onFailure { notice = AppStrings.getString(Res.string.app_open_failed_title) to AppStrings.getString(Res.string.app_open_failed, name, it.message) }
            }
            else -> notice = AppStrings.getString(Res.string.app_open_failed_title) to AppStrings.getString(Res.string.app_import_what)
        }
    }
    val importPicker = rememberOpenDocument { uri ->
        if (uri != null) importFile(uri)
    }
    // Opened with the app or shared to it. Declared after the session is
    // restored, so it runs after it and isn't replaced by it.
    LaunchedEffect(Incoming.doc) {
        val uri = Incoming.doc ?: return@LaunchedEffect
        Incoming.doc = null
        importFile(uri)
    }

    /** The open song as a bundle, through the share sheet. */
    fun shareSong() {
        scope.launch {
            val bundle = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(EngineAssets.cacheRoot(), "shared").apply { deleteRecursively(); mkdirs() }
                    val file = File(dir, safeName(song.name) + ".zip")
                    com.rm.acidulous.model.SongBundle.write(song, EngineAssets.userRoot(), file, songEngineLines(song))
                    file
                }
            }
            bundle.mapCatching { AppHost.current.shareFile(it, "application/zip", song.name) }
                .onFailure { notice = AppStrings.getString(Res.string.app_share_failed_title) to (it.message ?: AppStrings.getString(Res.string.app_share_failed)) }
        }
    }
    /** A patch, or all the user's patches of [key], as a preset file through the share sheet. */
    fun sharePreset(key: String, name: String?, factory: Boolean) {
        scope.launch {
            val root = EngineAssets.userRoot()
            val unit = key.removePrefix(PatchStore.FX).removePrefix(PatchStore.MOD)
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    val patches = when {
                        name == null -> PatchStore.userList(key).mapNotNull { PatchStore.loadUser(key, it) }
                        factory -> PatchStore.factory(key).filter { it.name == name }
                        else -> listOfNotNull(PatchStore.loadUser(key, name))
                    }
                    if (patches.isEmpty()) throw IllegalStateException(AppStrings.getString(Res.string.preset_share_failed))
                    val dir = File(EngineAssets.cacheRoot(), "shared").apply { deleteRecursively(); mkdirs() }
                    val file = File(dir, safeName(name ?: "$unit patches") + "." + com.rm.acidulous.model.PresetFile.EXTENSION)
                    // The engine lines are recorded dry on the main thread, where EngineSync's memory is used; nothing reaches the engine.
                    val engine: (suspend (Patch) -> com.rm.acidulous.model.PresetEngine.Recording?)? =
                        if (!com.rm.acidulous.util.canRecordEngineLines) null else { p ->
                            runCatching { withContext(Dispatchers.Main) { com.rm.acidulous.model.PresetEngine.record(p, root) } }.getOrNull()
                        }
                    com.rm.acidulous.model.PresetFile.write(key, patches, root, file, engine)
                }
            }
            written.mapCatching { w ->
                if (w.missing.isNotEmpty()) notice = AppStrings.getString(Res.string.preset_missing_title) to
                    AppStrings.getString(Res.string.preset_missing, w.missing.joinToString(", "))
                AppHost.current.shareFile(w.file, "application/zip", name ?: unit)
            }.onFailure { notice = AppStrings.getString(Res.string.preset_share_failed_title) to (it.message?.takeIf { m -> m.isNotBlank() } ?: AppStrings.getString(Res.string.preset_share_failed)) }
        }
    }
    PresetHost.share = ::sharePreset
    PresetHost.import = { doc, done ->
        scope.launch { importPreset(doc, AppHost.current.docName(doc, "file"), done) }
    }
    midiImport?.let { (name, parsed) ->
        com.rm.acidulous.ui.MidiImportDialog(
            fileName = name,
            parsed = parsed,
            onDismiss = { midiImport = null },
            onImport = { song ->
                midiImport = null
                val named = song.copy(name = freeSongName(song.name))
                swapSong(named)
                SongStore.save(named)
            },
        )
    }


    /**
     * The record button, which also starts the microphone when a Bias lane is
     * armed.
     *
     * One button, because the control you press while the song is already
     * playing should be the one already under your thumb.
     *
     * The capture runs from when it's armed rather than from when the
     * transport starts, so nothing is lost while getting ready. The seconds
     * before play belong to no cell, the engine marks nothing for them, and
     * the split leaves them out.
     */
    fun startBiasCapture() {
        // The capture needs the input open, and it isn't open by default
        // since the microphone shouldn't be held when nobody asked. Opened
        // here and left open. Stopping the capture ends the recording, not
        // closing the stream.
        NativeEngine.startInput(com.rm.acidulous.ui.UiPrefs.inputDevice)
        val root = com.rm.acidulous.io.File(EngineAssets.userRoot(), "samples").apply { mkdirs() }
        val target = com.rm.acidulous.io.File(root, uniqueIn(root, "take.wav"))
        val error = NativeEngine.startCapture(target.absolutePath, 0)
        if (error.isNotEmpty()) {
            problem = AppStrings.getString(Res.string.app_record_failed, error)
            BiasArm.clear()
            return
        }
        biasTakeFile = target
    }

    /**
     * Stop the microphone and cut what was recorded into cells.
     *
     * No audio is copied: one file, N cells, each a window into it. The
     * waveforms all come from one decode (see `TakePeaks.slice`), because
     * reading a take across five scenes five times would be five peaks of
     * 100 MB to draw two hundred columns.
     */
    fun finishBiasCapture() {
        val file = biasTakeFile ?: return
        val track = BiasArm.track
        val lane = BiasArm.lane
        // The armed lane's song, either one; gone if it was unloaded since.
        val deck = AppState.queue.deckOf(BiasArm.song)
        val editor = deck.editor
        val sceneIdOf: (Long) -> String? = { id -> editor?.song?.scenes?.firstOrNull { it.engineId == id }?.id }
        biasTakeFile = null
        NativeEngine.stopCapture()
        val raw = LongArray(NativeEngine.MAX_MARKS * NativeEngine.MARK_LONGS)
        val count = NativeEngine.captureMarks(raw)
        val frames = NativeEngine.capturedFrames
        if (count < 0) {
            // The buffer dropped frames, so every index after the drop is
            // wrong. The recording is kept (it's in the library and can be
            // placed by hand) but mustn't be cut up.
            problem = AppStrings.getString(Res.string.app_record_gap)
            return
        }
        if (count == 0 || track < 0 || lane < 0 || editor == null) {
            problem = AppStrings.getString(Res.string.app_record_unplaced)
            return
        }
        val rel = "samples/" + file.name
        // Logged because a split that goes wrong is silent, and the marks are
        // the only place to see what happened afterwards.
        Log.i(TAG, "bias split: $count mark(s) over $frames frames: " +
            marksFrom(raw, count).take(8)
                .joinToString(" ") { "${it.frame}@${it.sceneId}+${it.tick}/${it.cycleTicks}" })
        val takes = splitTake(marksFrom(raw, count), frames, rel, sceneIdOf)
        if (takes.isEmpty()) {
            problem = AppStrings.getString(Res.string.app_record_too_short)
            return
        }
        scope.launch {
            val whole = withContext(Dispatchers.Default) { TakePeaks.load(EngineSync.sampleRoot, rel) }
            // Every file the touched lanes' stacks will play, for their shapes.
            val files = takes.map { it.first }.distinct().flatMap { sceneId ->
                editor.song.tracks.getOrNull(track)?.clips?.get(sceneId)?.audio?.lane(lane)?.stack()?.map { it.file }.orEmpty()
            }.toSet() - rel
            val shapes = files.associateWith { f -> withContext(Dispatchers.Default) { TakePeaks.load(EngineSync.sampleRoot, f) } } + (rel to whole)
            // Each pass is its own undo step, so undo takes back the newest
            // pass. A run through the song is one pass however many scenes it
            // crossed.
            val steps = editor.song.recordedSteps(
                track, lane, takes,
                drawn = { take -> if (whole == null) take else take.copy(peaks = TakePeaks.slice(whole, take.offset, take.frames)) },
                comp = { held -> TakePeaks.comp(held) { shapes[it] } },
            )
            for ((i, step) in steps.withIndex()) editor.edit(track, push = i == steps.lastIndex) { step }
            // The queued song's editor pushes itself.
            if (!deck.queued) EngineSync.sync(editor.song)
        }
    }

    /**
     * Asks for the microphone permission when it's needed: the first time a
     * lane is armed and record is pressed, rather than sending the user off
     * to the recorder window.
     */
    val askToRecord = com.rm.acidulous.ui.rememberPermissions { ok ->
        if (ok) startBiasCapture()
        else problem = AppStrings.getString(Res.string.app_record_permission)
    }
    fun mayRecord(): Boolean = askToRecord.has(com.rm.acidulous.ui.Permissions.RECORD_AUDIO)

    val onArm: (Boolean) -> Unit = { on ->
        NativeEngine.recordArmed = on
        if (on) {
            if (BiasArm.any) {
                if (mayRecord()) startBiasCapture()
                else askToRecord.ask(com.rm.acidulous.ui.Permissions.RECORD_AUDIO)
            }
        } else {
            applyRecorded(recorder.flush(song, sceneIdOf, AppState.queue.otherCopy?.song, otherSceneIdOf, otherId = AppState.queue.otherCopy?.id ?: -1L))
            editor.endTake()
            AppState.queue.otherCopy?.editor?.endTake()
            finishBiasCapture()
        }
    }
    // Empty launcher cells record into themselves. It arms recording like the
    // ○ button does, and points MIDI in at the track it's looping.
    // One arm for both songs' loopers, so one finishing doesn't stop the other recording.
    val onArmNow by rememberUpdatedState(onArm)
    val loopArm = remember {
        com.rm.acidulous.ui.LoopArm(arm = { on -> armed = on; onArmNow(on) }, armed = { NativeEngine.recordArmed })
    }
    val looper = remember(editor) {
        com.rm.acidulous.ui.Looper(
            editor,
            loopArm,
            focus = { track -> midiTrack = track; AppState.midiSong.value = com.rm.acidulous.model.SongDeck.OPEN },
        )
    }
    // The same on the other song's block, launching on its deck.
    val queuedForLoops = AppState.queue.otherCopy
    val otherLooper = remember(queuedForLoops) {
        queuedForLoops?.let { q ->
            com.rm.acidulous.ui.Looper(
                q.editor,
                loopArm,
                focus = { track -> midiTrack = track; AppState.midiSong.value = q.id },
                launch = { track, sceneId -> AppState.queue.launchClip(track, sceneId) },
                cancelLaunch = { track -> AppState.queue.cancelLaunch(track) },
                // Launching on the queued song starts its deck.
                play = {},
                stop = { NativeEngine.deckStop(1) },
            )
        }
    }
    val otherLooperNow = rememberUpdatedState(otherLooper)
    // When the queued song goes: after a change it's the open song and its loops carry on there; otherwise they go.
    DisposableEffect(otherLooper) {
        val q = queuedForLoops
        onDispose {
            if (otherLooper != null) {
                if (q != null && AppState.queue.openedId == q.id) looper.adopt(otherLooper) else otherLooper.release()
            }
        }
    }
    val onLoopScene: (Boolean) -> Unit = { on ->
        loopScene = on
        NativeEngine.setLoopScene(on || runOutLoop.loop)
    }

    // A Launchpad Pro [MK3], played by the app. The surface decides what it
    // shows and what a press means (midi/launchpad/Surface.kt). Here it gets
    // a snapshot of the app thirty times a second and its presses are carried
    // out. Its notes go to its selected track whatever the MIDI routing says,
    // since it's part of the app rather than a keyboard on a channel, and each
    // note-off goes where its note-on went.
    val lpNoteRack = remember { IntArray(128) { -1 } }
    // The device faders: a machine's first eight continuous knobs, looked up
    // once per type rather than thirty times a second.
    val lpKnobs = remember { HashMap<String, List<com.rm.acidulous.engine.ParamInfo>>() }
    fun lpDeviceKnobs(type: String) = lpKnobs.getOrPut(type) {
        NativeEngine.machineParamInfo(type).filter { it.curve != 2 }.take(8)
    }
    val lpAct by rememberUpdatedState<(com.rm.acidulous.midi.launchpad.LpAction) -> Unit> { a ->
        val none = NativeEngine.NO_CHANNEL
        // With two songs, actions marked other go to the second song through
        // the queue (its SongDeck), and the played song's to whichever it is.
        val queue = AppState.queue
        val q = queue.otherCopy
        val openPlaying = playing && (queue.otherSong == null || NativeEngine.deckIsPlaying(0))
        val playedEditor = AppState.playedDeck.editor ?: editor
        val playedSong = playedEditor.song
        when (a) {
            is com.rm.acidulous.midi.launchpad.LpAction.NoteOn -> {
                val rack = AppState.playedRack()
                lpNoteRack[a.note] = rack
                NativeEngine.midiEvent(rack, 0x90, a.note, a.velocity, none)
            }
            is com.rm.acidulous.midi.launchpad.LpAction.NoteOff -> {
                val rack = lpNoteRack[a.note].takeIf { it >= 0 } ?: AppState.playedRack()
                lpNoteRack[a.note] = -1
                NativeEngine.midiEvent(rack, 0x80, a.note, 0, none)
            }
            is com.rm.acidulous.midi.launchpad.LpAction.Pressure -> {
                val rack = lpNoteRack[a.note]
                if (rack >= 0) NativeEngine.midiEvent(rack, 0xa0, a.note, a.value, none)
            }
            // The app's own actions, so the surface and the screen agree on
            // what play, record and undo do.
            com.rm.acidulous.midi.launchpad.LpAction.Play ->
                if (!com.rm.acidulous.ui.KeyHub.run(com.rm.acidulous.ui.KeyAction.PlayStop)) {
                    if (playing) NativeEngine.transportStop() else EngineSync.play(position.scene, com.rm.acidulous.ui.UiPrefs.clipMode)
                }
            com.rm.acidulous.midi.launchpad.LpAction.Record ->
                if (!com.rm.acidulous.ui.KeyHub.run(com.rm.acidulous.ui.KeyAction.Record)) onArm(!armed)
            com.rm.acidulous.midi.launchpad.LpAction.Panic -> com.rm.acidulous.ui.panicEverything()
            com.rm.acidulous.midi.launchpad.LpAction.Undo -> com.rm.acidulous.ui.KeyHub.run(com.rm.acidulous.ui.KeyAction.Undo)
            com.rm.acidulous.midi.launchpad.LpAction.Redo -> com.rm.acidulous.ui.KeyHub.run(com.rm.acidulous.ui.KeyAction.Redo)
            com.rm.acidulous.midi.launchpad.LpAction.LoopScene -> onLoopScene(!loopScene)
            is com.rm.acidulous.midi.launchpad.LpAction.SelectTrack -> when {
                a.other -> if (q != null && a.index in q.song.tracks.indices) {
                    midiTrack = a.index
                    AppState.midiSong.value = q.id
                    queue.focus(true)
                }
                a.index in song.tracks.indices -> {
                    midiTrack = a.index
                    AppState.midiSong.value = com.rm.acidulous.model.SongDeck.OPEN
                    queue.focus(false)
                }
            }
            // The second song's scene, on its own deck, as its block's header does.
            is com.rm.acidulous.midi.launchpad.LpAction.PlayScene -> if (a.other) {
                if (com.rm.acidulous.ui.UiPrefs.clipMode) queue.otherSong?.scenes?.getOrNull(a.index)?.let { queue.launchScene(it.engineId) }
            } else song.scenes.getOrNull(a.index)?.let { scene ->
                // Like tapping the scene in the grid.
                when {
                    com.rm.acidulous.ui.UiPrefs.clipMode -> {
                        queue.focus(false)
                        NativeEngine.launchScene(scene.engineId)
                        if (!openPlaying) EngineSync.play(0, true)
                    }
                    playing && position.scene == a.index -> NativeEngine.stopAtEnd = !NativeEngine.stopAtEnd
                    playing -> NativeEngine.queuedScene = if (NativeEngine.queuedScene == a.index) -1 else a.index
                    else -> { onLoopScene(song.loopSong); EngineSync.play(a.index, false) }
                }
            }
            is com.rm.acidulous.midi.launchpad.LpAction.LaunchClip -> if (a.other) {
                queue.otherSong?.scenes?.getOrNull(a.scene)?.let { queue.launchClip(a.track, it.engineId) }
            } else song.scenes.getOrNull(a.scene)?.let { scene ->
                queue.focus(false)
                NativeEngine.launchClip(a.track, scene.engineId)
                if (!openPlaying) EngineSync.play(0, true)
            }
            // Like the clip window's clear and cut, and the scene menu's
            // duplicate, on the song the pad belongs to.
            is com.rm.acidulous.midi.launchpad.LpAction.ClearClip -> {
                val ed = if (a.other) q?.editor else editor
                ed?.song?.scenes?.getOrNull(a.scene)?.let { scene -> ed.editClip(a.track, scene.id) { it.cleared() } }
            }
            is com.rm.acidulous.midi.launchpad.LpAction.CopyClipDown -> {
                val ed = if (a.other) q?.editor else editor
                val s = ed?.song
                val from = s?.scenes?.getOrNull(a.scene)
                val to = s?.scenes?.getOrNull(a.scene + 1)
                val clip = from?.let { s.tracks.getOrNull(a.track)?.clips?.get(it.id) }
                if (ed != null && to != null && clip != null) ed.edit(a.track) { t -> t.copy(clips = t.clips + (to.id to clip)) }
            }
            is com.rm.acidulous.midi.launchpad.LpAction.DuplicateScene -> (if (a.other) q?.editor else editor)?.editSong { it.duplicateScene(a.scene) }
            is com.rm.acidulous.midi.launchpad.LpAction.ToggleMute ->
                (if (a.other) q?.editor else editor)?.edit(a.track) { t -> t.copy(mixer = t.mixer.copy(mute = !t.mixer.mute)) }
            is com.rm.acidulous.midi.launchpad.LpAction.ToggleSolo ->
                (if (a.other) q?.editor else editor)?.edit(a.track) { t -> t.copy(mixer = t.mixer.copy(solo = !t.mixer.solo)) }
            is com.rm.acidulous.midi.launchpad.LpAction.Crossfader -> queue.controlCrossfaderToOther(a.value)
            // The jump button: focus and the played song move to that song, on the same track if it has one.
            // A dropped song playing out takes the focus but not the played track: it can't be played into.
            is com.rm.acidulous.midi.launchpad.LpAction.FocusSong -> {
                val tracks = (if (a.other) q?.song else song)?.tracks?.size ?: 0
                if (tracks > 0 && (!a.other || q != null)) {
                    queue.focus(a.other)
                    midiTrack = midiTrack.coerceIn(0, tracks - 1)
                    AppState.midiSong.value = if (a.other) q!!.id else com.rm.acidulous.model.SongDeck.OPEN
                } else if (a.other && queue.otherSong != null) {
                    queue.focus(true)
                }
            }
            com.rm.acidulous.midi.launchpad.LpAction.StopClips ->
                if (com.rm.acidulous.ui.UiPrefs.clipMode && playing) com.rm.acidulous.AppState.queue.stopAllClips() else NativeEngine.transportStop()
            // A step: removes the note starting there at that pitch, or adds
            // one a step long. One undo each, like a tap in the roll.
            is com.rm.acidulous.midi.launchpad.LpAction.ToggleStep -> playedSong.scenes.getOrNull(a.scene)?.let { scene ->
                playedEditor.editClip(a.track, scene.id) { clip ->
                    val i = clip.notes.indexOfFirst { it.pitch == a.pitch && it.tick >= a.tick && it.tick < a.tick + clip.grid }
                    if (i >= 0) clip.copy(notes = clip.notes.filterIndexed { j, _ -> j != i })
                    else clip.copy(notes = (clip.notes + com.rm.acidulous.model.Note(a.tick, a.length, a.pitch, 100)).sortedBy { it.tick })
                }
            }
            // Like the mixer strips, the panel knobs and the perform page send them.
            is com.rm.acidulous.midi.launchpad.LpAction.SetMix -> {
                val (name, update) = when (a.fader) {
                    com.rm.acidulous.midi.launchpad.LpFader.Level -> "gain" to { m: com.rm.acidulous.model.Mixer -> m.copy(volume = com.rm.acidulous.model.EngineParams.volumeFrom01(a.value)) }
                    com.rm.acidulous.midi.launchpad.LpFader.Pan -> "pan" to { m: com.rm.acidulous.model.Mixer -> m.copy(pan = com.rm.acidulous.model.EngineParams.panFrom01(a.value)) }
                    com.rm.acidulous.midi.launchpad.LpFader.SendA -> "sendreverb" to { m: com.rm.acidulous.model.Mixer -> m.copy(sendReverb = a.value) }
                    else -> "senddelay" to { m: com.rm.acidulous.model.Mixer -> m.copy(sendDelay = a.value) }
                }
                val deck = if (a.other) queue.queuedDeck else queue.openDeck
                val ed = deck?.editor
                if (deck != null && ed != null) {
                    NativeEngine.setParam(deck.rack(a.track), "channel", name, a.value)
                    ed.edit(a.track) { t -> t.copy(mixer = update(t.mixer)) }
                }
            }
            is com.rm.acidulous.midi.launchpad.LpAction.SetDevice -> playedSong.tracks.getOrNull(midiTrack)?.let { t ->
                lpDeviceKnobs(t.machine.type).getOrNull(a.index)?.let { p ->
                    NativeEngine.setParam(AppState.playedRack(), "machine", p.name, a.value, record = true)
                    playedEditor.edit(midiTrack) { it.withParam(p.name, a.value) }
                }
            }
            // On the track the surface says, of the song it's in. After a change the queued song is the open one.
            is com.rm.acidulous.midi.launchpad.LpAction.PerformParam -> {
                val deck = (if (a.other) queue.queuedDeck else null) ?: queue.openDeck
                NativeEngine.setParam(deck.rack(a.track), "perform", a.name, a.value, record = true)
            }
            // Uses the Quantise window's last settings, since they mean the same thing.
            is com.rm.acidulous.midi.launchpad.LpAction.QuantiseClip -> playedSong.scenes.getOrNull(a.scene)?.let { scene ->
                playedEditor.editClip(a.track, scene.id) { clip ->
                    val len = playedSong.clipLengthTicks(scene.id, clip)
                    clip.copy(notes = com.rm.acidulous.ui.QuantiseMemory.applyTo(playedSong, clip, len).sortedBy { it.tick })
                }
            }
        }
    }
    // The song played notes go to: the open one, or the second song after a
    // pad or track of its was pressed.
    val lpPlayedDeck = AppState.playedDeck
    val lpPlayedSong = (if (lpPlayedDeck.queued) AppState.queue.otherCopy?.observed else null) ?: song
    val playedScale = lpPlayedSong.tracks.getOrNull(midiTrack)?.let { t ->
        val root = com.rm.acidulous.model.Scales.rootFor(lpPlayedSong, t)
        val classes = com.rm.acidulous.model.Scales.activeFor(lpPlayedSong, t)
        if (root == null || classes == null) null to null
        else root to classes.map { Math.floorMod(it - root, 12) }.sorted()
    } ?: (null to null)
    fun lpTracks(s: com.rm.acidulous.model.Song, states: List<LaunchState>) = s.tracks.mapIndexed { i, t ->
        com.rm.acidulous.midi.launchpad.LpTrack(
            colour = com.rm.acidulous.midi.launchpad.Rgb.fromArgb(com.rm.acidulous.ui.trackColour(i, t.colour).toArgb()),
            // Lowest first for the sequencer, like the drum grid, and in
            // the on-screen pad order for the note page.
            drums = if (com.rm.acidulous.model.MachineUi.kindOf(t.machine) == com.rm.acidulous.model.MachineKind.Drums) {
                com.rm.acidulous.model.MachineUi.voicesOf(t.machine).map { it.note }.sorted()
            } else null,
            pads = if (com.rm.acidulous.model.MachineUi.kindOf(t.machine) == com.rm.acidulous.model.MachineKind.Drums) {
                val voices = com.rm.acidulous.model.MachineUi.voicesOf(t.machine)
                com.rm.acidulous.model.MachineUi.padOrder(t.machine.type, voices).map { it.note }
            } else null,
            clips = s.scenes.indices.filter { s.scenes[it].id in t.clips }.toSet(),
            mute = t.mixer.mute,
            solo = t.mixer.solo,
            playingScene = states.getOrNull(i)?.takeIf { it.playing }?.scene ?: -1,
            queuedScene = states.getOrNull(i)?.takeIf { it.queued }?.pending ?: -1,
            level = com.rm.acidulous.model.EngineParams.volume01(t.mixer.volume),
            pan = com.rm.acidulous.model.EngineParams.pan01(t.mixer.pan),
            sendA = t.mixer.sendReverb,
            sendB = t.mixer.sendDelay,
        )
    }
    val lpSample by rememberUpdatedState {
        val other = AppState.queue.otherSong
        val playedOther = lpPlayedDeck.queued && other != null
        com.rm.acidulous.midi.launchpad.LpView(
            tracks = lpTracks(song, launchStates),
            played = midiTrack,
            // The played track's scale, as its roll shows it: its own, or the song's.
            root = playedScale.first,
            intervals = playedScale.second,
            scaleLocked = lpPlayedSong.tracks.getOrNull(midiTrack)?.let { com.rm.acidulous.model.Scales.activeFor(it) != null } == true,
            playing = playing,
            armed = armed,
            loop = loopScene,
            beat = (position.tickInIteration % com.rm.acidulous.model.PPQN).toFloat() / com.rm.acidulous.model.PPQN,
            scenes = song.scenes.size,
            clipMode = com.rm.acidulous.ui.UiPrefs.clipMode,
            scene = position.scene,
            queuedScene = NativeEngine.queuedScene,
            seq = run {
                // The played track's clip: in clip mode the scene it's
                // playing, otherwise the song's.
                val ps = lpPlayedSong
                val t = ps.tracks.getOrNull(midiTrack) ?: return@run null
                val clipMode = com.rm.acidulous.ui.UiPrefs.clipMode
                val ls = (if (playedOther) otherLaunches else launchStates).getOrNull(midiTrack)
                val sceneIdx = when {
                    clipMode && ls?.playing == true -> ls.scene
                    playedOther -> 0
                    else -> position.scene
                }
                val scene = ps.scenes.getOrNull(sceneIdx) ?: return@run null
                val clip = t.clips[scene.id] ?: ps.emptyClipFor(scene.id)
                val len = ps.clipLengthTicks(scene.id, clip).coerceAtLeast(1)
                val head = when {
                    !playing -> -1
                    clipMode -> if (ls?.playing == true && ls.scene == sceneIdx) (ls.tickInCycle % len).toInt() else -1
                    !playedOther && position.scene == sceneIdx -> (position.tickInIteration % len).toInt()
                    else -> -1
                }
                com.rm.acidulous.midi.launchpad.LpSeq(sceneIdx, clip.grid.coerceAtLeast(1), len, clip.notes.map { it.tick to it.pitch }, head)
            },
            device = lpPlayedSong.tracks.getOrNull(midiTrack)?.let { t ->
                lpDeviceKnobs(t.machine.type).map { p -> t.machine.params[p.name] ?: p.defaultNormalized }
            } ?: emptyList(),
            other = other?.let { com.rm.acidulous.midi.launchpad.LpSong(lpTracks(it, otherLaunches), it.scenes.size) },
            playedOther = playedOther,
            crossfader = if (other != null) AppState.queue.crossfaderToOther else null,
            focusOther = AppState.queue.focusQueued,
        )
    }
    val launchpad = remember { com.rm.acidulous.ui.launchpad.LaunchpadController { lpAct(it) } }
    launchpad.notesOnly = com.rm.acidulous.ui.UiPrefs.launchpadNotesOnly
    LaunchedEffect(launchpad) {
        launchpad.attach()
        try {
            while (true) {
                if (com.rm.acidulous.midi.MidiHub.launchpadHere && com.rm.acidulous.midi.MidiHub.launchpadOn) {
                    launchpad.view = lpSample()
                    launchpad.frame()
                    delay(33)
                } else {
                    delay(300)
                }
            }
        } finally {
            launchpad.detach()
        }
    }
    /**
     * Song to clip mode and back: just flip the flag. Hoisted, so the chip on
     * screen and a mapped pad do the same thing.
     *
     * The scheduler does the handover (`SceneScheduler::process` watches for
     * the flag to change). Going in, `adoptPlayingScene` gives every rack the
     * scene it's already playing at the phase it's already at, so nothing
     * restarts or stops, and clips just loop instead of the arranger moving
     * on. Coming out, the launcher runs to the next bar line and
     * `handBackToScenes` puts everyone on the scene most racks are already
     * playing, in phase.
     *
     * So don't do anything else here. Calling `transportStop` would silence
     * what the scheduler is about to adopt, and queuing `launchClip` requests
     * would restart every clip on top of the adoption.
     */
    val onClipMode: (Boolean) -> Unit = { on ->
        com.rm.acidulous.ui.UiPrefs.chooseClipMode(on)
        NativeEngine.setLaunchQuantise(com.rm.acidulous.ui.UiPrefs.launchQuantise * song.signature.ticksPerBar)
    }

    // The Exquis as a controller (midi/exquis), drawn from the same view as
    // the Launchpad and sending the same actions.
    // A new version, looked for once a day (see UpdateCheck), and again when
    // the switch in Settings is turned back on.
    LaunchedEffect(com.rm.acidulous.ui.UiPrefs.updateChecks) { com.rm.acidulous.ui.UpdateCheck.run() }
    val exquis = remember { com.rm.acidulous.ui.exquis.ExquisController { lpAct(it) } }
    exquis.notesOnly = com.rm.acidulous.ui.UiPrefs.exquisNotesOnly
    exquis.hold = com.rm.acidulous.ui.UiPrefs.exquisHold
    LaunchedEffect(exquis) {
        exquis.attach()
        try {
            while (true) {
                if (com.rm.acidulous.midi.MidiHub.exquisHere && com.rm.acidulous.midi.MidiHub.exquisButtons) {
                    exquis.view = lpSample()
                    exquis.frame()
                    delay(33)
                } else {
                    delay(300)
                }
            }
        } finally {
            exquis.detach()
        }
    }

    // Controller mappings. The hub offers every CC and note-on here before it
    // reaches the engine, and this decides whether it's being learned, drives
    // something, or carries on as normal MIDI. It sits below the transport's
    // own handlers so a mapped pad presses exactly the button the screen
    // would.
    com.rm.acidulous.midi.MidiHub.onMappable = onMappable@{ cc, note, value, routedRack ->
        val waiting = com.rm.acidulous.ui.UiPrefs.mapWaiting
        if (com.rm.acidulous.ui.UiPrefs.mapMode && waiting != null) {
            learnMapping(waiting, cc, note)
            return@onMappable true
        }
        val m = com.rm.acidulous.model.Mappings.find(
            song, com.rm.acidulous.ui.UiPrefs.mappings, cc = cc, note = note,
        ) ?: return@onMappable false
        val pressed = note != null || value >= com.rm.acidulous.model.Mappings.PRESS
        if (m.isAction) {
            // Fill is the only action that's held rather than triggered, so
            // it's the only one that needs the release as well as the press.
            if (m.action == com.rm.acidulous.model.Action.Fill.name) {
                com.rm.acidulous.ui.UiPrefs.holdFill(pressed)
            } else if (pressed) {
                when (m.action) {
                    com.rm.acidulous.model.Action.Play.name -> EngineSync.play(launcher = com.rm.acidulous.ui.UiPrefs.clipMode)
                    com.rm.acidulous.model.Action.Stop.name -> NativeEngine.transportStop()
                    com.rm.acidulous.model.Action.PlayStop.name ->
                        if (playing) NativeEngine.transportStop() else EngineSync.play(launcher = com.rm.acidulous.ui.UiPrefs.clipMode)
                    com.rm.acidulous.model.Action.Panic.name -> com.rm.acidulous.ui.panicEverything()
                    com.rm.acidulous.model.Action.RecordArm.name -> { armed = !armed; onArm(armed) }
                    com.rm.acidulous.model.Action.LoopScene.name -> onLoopScene(!loopScene)
                    com.rm.acidulous.model.Action.ClipMode.name -> onClipMode(!com.rm.acidulous.ui.UiPrefs.clipMode)
                }
            }
        } else {
            fireMapping(m, value, note != null, routedRack)
        }
        true
    }

    // The singer's dictionary, the first time a song has a singer. Its words
    // were said from their spelling until now, so the song goes again.
    val hasSinger = song.tracks.any { com.rm.acidulous.model.MachineUi.sendsWords(it) }
    LaunchedEffect(hasSinger) {
        if (!hasSinger || com.rm.acidulous.model.lyrics.Lexicon.dictionary != null) return@LaunchedEffect
        val loaded = runCatching {
            val bytes = Res.readBytes("files/dictionary.bin")
            withContext(Dispatchers.Default) { com.rm.acidulous.model.lyrics.Dictionary(bytes) }
        }.onFailure { Log.w("App", "dictionary: ${it.message}") }.getOrNull() ?: return@LaunchedEffect
        com.rm.acidulous.model.lyrics.Lexicon.dictionary = loaded
        EngineSync.sync(editor.song)
    }

    // Keep the screen on while the transport runs (if the setting says so),
    // so a take isn't lost to the screen locking.
    KeepScreenOn(playing && com.rm.acidulous.ui.UiPrefs.keepAwake)

    LaunchedEffect(Unit) {
        while (true) {
            peak = NativeEngine.readPeakLevel()
            playing = NativeEngine.isPlaying
            // The service follows the transport rather than the app's
            // lifetime, so there's no notification while the app sits idle.
            // `wasPlaying` still holds the last poll's value here (it's
            // updated further down), and the call is only made on a change,
            // since `startForegroundService` every 80 ms would be a binder
            // call every 80 ms.
            if (playing != wasPlaying) {
                // On Android: the playback service, and stopping for a call,
                // another app's music, or unplugged headphones.
                AppHost.current.transportChanged(playing) { NativeEngine.transportStop() }
            }
            // Before the position: a queued scene taken in between then shows as its scene, not as cancelled.
            val engineQueued = NativeEngine.queuedScene
            position = Position.unpack(NativeEngine.positionPacked)
            // The last song's end with nothing queued, as Settings > two songs says: only in a
            // set or after a change, in song mode, and not while a scene is looped by hand.
            val queue = AppState.queue
            val runOut = com.rm.acidulous.ui.UiPrefs.runOut
            val alone = queue.queued.let { it == null || (it.parked && queue.jumpScene < 0) } && queue.loading == null && queue.waitingName == null
            val live = runOut != com.rm.acidulous.ui.RunOut.AsSong && (queue.set != null || queue.openedId >= 0) &&
                !com.rm.acidulous.ui.UiPrefs.clipMode && !loopScene && alone
            if (live != EngineSync.endsOverride) {
                EngineSync.endsOverride = live
                NativeEngine.setLoopSong(song.loopSong && !live)
            }
            val atLast = live && playing && song.scenes.isNotEmpty() && position.scene == song.scenes.lastIndex
            // Loop last scene: on from the last scene, stopped or playing; a short one is queued from the scene before.
            val loopLast = if (live && runOut == com.rm.acidulous.ui.RunOut.LoopLast) {
                com.rm.acidulous.model.runOutLoop(song, position.scene, engineQueued, NativeEngine.stopAtEnd, runOutLoop)
                    .let { if (!playing && it.queue >= 0) com.rm.acidulous.model.RunOutLoop(false) else it }
            } else com.rm.acidulous.model.RunOutLoop(false)
            if (loopLast != runOutLoop) {
                val was = runOutLoop
                runOutLoop = loopLast
                // Queued before the loop goes on and cancelled after it goes off, so the scene before never loops.
                if (loopLast.queue >= 0 && was.queue < 0) NativeEngine.queuedScene = loopLast.queue
                NativeEngine.setLoopScene(loopScene || loopLast.loop)
                if (was.queue >= 0 && loopLast.queue < 0 && !loopLast.loop && NativeEngine.queuedScene == was.queue) NativeEngine.queuedScene = -1
            }
            // Hold: clip mode once the last scene's last pass is in its final beat, once until the
            // song leaves that scene, so going back to song mode sticks.
            if (!atLast) runOutHeld = false
            else if (runOut == com.rm.acidulous.ui.RunOut.Hold && !runOutHeld) {
                val last = song.scenes.last()
                val passTicks = (song.barsOf(last) * song.signatureOf(last).ticksPerBar).toLong()
                if (position.repeat >= last.repeat - 1 && position.tickInIteration >= passTicks - com.rm.acidulous.model.PPQN) {
                    runOutHeld = true
                    onClipMode(true)
                }
            }
            countInBeats = countInBeatsOf(NativeEngine.countInRemaining)
            elapsedSeconds = (NativeEngine.elapsedMs / 1000).toInt()
            bpm = NativeEngine.tempo
            // The engine disarms by itself at the end of a pass recorded once:
            // the take ends there as it would on the button.
            val armedNow = NativeEngine.recordArmed
            if (armed && !armedNow) onArm(false)
            armed = armedNow
            notesOn = NativeEngine.notesOn(0)
            notesOff = NativeEngine.notesOff(0)
            load = NativeEngine.loadAvg
            com.rm.acidulous.ui.UiPrefs.keepBufferFloor(NativeEngine.bufferFloor)
            // Peak-hold values, and reading clears them, so only this place
            // may read them. Held across polls rather than shown raw, since
            // at 80 ms a reading would flash past too fast to read.
            // Pressing play zeroes them, so two runs in one session (say the
            // same song at two quality settings) can be compared.
            if (playing && !wasPlaying) {
                worstUs = 0
                worstCpuUs = 0
                lateAt = NativeEngine.lateCallbacks
                stalledAt = NativeEngine.stalledCallbacks
                xrunsAt = NativeEngine.xRunCount
                NativeEngine.worstCallbackUs // reading clears the peak-hold
                NativeEngine.worstCallbackCpuUs
            }
            wasPlaying = playing
            worstUs = maxOf(worstUs, NativeEngine.worstCallbackUs)
            worstCpuUs = maxOf(worstCpuUs, NativeEngine.worstCallbackCpuUs)
            // Ours are cumulative and Oboe's belongs to the stream, so all
            // three are shown as the change since play was last pressed.
            lateCallbacks = NativeEngine.lateCallbacks - lateAt
            stalled = NativeEngine.stalledCallbacks - stalledAt
            xruns = NativeEngine.xRunCount - xrunsAt
            fade = NativeEngine.masterFade
            stopAtEnd = NativeEngine.stopAtEnd
            queuedScene = NativeEngine.queuedScene
            com.rm.acidulous.midi.MidiHub.readSync()
            com.rm.acidulous.engine.LinkHub.poll()
            // A launcher track that has just looped to the start of its
            // clip: what was recorded into it goes to the engine now, so a
            // loop hears its last pass on the next one. The arranger's
            // playhead is stale in clip mode and can't tell.
            var cycleWrapped = false
            if (com.rm.acidulous.ui.UiPrefs.clipMode) {
                NativeEngine.launchStates(launchPacked)
                val next = launchPacked.map { LaunchState.unpack(it) }
                // Around the clip, not the cycle: a cycle is the clip times
                // the scene's repeats, and a loop has to hear its last pass on
                // the next one, not two passes later.
                cycleWrapped = next.indices.any { i ->
                    val scene = song.scenes.getOrNull(next[i].scene)
                    val clip = scene?.let { song.tracks.getOrNull(i)?.clips?.get(it.id) }
                    val len = if (scene != null && clip != null) song.clipLengthTicks(scene.id, clip).toLong() else 0L
                    next[i].playing && next[i].scene == launchStates[i].scene && len > 0 &&
                        next[i].tickInCycle % len < launchStates[i].tickInCycle % len
                }
                launchStates = next
                looper.poll(song, launchStates, playing)
                if (AppState.queue.otherSong != null) {
                    NativeEngine.deckLaunchStates(1, otherPacked)
                    val other = otherPacked.map { LaunchState.unpack(it) }
                    if (other != otherLaunches) otherLaunches = other
                    AppState.queue.otherCopy?.let { q -> otherLooperNow.value?.poll(q.song, other, NativeEngine.deckIsPlaying(1)) }
                } else if (otherLaunches.any { it != LaunchState.idle }) {
                    otherLaunches = List(16) { LaunchState.idle }
                }
            } else {
                // Song mode reads no launcher, and the engine's go idle when it hands back to the
                // scenes. Cleared here too, so a song queued after a change doesn't show what clip mode left.
                if (launchStates.any { it != LaunchState.idle }) launchStates = List(16) { LaunchState.idle }
                if (otherLaunches.any { it != LaunchState.idle }) otherLaunches = List(16) { LaunchState.idle }
            }
            // Only when a level moved: a new array every poll would count as a
            // change and redraw every meter for nothing.
            // The queued song's tracks after the open one's, as app racks 16-31.
            val otherTracks = AppState.queue.otherCopy?.song?.tracks?.size ?: 0
            val levels = FloatArray(32) { i ->
                val n = if (i < 16) song.tracks.size else otherTracks
                if (i % 16 < n) NativeEngine.readRackPeak(i) else 0f
            }
            if (!levels.contentEquals(rackPeaks)) rackPeaks = levels
            // Whether it's struggling now, not whether it ever did. It's the
            // change since the last poll, held briefly so a single late
            // callback is visible and a burst reads as one steady state
            // rather than blinking.
            val lateNow = NativeEngine.lateCallbacks
            if (lateNow > lateSeen) strainUntil = System.currentTimeMillis() + 2500
            lateSeen = lateNow
            straining = playing && System.currentTimeMillis() < strainUntil

            // Choosing quality from two signals, not one.
            //
            // A worst block over budget isn't enough on its own: the block
            // may have been interrupted rather than slow, and lean quality
            // can't get the core back from the scheduler. So lean is only
            // chosen when uninterrupted blocks are over budget (the song
            // costs more than the device has), and full comes back when
            // they aren't.
            //
            // The hysteresis is wide on purpose. Switching the amp's
            // oversampling is audible, and a watcher changing its mind at the
            // edge of the budget would do it every few seconds. Over is 100%
            // of a block and back is 70%, and each has to hold for a while
            // before anything changes.
            if (com.rm.acidulous.ui.UiPrefs.autoQuality && playing) {
                // The decaying figure, not the peak-hold. `worstBlockUs` is
                // cleared by whoever reads it and the Settings window reads
                // it, so polling it here would leave that window empty.
                // `recentCallbackUs` decays instead, so it can have two
                // readers, and the callback is the span with the deadline
                // anyway.
                val budgetUs = NativeEngine.callbackBudgetUs.toFloat()
                // The average where peaks aren't measured: a browser.
                val recent = if (AppHost.current.timesAudioPrecisely) NativeEngine.recentCallbackUs.toFloat()
                             else NativeEngine.loadAvg / 100f * budgetUs
                val interrupted = NativeEngine.interruptedPercent
                if (budgetUs > 0f) {
                    val share = recent / budgetUs
                    val ours = interrupted < 25f // mostly our own cost, not the OS taking the core
                    val now = System.currentTimeMillis()
                    if (ours && share > 1.0f) {
                        if (leanSince == 0L) leanSince = now
                        fullSince = 0L
                        if (now - leanSince > 3000) com.rm.acidulous.ui.UiPrefs.applyAutoQuality(false)
                    } else if (share < 0.7f) {
                        if (fullSince == 0L) fullSince = now
                        leanSince = 0L
                        if (now - fullSince > 15000) com.rm.acidulous.ui.UiPrefs.applyAutoQuality(true)
                    }
                }
            } else if (!com.rm.acidulous.ui.UiPrefs.autoQuality) {
                // Switched off, or never on: what the user chose is what runs.
                com.rm.acidulous.ui.UiPrefs.applyAutoQuality(com.rm.acidulous.ui.UiPrefs.fullQuality)
                leanSince = 0L
                fullSince = 0L
            }
            // Worked out here, not in composition: before the engine opens a
            // stream the sample rate is 0, and dividing by it made the budget
            // huge so no track was ever marked.
            val rate = NativeEngine.sampleRate
            val blockBudgetUs = if (rate > 0) 1_000_000f * 64f / rate else 0f
            // Hysteresis, or it blinks: the cost decays continuously, so a
            // track near the line would cross it several times a second. It
            // takes a third of a block to light and has to fall under a
            // quarter to go out.
            // A track's cost is its worst blocks, which a browser can't time
            // (AppHost.timesAudioPrecisely), so there every track would light.
            // Assigned only when one changes, like the levels above: a new
            // array every poll rebuilt the whole song screen twelve times a
            // second.
            val hot = BooleanArray(16) { i ->
                if (blockBudgetUs <= 0f || i >= song.tracks.size || !AppHost.current.timesAudioPrecisely) {
                    false
                } else {
                    val share = NativeEngine.rackCostUs(i) / blockBudgetUs
                    if (rackHot[i]) share > 0.22f else share > 0.33f
                }
            }
            if (!hot.contentEquals(rackHot)) rackHot = hot
            if (armed || playing) {
                // Each track's clip and how far in, for a take that replaces.
                // App racks 16-31 are the other song's tracks.
                val heads = launchStates
                val otherHeads = otherLaunches
                val otherSong = AppState.queue.otherCopy?.song
                val inClips = com.rm.acidulous.ui.UiPrefs.clipMode
                val playhead: (Int) -> Pair<String, Long>? = { appRack ->
                    val onOther = appRack >= com.rm.acidulous.model.SongDeck.DECK_RACKS
                    val of = if (onOther) otherSong else song
                    val rack = appRack % com.rm.acidulous.model.SongDeck.DECK_RACKS
                    if (of == null) {
                        null
                    } else if (inClips) {
                        (if (onOther) otherHeads else heads).getOrNull(rack)?.takeIf { it.playing }
                            ?.let { st -> of.scenes.getOrNull(st.scene)?.id?.let { it to st.tickInCycle } }
                    } else {
                        val at = if (onOther) Position.unpack(NativeEngine.deckPosition(1)) else position
                        of.scenes.getOrNull(at.scene)?.id?.let { it to at.tickInIteration }
                    }
                }
                applyRecorded(recorder.poll(song, position, playing, sceneIdOf, cycleWrapped, playhead, AppState.queue.otherCopy?.song, otherSceneIdOf, AppState.queue.otherCopy?.id ?: -1L))
            }
            // A take is one pass of armed and playing. Stopping either ends it.
            if (!(armed && playing)) editor.endTake()
            if (!armed) AppState.queue.otherCopy?.editor?.endTake()
            delay(80)
        }
    }

    // Autosave: 5 s after the last edit, written off the UI thread. And at
    // once when the app goes to the background (Android may kill the process
    // from there) or quits on a desktop, after any save in flight.
    LaunchedEffect(song) {
        delay(5000)
        com.rm.acidulous.model.saveSessionLater(song)
    }
    val currentSong by rememberUpdatedState(song)
    // The queued song the same way, beside it.
    LaunchedEffect(Unit) {
        // The first value is from before the restore, and mustn't remove the file.
        androidx.compose.runtime.snapshotFlow { AppState.queue.session() to AppState.queue.questions() }.drop(1)
            .collectLatest { (queuedNow, questions) ->
                delay(5000)
                val number = SongStore.nextQueuedSave()
                withContext(Dispatchers.IO) { SongStore.saveQueued(queuedNow, questions, number) }
            }
    }
    // Set recordings cut short by a killed app get their header put right.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { com.rm.acidulous.ui.SetRecorder.repairAll() }
    }
    // The set being played: its list and place, written a moment after each change.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { AppState.queue.setSession() }.drop(1)
            .collectLatest { s ->
                delay(1000)
                withContext(Dispatchers.IO) { runCatching { com.rm.acidulous.model.SetStore.saveSession(s) } }
            }
    }
    // The set's mix the same way.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { AppState.queue.mixSession() }.drop(1)
            .collectLatest { m ->
                delay(1000)
                withContext(Dispatchers.IO) { runCatching { SongStore.saveMix(m) } }
            }
    }
    // A set queues its next song each time one opens.
    LaunchedEffect(AppState.queue.setWantsNext) {
        if (AppState.queue.setWantsNext) AppState.queue.queueSetNext()
    }
    OnBackground {
        com.rm.acidulous.model.saveSessionNow(currentSong)
        SongStore.saveQueued(AppState.queue.session(), AppState.queue.questions(), SongStore.nextQueuedSave())
        runCatching { com.rm.acidulous.model.SetStore.saveSession(AppState.queue.setSession()) }
        runCatching { SongStore.saveMix(AppState.queue.mixSession()) }
    }

    // Load and xruns come first, after the stream's own description, since
    // this line is cut off on a phone and it's the only place they're shown.
    // `worst` is the number a dropout is about: the longest a single callback
    // took, against the time it had. `load` next to it is a smoothed average,
    // useful for "is it working hard" but not for "why did it click", since a
    // block over budget decays out of it in 27 ms and this line is redrawn
    // every 80.
    // Read when the readout draws, not here: these change every poll, and
    // read here they rebuilt the whole app, and the editor with it, every
    // 80 ms.
    val diagnostics = {
        val budgetUs = NativeEngine.callbackBudgetUs.coerceAtLeast(1)
        // In a browser the peaks aren't measured (see
        // AppHost.timesAudioPrecisely), so the line shows the load and what's
        // playing.
        val timings = if (AppHost.current.timesAudioPrecisely) {
            " · worst %.1f/%.1fms cpu %.1f · late %d stall %d · xruns %d".format(
                worstUs / 1000f, budgetUs / 1000f, worstCpuUs / 1000f, lateCallbacks, stalled, xruns,
            )
        } else {
            ""
        }
        ("%s · load %.0f%%%s · peak %.3f · fade %.2f · on %d off %d%s").format(
            status, load, timings, peak, fade, notesOn, notesOff,
            // Only while Link is on: how many machines are sharing this tempo.
            if (com.rm.acidulous.engine.LinkHub.enabled) {
                " · link %d".format(com.rm.acidulous.engine.LinkHub.peers)
            } else {
                ""
            },
        ) }

    if (exportAsk) {
        com.rm.acidulous.ui.ExportOptionsDialog(
            sceneName = song.scenes.getOrNull(position.scene)?.name.orEmpty(),
            // No switch where engine lines can't be recorded (the browser).
            frozenBytes = remember(song) {
                if (!com.rm.acidulous.util.canRecordEngineLines) 0L
                else com.rm.acidulous.model.SongBundle.frozenBytes(song, EngineAssets.freezeRoot())
            },
            onDismiss = { exportAsk = false },
            onShare = { exportAsk = false; shareSong() },
        ) { options ->
            exportAsk = false
            exportWanted = options
            val base = safeName(exportFrom?.editor?.song?.name ?: song.name)
            if (options.manyFiles) {
                folderPicker()
            } else {
                filePicker(base + options.format.extension, options.format.mime)
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        com.rm.acidulous.ui.LocalSongMappings provides song.mappings,
        com.rm.acidulous.ui.LocalRoomChanged provides { old, new -> editor.editSong { it.withImpulseChanged(old, new) } },
    ) {
    // The machine panel's patches, imports and windows, for the editor and the
    // second screen. Built once; the pickers are read as they are now.
    // A picker asked for by the second screen is its own, so the system's
    // window opens on that display.
    val topSample by rememberUpdatedState(samplePicker)
    val topKit by rememberUpdatedState(kitPicker)
    val topSoundFont by rememberUpdatedState(soundFontPicker)
    val topZones by rememberUpdatedState(zoneSamplePicker)
    val pickSample: (Array<String>) -> Unit = { t -> AppState.bottomPickers?.takeIf { AppState.fromBottom }?.sample?.invoke(t) ?: topSample(t) }
    val pickKit: (Array<String>) -> Unit = { t -> AppState.bottomPickers?.takeIf { AppState.fromBottom }?.kit?.invoke(t) ?: topKit(t) }
    val pickSoundFont: (Array<String>) -> Unit = { t -> AppState.bottomPickers?.takeIf { AppState.fromBottom }?.soundFont?.invoke(t) ?: topSoundFont(t) }
    val pickZoneSamples: (Array<String>) -> Unit = { t -> AppState.bottomPickers?.takeIf { AppState.fromBottom }?.zones?.invoke(t) ?: topZones(t) }
    val pickerResults = PickerResults(onSampleDoc, onKitDocs, onSoundFontDoc, onZoneDocs)
    androidx.compose.runtime.SideEffect { AppState.pickerResults = pickerResults }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { AppState.pickerResults = null } }
    // The actions name app racks (see PanelActions): a track of the open song or the queued one.
    fun trackOf(rack: Int): com.rm.acidulous.model.Track? = songAndTrack(rack)?.second
    fun atRack(rack: Int): TrackAt? = AppState.songTrackOf(rack)?.let { (deck, track) -> TrackAt(deck, track) }
    val panelActions = remember {
        com.rm.acidulous.ui.PanelActions(
            patchNames = { rack -> trackOf(rack)?.let { PatchStore.list(it.machine.type) }.orEmpty() },
            // Save the settings, not only the knobs: a Nexus patch without its
            // graph, a Mosaic without its zones or a Formulate without its
            // formula would come back wrong.
            savePatch = { rack, name, low, high, effects ->
                trackOf(rack)?.let { t ->
                    val m = t.machine
                    val patch = Patch(m.type, name, m.params, m.settings, low, high)
                    PatchStore.save(if (effects) com.rm.acidulous.model.PatchChain.withEffectsOf(patch, t) else patch)
                }
            },
            loadPatch = { rack, name -> trackOf(rack)?.let { PatchStore.load(it.machine.type, name) } },
            factoryPatches = { rack -> trackOf(rack)?.let { PatchStore.factory(it.machine.type) }.orEmpty() },
            userPatchNames = { rack -> trackOf(rack)?.let { PatchStore.userList(it.machine.type) }.orEmpty() },
            deletePatch = { rack, name -> trackOf(rack)?.let { PatchStore.delete(it.machine.type, name) } },
            importSample = { rack, pad ->
                atRack(rack)?.let { at ->
                    importTarget = at to "p%02d_sample".format(pad)
                    pickSample(AUDIO_TYPES)
                }
            },
            importKit = { rack, pad ->
                atRack(rack)?.let { at ->
                    kitTarget = at to pad
                    pickKit(AUDIO_TYPES)
                }
            },
            // One file for all thirteen pads. The slice points are worked
            // out afterwards in the panel.
            importSlice = { rack ->
                atRack(rack)?.let { at ->
                    importTarget = at to "slice_sample"
                    pickSample(AUDIO_TYPES)
                }
            },
            openSample = { rack, pad -> sampleEditAt = Triple(rack, pad, AppState.fromBottom) },
            importOneSample = { rack ->
                atRack(rack)?.let { at ->
                    importTarget = at to "sample"
                    pickSample(AUDIO_TYPES)
                }
            },
            importSoundFont = { rack -> atRack(rack)?.let { at -> mapTarget = at; mapBottom = AppState.fromBottom; pickSoundFont(arrayOf("*/*")) } },
            pickPreset = { rack ->
                val bottom = AppState.fromBottom
                val rel = trackOf(rack)?.machine?.settings?.get("sf2")
                if (rel != null) {
                    mapBusy = true
                    scope.launch {
                        val path = File(EngineAssets.userRoot(), rel).absolutePath
                        val presets = withContext(Dispatchers.IO) { NativeEngine.soundFontPresets(path) }
                        mapBusy = false
                        if (presets.isNotEmpty()) presetChoice = PresetChoice(rack, presets, bottom)
                    }
                }
            },
            importZoneSamples = { rack -> atRack(rack)?.let { at -> mapTarget = at; mapBottom = AppState.fromBottom; pickZoneSamples(AUDIO_TYPES) } },
            openPatch = { rack, sceneId ->
                if (AppState.fromBottom) AppState.patchEdit.value = rack to sceneId
                else atRack(rack)?.let { at -> screen = Screen.Patch(at.track, sceneId, at.deck.song) }
            },
        )
    }
    val onClickNow: (Boolean) -> Unit = { on -> clickOn = on; EngineSync.setMetronome(on, com.rm.acidulous.ui.UiPrefs.clickVolume, com.rm.acidulous.ui.UiPrefs.clickVoice, com.rm.acidulous.ui.UiPrefs.clickDivision, com.rm.acidulous.ui.UiPrefs.clickWhen) }
    // Lent to the second screen while this is composed.
    // One for both screens, so a pad held on one shows on the other. A stop releases everything.
    val performState = remember { com.rm.acidulous.ui.PerformState() }
    LaunchedEffect(playing) { if (!playing) performState.forgetHeld() }
    val hooks = remember {
        TopHooks({ rackPeaks }, { peak }, { clickOn }, onClickNow, panelActions, performState, { playing }, { position.scene }, { launchStates }, { otherLaunches })
    }
    androidx.compose.runtime.DisposableEffect(hooks) {
        AppState.hooks.value = hooks
        onDispose { if (AppState.hooks.value === hooks) AppState.hooks.value = null }
    }

    /**
     * The system back button goes back a screen, and only leaves the app from
     * the top.
     *
     * Windows aren't handled here: a Compose Dialog is its own window and
     * handles back itself, which is also why the conversion window (whose
     * dismiss does nothing) can't be closed during the work it reports.
     */
    SystemBack(enabled = screen !is Screen.Main) {
        screen = when (val s = screen) {
            // The graph belongs to a machine, so back goes to the machine
            // rather than all the way out, like its own arrow does.
            is Screen.Patch -> Screen.Edit(s.track, s.sceneId, s.song)
            else -> Screen.Main
        }
    }

    // The song screen stays built under the others, so going back to it is
    // quick. See KeepBuilt.
    androidx.compose.foundation.layout.Column(modifier) {
    androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth()) {
    // Hidden, it's given what it last showed, so playing and editing don't
    // rebuild it behind the editor twelve times a second. The callbacks read
    // the song and transport when they run rather than holding them, for the
    // same reason.
    val hidden = screen !is Screen.Main
    // What the main screen last saw, kept while it's hidden behind the editor.
    val heldPosition = remember { arrayOf(position) }
    val heldLaunches = remember { arrayOf(launchStates) }
    val heldOther = remember { arrayOf(otherLaunches) }
    val playingNow by rememberUpdatedState(playing)
    com.rm.acidulous.ui.KeepBuilt(!hidden) {
        MainScreen(
            song = heldWhile(hidden, song), editor = editor,
            // Read inside the screen, where it's shown: see MainScreen.
            position = { if (hidden) heldPosition[0] else position.also { heldPosition[0] = it } },
            playing = heldWhile(hidden, playing), armed = heldWhile(hidden, armed),
            performTrack = heldWhile(hidden, midiTrack),
            performState = performState,
            looper = looper,
            otherLooper = otherLooper,
            countInBeats = heldWhile(hidden, countInBeats),
            elapsedSeconds = { elapsedSeconds },
            clipMode = heldWhile(hidden, com.rm.acidulous.ui.UiPrefs.clipMode),
            launchStates = { if (hidden) heldLaunches[0] else launchStates.also { heldLaunches[0] = it } },
            otherLaunches = { if (hidden) heldOther[0] else otherLaunches.also { heldOther[0] = it } },
            onClipMode = onClipMode,
            loopScene = heldWhile(hidden, loopScene), stopAtEnd = heldWhile(hidden, stopAtEnd),
            queuedScene = heldWhile(hidden, queuedScene),
            bpm = heldWhile(hidden, bpm), diagnostics = if (hidden) { { "" } } else diagnostics,
            rackPeaks = if (hidden) { { FloatArray(16) } } else { { rackPeaks } },
            masterPeak = if (hidden) { { 0f } } else { { peak } }, clickOn = heldWhile(hidden, clickOn),
            straining = heldWhile(hidden, straining), rackHot = heldWhile(hidden, rackHot),
            onClick = { on -> clickOn = on; EngineSync.setMetronome(on, com.rm.acidulous.ui.UiPrefs.clickVolume, com.rm.acidulous.ui.UiPrefs.clickVoice, com.rm.acidulous.ui.UiPrefs.clickDivision, com.rm.acidulous.ui.UiPrefs.clickWhen) },
            onArm = onArm, onLoopScene = onLoopScene,
            onOpenClip = { track, sceneId, inSong -> screen = Screen.Edit(track, sceneId, inSong) },
            onSave = { SongStore.save(currentSong); editor.markSaved(currentSong); Log.i(TAG, "saved ${currentSong.name}") },
            onRename = { name ->
                val old = editor.song.name
                val renamed = SongStore.rename(editor.song, old, name)
                editor.rename(renamed.name)
                editor.markSaved(renamed)
                com.rm.acidulous.model.SetStore.renameSong(old, renamed.name)
                AppState.queue.songRenamed(old, renamed.name)
                Log.i(TAG, "renamed to $name")
            },
            onSaveAs = { name ->
                // The copy gets its own renders, so thawing one song can't silence the other.
                if (saveJob[0]?.isActive != true) saveJob[0] = scope.launch {
                    // A freeze running is let finish, and none can start until this is done.
                    freezeJob[0]?.join()
                    freezeStatus = AppStrings.getString(Res.string.app_saving)
                    try {
                        val generation = songGeneration[0]
                        val plan = com.rm.acidulous.model.Freeze.copyPlan(editor.song)
                        val root = EngineAssets.freezeRoot()
                        val failed = withContext(Dispatchers.IO) {
                            plan.files.filter { (from, to) ->
                                runCatching { File(root, from).copyTo(File(root, to), overwrite = true) }.isFailure
                            }.values.toSet()
                        }
                        if (songGeneration[0] != generation) {
                            // Can't happen while swaps wait for this, but never apply the copy to another song.
                            withContext(Dispatchers.IO) { plan.files.values.forEach { File(root, it).delete() } }
                            Log.w(TAG, "save as $name dropped: the song changed")
                            return@launch
                        }
                        // Applied to the song as it is now, so edits made during the copy stay.
                        val renamed = com.rm.acidulous.model.Freeze.applied(editor.song, plan, failed).copy(name = name)
                        songGeneration[0]++
                        editor.replace(renamed)
                        carryTrackIds(plan.ids)
                        SongStore.save(renamed)
                        editor.markSaved(renamed)
                        Log.i(TAG, "saved as $name")
                    } finally {
                        freezeStatus = null
                    }
                }
            },
            onNew = { name ->
                val fresh = com.rm.acidulous.ui.UiPrefs.newSong(name)
                swapSong(fresh)
                SongStore.save(fresh)
            },
            // The same swap, for the same reason as a new song: otherwise the
            // transport would carry on into the loaded song at whatever scenes
            // are at those indices, with the old song's tails ringing.
            onLoad = { name ->
                runCatching { SongStore.load(name) }
                    .onSuccess { swapSong(it) }
                    .onFailure { Log.w(TAG, "load failed", it) }
                    .isSuccess
            },
            onDelete = { name -> SongStore.delete(name); Log.i(TAG, "deleted $name") },
            songNames = { SongStore.list() },
            // The render runs offline, so it doesn't need the transport; it's stopped so the song isn't playing under the window.
            onExport = {
                exportFrom = AppState.queue.focusedDeck
                if (playingNow && !AppState.queue.focusedDeck.queued) NativeEngine.transportStop()
                exportAsk = true
            },
            onImport = { importPicker(arrayOf("*/*")) },
            onShareExport = { done -> AppHost.current.share(done.uris.filterIsInstance<Doc>(), done.mime, done.fileName) },
            exportState = heldWhile(hidden, exportState),
            onExportCancel = { NativeEngine.cancelRender() },
            onExportDismiss = { exportState = null },
            onFreeze = onFreeze,
            onThaw = onThaw,
            freezeStatus = heldWhile(hidden, freezeStatus),
        )
    }
    // Going back, the editor is hidden at once and taken down a frame later,
    // so the song screen shows without waiting for it.
    var leaving by remember { mutableStateOf<Screen?>(null) }
    LaunchedEffect(screen) {
        if (screen is Screen.Main) { withFrameNanos { }; leaving = null } else leaving = screen
    }
    val away = if (screen !is Screen.Main) screen else leaving
    if (away != null) com.rm.acidulous.ui.KeepBuilt(screen !is Screen.Main) {
    when (val s = away) {
        Screen.Main, null -> Unit
        // The track's song: the open one, or the queued one opened from its block.
        is Screen.Edit -> {
            val deck = AppState.queue.deckOf(s.song)
            val deckEditor = deck.editor
            val deckSong = deck.shownSong()
            if (deckEditor != null && deckSong != null && s.track in deckSong.tracks.indices) {
                androidx.compose.runtime.CompositionLocalProvider(com.rm.acidulous.ui.LocalSongDeck provides deck) {
                    EditScreen(
                        song = deckSong, editor = deckEditor, trackIndex = s.track, sceneId = s.sceneId,
                        position = { position }, playing = playing, armed = armed, onArm = onArm,
                        rackPeaks = { rackPeaks }, masterPeak = { peak }, clickOn = clickOn, onClick = { on -> clickOn = on; EngineSync.setMetronome(on, com.rm.acidulous.ui.UiPrefs.clickVolume, com.rm.acidulous.ui.UiPrefs.clickVoice, com.rm.acidulous.ui.UiPrefs.clickDivision, com.rm.acidulous.ui.UiPrefs.clickWhen) },
                        onBack = { screen = Screen.Main },
                        onTrack = { t -> screen = Screen.Edit(t, s.sceneId, s.song) },
                        onOpenClip = { t, sceneId -> screen = Screen.Edit(t, sceneId, s.song) },
                        actions = panelActions,
                    )
                }
            }
        }
        is Screen.Patch -> {
            val deck = AppState.queue.deckOf(s.song)
            val deckEditor = deck.editor
            val deckSong = deck.shownSong()
            if (deckEditor != null && deckSong != null && s.track in deckSong.tracks.indices) {
                androidx.compose.runtime.CompositionLocalProvider(com.rm.acidulous.ui.LocalSongDeck provides deck) {
                    com.rm.acidulous.ui.PatchScreen(
                        track = deckSong.tracks[s.track],
                        trackIndex = s.track,
                        editor = deckEditor,
                        onBack = { screen = Screen.Edit(s.track, s.sceneId, s.song) },
                    )
                }
            }
        }
    }
    }
    }
    com.rm.acidulous.ui.MappingNotice()
    com.rm.acidulous.ui.HintHost()
    }
    }

    // Choosing which SoundFont preset to play. Shown over either screen,
    // because the import starts from the Edit screen but the listing
    // finishes on a worker.
    presetChoice?.takeIf { !it.bottom || !bottomUp }?.let { com.rm.acidulous.ui.PresetChoiceWindow(it) { presetChoice = null } }

    // The page the sound window opens on, from Settings.
    var soundPage by remember { mutableStateOf(com.rm.acidulous.ui.RecorderPage.Library) }
    // Settings, Sound and About, from the song screen's menu or a Mac's app menu, over
    // whatever screen is showing. Not shown by the song screen, which is kept
    // hidden under the others, and a window it opens then gets none of its keys.
    when (Incoming.window) {
        AppWindow.Settings -> com.rm.acidulous.ui.SettingsDialog(
            song.tracks.map { it.name },
            onSound = { page -> soundPage = page; Incoming.window = AppWindow.Sound },
        ) { Incoming.window = null }
        AppWindow.About -> com.rm.acidulous.ui.AboutDialog(onDismiss = { Incoming.window = null })
        // From Settings, so closing it goes back there. No machine is waiting for a file.
        AppWindow.Sound -> com.rm.acidulous.ui.RecorderDialog(
            editor = editor,
            onDismiss = { Incoming.window = AppWindow.Settings },
            startOn = soundPage,
            inUse = song.samplesInUse(),
        )
        null -> Unit
    }
}

/**
 * A control was waiting to be learned and this is what arrived, so bind them.
 *
 * The target is the string mapping mode left there: `"rack:unit:name"` for
 * a parameter or `"action:Panic"` for a button. Learned mappings are saved
 * to the device, not the song, since a controller usually gets set up once.
 * A song can still carry its own and they take priority, though nothing in
 * the UI writes those yet.
 */
private fun learnMapping(target: String, cc: Int?, note: Int?) {
    val prefs = com.rm.acidulous.ui.UiPrefs
    val parts = target.split(":")
    val mapping = when {
        parts.size == 2 && parts[0] == "action" ->
            com.rm.acidulous.model.Mapping(cc = cc, note = note, action = parts[1])
        parts.size == 3 -> com.rm.acidulous.model.Mapping(
            cc = cc, note = note, unit = parts[1], name = parts[2],
            rack = if (parts[1] == com.rm.acidulous.model.Mappings.SET_UNIT) null else parts[0].toIntOrNull(),
        )
        else -> return
    }
    prefs.chooseMappings(com.rm.acidulous.model.Mappings.set(prefs.mappings, mapping))
    prefs.chooseMapWaiting(null)
}

/**
 * Something mapped arrived, so do what it says.
 *
 * A parameter takes the value. An action only fires on the press, so holding
 * a footswitch doesn't fire it twice and releasing it doesn't fire it at
 * all. A note on a two-step parameter toggles it, like a pad on a switch
 * should. On anything else it sets the value from its velocity.
 */
private fun fireMapping(
    m: com.rm.acidulous.model.Mapping,
    value: Int,
    fromNote: Boolean,
    routedRack: Int,
) {
    val unit = m.unit ?: return
    val name = m.name ?: return
    // The set's controls aren't any song's.
    if (unit == com.rm.acidulous.model.Mappings.SET_UNIT) {
        if (name == com.rm.acidulous.model.Mappings.CROSSFADER) AppState.queue.controlCrossfader(value / 127f)
        return
    }
    // A mapping's own track is the open song's. Otherwise the app rack the
    // MIDI routing chose, then the played track, which may be the queued song's.
    val (deck, trackIndex) = when {
        m.rack != null && unit != "master" -> AppState.queue.openDeck to m.rack
        else -> AppState.songTrackOf(routedRack) ?: AppState.songTrackOf(AppState.playedRack()) ?: return
    }
    val editor = deck.editor ?: return
    // The master is the song's, at its first rack.
    val rack = if (unit == "master") 0 else trackIndex
    val track = editor.song.tracks.getOrNull(rack)
    if (unit != "master" && track == null) return
    val switch = com.rm.acidulous.model.mappedIsSwitch(track, unit, name)
    val current = if (unit == "master") {
        com.rm.acidulous.model.currentMaster(editor.song.master, name)
    } else {
        com.rm.acidulous.model.currentMapped(track!!, unit, name)
    }
    val v01 = when {
        fromNote && switch -> if (current >= 0.5f) 0f else 1f
        else -> value / 127f
    }
    editor.applyMapped(rack, unit, name, v01, appRack = if (unit == "master") deck.base else deck.rack(rack))
}


private fun countInBeatsOf(ticks: Long): Int =
    if (ticks <= 0) 0 else ((ticks + com.rm.acidulous.model.PPQN - 1) / com.rm.acidulous.model.PPQN).toInt()

/**
 * [value] while [hidden] is false, and what it was when it last was while it's
 * true. For a screen kept behind another (see KeepBuilt): an argument that
 * doesn't change doesn't rebuild it.
 */
@Composable
private fun <T> heldWhile(hidden: Boolean, value: T): T {
    val held = remember { arrayOf<Any?>(value) }
    if (!hidden) held[0] = value
    @Suppress("UNCHECKED_CAST")
    return held[0] as T
}
