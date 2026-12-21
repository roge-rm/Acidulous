package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import com.rm.acidulous.util.System

import com.rm.acidulous.util.format

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.engine.LaunchState
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.engine.Position
import com.rm.acidulous.model.Action
import com.rm.acidulous.model.ClipClipboard
import com.rm.acidulous.model.PPQN
import com.rm.acidulous.model.durationSeconds
import com.rm.acidulous.model.secondsAt
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongStore
import com.rm.acidulous.model.clipLengthTicks
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.addScene
import androidx.compose.ui.text.withStyle
import com.rm.acidulous.model.Freeze
import com.rm.acidulous.model.audioLaneCount
import com.rm.acidulous.model.followsTempo
import com.rm.acidulous.model.takeTempoDiffers
import com.rm.acidulous.model.cleared
import com.rm.acidulous.model.addTrack
import com.rm.acidulous.ui.UiPrefs.withDefaultScale
import com.rm.acidulous.model.changeMachine
import com.rm.acidulous.model.deleteScene
import com.rm.acidulous.model.deleteTrack
import com.rm.acidulous.model.modsKeyedFrom
import com.rm.acidulous.model.duplicateScene
import com.rm.acidulous.model.duplicateTrack
import com.rm.acidulous.model.emptyClipFor
import com.rm.acidulous.model.moveScene
import com.rm.acidulous.model.renameTrack
import com.rm.acidulous.model.updateScene
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.res.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * The main screen: the song grid (scene columns x track rows, each cell a clip)
 * with the transport below and the mixer as a slide-up panel.
 *
 * Gestures: tap a scene chip to audition it (that scene loops), long-press for
 * its menu. Tap a cell to edit the clip, long-press for its settings. Tap a
 * track header for its menu.
 */
@Composable
fun MainScreen(
    song: Song,
    editor: SongEditor,
    /** Read where it's shown: the screen itself recomposes only when the scene or repeat changes. */
    position: () -> Position,
    countInBeats: Int = 0,
    /** Whole seconds played since play, held after a stop. */
    elapsedSeconds: () -> Int = { 0 },
    playing: Boolean,
    armed: Boolean,
    loopScene: Boolean,
    stopAtEnd: Boolean,
    queuedScene: Int,
    /** Clip mode: the grid as a launcher, one state per track. */
    clipMode: Boolean,
    /** Read like [position]: each track's launch, its tick changing every poll. */
    launchStates: () -> List<LaunchState>,
    /** The same for the song on the other deck, shown beside the open one in clip mode. */
    otherLaunches: () -> List<LaunchState> = { emptyList() },
    onClipMode: (Boolean) -> Unit,
    bpm: Float,
    /** Read by the readout itself, so the numbers changing redraw it and nothing else. */
    diagnostics: () -> String,
    rackPeaks: () -> FloatArray,
    /**
     * Whether the engine is missing its deadline right now, and what each track
     * costs as a fraction of one block's budget.
     *
     * A track is only marked when the engine is in trouble and that track is a
     * big part of why, so on a phone that copes nothing is ever marked. It
     * never interrupts: no dialog, no sound, no stopping.
     */
    straining: Boolean = false,
    rackHot: BooleanArray = BooleanArray(16),
    /** The track a performance on the perform page records into, the last one opened. */
    performTrack: Int = 0,
    /** What the perform pages hold, shared with the second screen's. App forgets it on a stop. */
    performState: PerformState = remember { PerformState() },
    /** Empty launcher cells record into themselves, see Looper. */
    looper: Looper? = null,
    /** The same for the queued song's block. */
    otherLooper: Looper? = null,
    masterPeak: () -> Float,
    clickOn: Boolean,
    onClick: (Boolean) -> Unit,
    onArm: (Boolean) -> Unit,
    onLoopScene: (Boolean) -> Unit,
    /** [song] is the SongDeck.song the clip is in: the open song's or the queued one's. */
    onOpenClip: (track: Int, sceneId: String, song: Long) -> Unit,
    onSave: () -> Unit,
    /** Renames the song and its file. */
    onRename: (String) -> Unit,
    onSaveAs: (String) -> Unit,
    onNew: (String) -> Unit,
    /** Opens song [String]; false if it couldn't be read. */
    onLoad: (String) -> Boolean,
    onDelete: (String) -> Unit,
    songNames: () -> List<String>,
    onExport: () -> Unit,
    /** A file from outside: a MIDI file, a song bundle, or a sound. */
    onImport: () -> Unit = {},
    onShareExport: (ExportState.Done) -> Unit = {},
    exportState: ExportState?,
    onExportCancel: () -> Unit,
    onExportDismiss: () -> Unit,
    /** Render these clips to audio, or discard the renders. */
    onFreeze: (com.rm.acidulous.model.SongDeck, List<Freeze.Target>) -> Unit,
    onThaw: (com.rm.acidulous.model.SongDeck, List<Freeze.Target>) -> Unit,
    /** What freezing is doing now, or null when it isn't. */
    freezeStatus: String?,
    modifier: Modifier = Modifier,
) {
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    // Windows opened from the deck B tab's grid, which come up on the second screen.
    var bottomDialog by remember { mutableStateOf<Dialog?>(null) }
    // How many mods the last track delete left without a key, and which
    // delete it was, so a second one restarts the timer.
    var lostKeys by remember { mutableStateOf(0 to 0) }
    // A line under the header for a moment: "Saved", or what was just removed with an undo for it.
    var note by remember { mutableStateOf<Note?>(null) }
    // Where the header ends, in the screen's own pixels: where the floating messages sit.
    var noticeY by remember { mutableIntStateOf(0) }
    LaunchedEffect(note) {
        val n = note ?: return@LaunchedEffect
        kotlinx.coroutines.delay(n.ms)
        note = null
    }
    val savedWord = stringResource(Res.string.main_saved)
    val deletedTrack = stringResource(Res.string.main_track_deleted)
    val deletedScene = stringResource(Res.string.main_scene_deleted)
    val clearedClip = stringResource(Res.string.main_clip_cleared)
    val untitled = stringResource(Res.string.main_untitled)
    val queue = com.rm.acidulous.AppState.queue
    val queueScope = androidx.compose.runtime.rememberCoroutineScope()
    /**
     * Reads song [name] in the background and queues it on the other deck,
     * replacing any queued. While a set plays, asks first whether it takes
     * the place of the set's next song.
     */
    fun queueSong(name: String) {
        if (queue.setNext != null) {
            dialog = Dialog.HandQueue(name)
            return
        }
        queueScope.launch {
            queue.queue(name).onFailure { note = Note(AppStrings.getString(Res.string.queue_failed, name), null) }
        }
    }
    /** [queueSong] once asked: [skip] skips the set's next song, else the set plays it after this one. */
    fun queueByHand(name: String, skip: Boolean) {
        queueScope.launch {
            queue.queueByHand(name, skip).onFailure { note = Note(AppStrings.getString(Res.string.queue_failed, name), null) }
        }
    }
    // The song on the other deck sits beside the open one, in song and clip
    // mode alike. The block touched last has the focus: undo, save, rename
    // and the settings windows act on its song.
    val other = queue.otherSong
    val otherEditor = queue.otherCopy?.editor
    val focusOther = other != null && otherEditor != null && queue.focusQueued
    // The place a song just left, shown as a band to queue the next song
    // into for a few bars, or until one is, then closed. Set as the
    // second song goes, in the same frame. Shared with the second screen's deck B tab.
    var vacant by com.rm.acidulous.AppState.vacantSlot
    var hadTwo by remember { mutableStateOf(other != null) }
    if (hadTwo != (other != null)) {
        hadTwo = other != null
        vacant = if (other != null) -1 else queue.slotOf(queue.freeDeck)
    }
    DisposableEffect(Unit) {
        onDispose { com.rm.acidulous.AppState.deckB.value = null; com.rm.acidulous.AppState.vacantSlot.intValue = -1 }
    }
    // The second screen is on its deck B tab: the second place's song, or its band, is down there,
    // and this grid shows the first place's song alone, as with one song loaded.
    val bottomB = com.rm.acidulous.AppState.secondScreenShown.value && UiPrefs.secondScreen && UiPrefs.secondPageHome == 5 &&
        (other != null || vacant == 1)
    val gridOther = if (bottomB) null else other
    // A window open on the deck B tab when the tab goes moves up here, unless its song went
    // with it, so it's never left waiting to come back on the bottom later.
    LaunchedEffect(bottomB) {
        if (bottomB) return@LaunchedEffect
        val d = bottomDialog ?: return@LaunchedEffect
        bottomDialog = null
        val gone = (d as? Dialog.OfSong)?.other == true && queue.otherCopy == null
        if (!gone && dialog == null) dialog = d
    }
    // A window on song B, top or bottom, closes when the song goes or another takes its place,
    // so it doesn't open on the next one queued. One opened on a dropped song playing out closes at once.
    val queuedNow = queue.otherCopy
    fun closeOtherWindows() {
        if ((bottomDialog as? Dialog.OfSong)?.other == true) bottomDialog = null
        if ((dialog as? Dialog.OfSong)?.other == true) dialog = null
    }
    LaunchedEffect(queuedNow) { closeOtherWindows() }
    LaunchedEffect(dialog, bottomDialog) { if (queue.otherCopy == null) closeOtherWindows() }
    val fEditor = if (focusOther) otherEditor!! else editor
    val fSong = if (focusOther) other!! else song
    // The header, readout, save, rename and undo up top: the focused song's, or with deck B
    // on the bottom always place A's, whichever song was touched last. A dropped song playing
    // out in place A has nothing to save, rename or undo, so those are off.
    val aIsOther = bottomB && other != null && queue.slotOf(queue.playingDeck) != 0
    val hOther = if (bottomB && other != null) aIsOther && otherEditor != null else focusOther
    val hEditor = if (hOther) otherEditor!! else editor
    val hSong = if (aIsOther) other!! else if (bottomB) song else fSong
    val hEditable = !aIsOther || otherEditor != null
    // Place B's editor with deck B on the bottom, for the undo on its band there. Null
    // when it's a dropped song playing out, which has nothing to undo.
    val bEditor = if (!bottomB || other == null) null else if (aIsOther) editor else otherEditor
    // The undo keys act on the song of the screen touched last.
    val kEditor = if (bEditor != null && KeyHub.onSecond) bEditor else if (hEditable) hEditor else null
    /** The open song's deck is playing. [playing] is the set's, which the other song alone makes true. */
    fun openPlaying(): Boolean = playing && (other == null || NativeEngine.deckIsPlaying(0))
    /** Runs [then] now, or after asking whether to save first when the song has changes. */
    fun afterSaving(then: () -> Unit) {
        if (editor.dirty) dialog = Dialog.SaveFirst(then) else then()
    }
    /** Runs [then] now, or after asking when [name] is already a saved song other than the open one. */
    fun unlessTaken(name: String, then: () -> Unit) {
        if (name != hEditor.song.name && SongStore.exists(name)) dialog = Dialog.Replace(name, then) else then()
    }
    /** Saves the focused song, or place A's with deck B on the bottom. */
    fun saveFocused() {
        if (!hEditable) return
        if (hOther) queue.saveQueued() else onSave()
        note = Note(savedWord, null, 2000L)
    }
    LaunchedEffect(lostKeys) {
        if (lostKeys.first > 0) {
            kotlinx.coroutines.delay(NOTICE_MS)
            lostKeys = 0 to lostKeys.second
        }
    }
    if (freezeStatus != null) {
        // Modal because the audio stream is down while a render runs.
        PlainDialog(title = stringResource(Res.string.main_freezing), onDismiss = {}, dismissLabel = "") {
            Readout(freezeStatus)
        }
    }
    var fileMenu by remember { mutableStateOf(false) }
    // The other song's menu, on the divider or band (top) and on song B's header (bottom). Kept
    // here so it stays open when the screen turns and the divider becomes a band or back.
    val deckMenu = remember { mutableStateOf(false) }
    val deckBMenu = remember { mutableStateOf(false) }
    // Nothing queued, nothing to show it for, so it doesn't come back open later.
    LaunchedEffect(queue.queued == null) {
        if (queue.queued == null) { deckMenu.value = false; deckBMenu.value = false }
    }
    var showMixer by remember { mutableStateOf(false) }
    // The track just picked with L2/R2 and a count, so picking it again flashes again.
    var picked by remember { mutableStateOf(-1 to 0) }
    val pickGlow = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(picked) {
        if (picked.first < 0) return@LaunchedEffect
        pickGlow.snapTo(1f)
        pickGlow.animateTo(0f, androidx.compose.animation.core.tween(800))
    }
    // The slide-up panel's two pages: the mixer, and the held effects.
    var panelPage by rememberSaveable { mutableStateOf(0) }
    // What a looper tap did, by deck and cell, so its double tap can undo it.
    val looperUndos = remember { LooperUndos() }
    // The mixer's height as a bar, which the perform pages take. Forgotten when
    // the window changes size, since the mixer's height changes with it.
    var panelH by remember(androidx.compose.ui.platform.LocalWindowInfo.current.containerSize) { mutableStateOf(Dp.Unspecified) }

    // In landscape the transport goes in the header, like in the editor. The
    // readout stays at the bottom either way, there's no room for it up there.
    val shape = screenShape()
    val landscape = shape == ScreenShape.Wide
    // The crossfader goes in the status line when the window is wide enough for it, else in its
    // own row. With a second screen open it can be there instead (Settings > display).
    val windowW = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
    val xfHere = queue.showsCrossfader && crossfaderOnMain()
    val showsXf = xfHere && crossfaderWanted(queue)
    val xfWide = windowW >= STATUS_CROSSFADER_WINDOW_W
    val xfInStatus = showsXf && xfWide
    // Auto-hide keeps the status line's height while the crossfader is away.
    val xfReserve = xfHere && xfWide && !showsXf
    // The scene, the repeat and each track's launch without its tick change
    // rarely, so the screen recomposes only when they do. The ticks change
    // every poll and are read where they're shown: the readout, the scene
    // headers' bars and the clips' playheads. Read in the screen itself, they
    // rebuilt the whole grid every 80 ms, a core's worth on a slow tablet.
    val positionNow by rememberUpdatedState(position)
    val launchNow by rememberUpdatedState(launchStates)
    val atScene by remember { derivedStateOf { positionNow().scene } }
    val atRepeat by remember { derivedStateOf { positionNow().repeat } }
    val launches by remember { derivedStateOf { launchNow().map { it.copy(tickInCycle = 0L) } } }
    val otherNow by rememberUpdatedState(otherLaunches)
    val otherLaunched by remember { derivedStateOf { otherNow().map { it.copy(tickInCycle = 0L) } } }
    // The windows, for the top screen's [dialog] and the deck B tab's [bottomDialog]. [cur] is the one shown, [put] sets it.
    val dialogHost: @Composable (Dialog?, (Dialog?) -> Unit) -> Unit = { cur, put ->
        // A window opened from the other song's block acts on it, and closes if it's gone.
        val onOther = (cur as? Dialog.OfSong)?.other == true
        val otherQueued = queue.otherCopy
        val dEd = if (onOther && otherQueued != null) otherQueued.editor else editor
        val dSong = if (onOther && otherQueued != null) otherQueued.observed else song
        val dDeck = (if (onOther) queue.queuedDeck else null) ?: queue.openDeck
        when (val d = if (onOther && otherQueued == null) null else cur) {
            null -> {}
            is Dialog.SceneSettings -> dSong.scenes.getOrNull(d.index)?.let { scene ->
                SceneSettingsDialog(scene, dSong.signature, onDismiss = { put(null) }, bars = dSong.barsOf(scene), songTempo = dSong.tempo) { edited ->
                    dEd.editSong { it.updateScene(d.index) { edited } }
                    put(null)
                }
            }
            is Dialog.ClipSettings -> {
                val current = dSong.tracks.getOrNull(d.track)?.clips?.get(d.sceneId) ?: dSong.emptyClipFor(d.sceneId)
                ClipSettingsDialog(
                    current,
                    onDismiss = { put(null) },
                    tempo = dSong.scenes.firstOrNull { it.id == d.sceneId }?.tempo?.bpm ?: dSong.tempo,
                    outdated = Freeze.stale(dSong, d.sceneId, current),
                    onFreeze = { put(null); onFreeze(dDeck, listOf(Freeze.Target(d.track, d.sceneId))) },
                    onThaw = { put(null); onThaw(dDeck, listOf(Freeze.Target(d.track, d.sceneId))) },
                    onClear = {
                        put(null)
                        dEd.editSongClip(d.track, d.sceneId) { it.cleared() }
                        note = Note(clearedClip, dEd.song, by = dEd)
                    },
                    onCopy = {
                        put(null)
                        ClipClipboard.put(
                            current,
                            dSong.tracks.getOrNull(d.track)?.name ?: "",
                            dSong.scenes.firstOrNull { it.id == d.sceneId }?.name ?: "",
                        )
                    },
                    onCut = {
                        put(null)
                        ClipClipboard.put(
                            current,
                            dSong.tracks.getOrNull(d.track)?.name ?: "",
                            dSong.scenes.firstOrNull { it.id == d.sceneId }?.name ?: "",
                        )
                        dEd.editSongClip(d.track, d.sceneId) { it.cleared() }
                    },
                    onPaste = {
                        put(null)
                        // Pastes the whole clip, not a merge. That's why pasting
                        // over a clip asks first.
                        ClipClipboard.take()?.let { pasted ->
                            dEd.editSongClip(d.track, d.sceneId) { pasted }
                        }
                    },
                ) { edited ->
                    dEd.editSongClip(d.track, d.sceneId) { edited }
                    put(null)
                }
            }
            is Dialog.PickMachine -> MachinePickerDialog(
                current = d.track?.let { dSong.tracks.getOrNull(it)?.machine?.type },
                onDismiss = { put(null) },
            ) { type ->
                dEd.editSong {
                    if (d.track == null) it.addTrack(type).withDefaultScale(it.tracks.size)
                    else it.changeMachine(d.track, type)
                }
                put(null)
            }
            is Dialog.TrackSettings -> if (d.index in dSong.tracks.indices) {
                val tunings = remember(UiPrefs.filesFolder) { com.rm.acidulous.model.TuningStore.all(com.rm.acidulous.engine.EngineAssets.userRoot()) }
                TrackSettingsDialog(dSong, d.index, tunings, onDismiss = { put(null) }) { edited ->
                    // A dSong edit, not a track edit, since it's made from the grid
                    // and the grid's undo is the dSong's.
                    dEd.editSong { s -> s.copy(tracks = s.tracks.mapIndexed { i, t -> if (i == d.index) edited else t }) }
                    put(null)
                }
            }
            is Dialog.RenameScene -> dSong.scenes.getOrNull(d.index)?.let { scene ->
                TextInputDialog(stringResource(Res.string.scene_name), scene.name, onDismiss = { put(null) }) { name ->
                    // A blank name keeps the old one, as in the scene's settings.
                    if (name.isNotBlank()) dEd.editSong { it.updateScene(d.index) { s -> s.copy(name = name) } }
                    put(null)
                }
            }
            is Dialog.RenameTrack -> TextInputDialog(stringResource(Res.string.main_track_name), dSong.tracks.getOrNull(d.index)?.name ?: "", onDismiss = { put(null) }) { name ->
                dEd.editSong { it.renameTrack(d.index, name) }
                put(null)
            }
            Dialog.Tempo -> {
                // The song whose deck sets the clock: the queued one once it's
                // handed over or while it plays alone, else the open one. Editing
                // the other one wouldn't move the tempo.
                val q = queue.queued
                val leadQueued = q != null && (queue.handedOver || (!NativeEngine.deckIsPlaying(0) && NativeEngine.deckIsPlaying(1)))
                val tEditor = if (leadQueued) q!!.editor else editor
                TempoDialog(
                    if (leadQueued) q!!.song else song, onDismiss = { put(null) },
                    tunings = remember(UiPrefs.filesFolder) { com.rm.acidulous.model.TuningStore.all(com.rm.acidulous.engine.EngineAssets.userRoot()) },
                    clickOn = clickOn, onClick = onClick,
                ) { edited ->
                    // The whole page comes back as one edit, so tempo, bar, swing and
                    // key are one undo.
                    tEditor.editSong { edited }
                    put(null)
                }
            }
            Dialog.Songs -> {
                // Listed again after a delete, so the song leaves the list straight away.
                var listed by remember { mutableStateOf(songNames()) }
                SongBrowserDialog(
                    names = listed, current = song.name,
                    onLoad = { name -> put(null); afterSaving { onLoad(name) } },
                    onDelete = { name -> onDelete(name); listed = songNames() },
                    onDismiss = { put(null) },
                    onQueue = { name -> put(null); queueSong(name) },
                )
            }
            Dialog.QueueSong -> SongBrowserDialog(
                names = songNames(), current = song.name,
                onLoad = {}, onDelete = {}, onDismiss = { put(null) },
                onQueue = { name -> put(null); queueSong(name) },
                queueOnly = true,
            )
            Dialog.QueueChange -> queue.queued?.let { q -> QueueChangeDialog(q, onDismiss = { put(null) }) }
            Dialog.Sets -> SetsDialog(
                queue, songNames,
                onPlay = { list, from ->
                    put(null)
                    afterSaving {
                        val failed = queue.playSet(list, from, onLoad)
                        if (failed.isNotEmpty()) note = Note(AppStrings.getString(Res.string.sets_skipped, failed.joinToString(", ")), null)
                    }
                },
                onDismiss = { put(null) },
            )
            is Dialog.HandQueue -> queue.setNext?.let { next ->
                PlainDialog(title = stringResource(Res.string.sets_hand_title, d.name), onDismiss = { put(null) }) {
                    TextButton(onClick = { put(null); queueByHand(d.name, skip = true) }) {
                        Text(stringResource(Res.string.sets_hand_skip, next.song), fontSize = 13.sp)
                    }
                    TextButton(onClick = { put(null); queueByHand(d.name, skip = false) }) {
                        Text(stringResource(Res.string.sets_hand_back, next.song), fontSize = 13.sp)
                    }
                }
            }
            Dialog.Midi -> MidiDialog(
                song, onDismiss = { put(null) },
                onRemoveSongMapping = { m -> editor.editSong { it.copy(mappings = it.mappings - m) } },
            )
            Dialog.Help -> HelpDialog(onDismiss = { put(null) })
            Dialog.Quantise -> QuantiseDialog(
                current = UiPrefs.launchQuantise,
                onPick = { bars ->
                    UiPrefs.chooseQuantise(bars)
                    NativeEngine.setLaunchQuantise(bars * song.signature.ticksPerBar)
                },
                onDismiss = { put(null) },
            )
            Dialog.SaveAs -> TextInputDialog(stringResource(Res.string.main_save_as_title), remember { SongStore.freeName(song.name) }, onDismiss = { put(null) }, onRandom = ::randomTitle) { name ->
                put(null)
                unlessTaken(name) { onSaveAs(name) }
            }
            Dialog.NewSong -> TextInputDialog(stringResource(Res.string.main_new_song_title), remember { SongStore.freeName(untitled) }, onDismiss = { put(null) }, onRandom = ::randomTitle) { name ->
                put(null)
                unlessTaken(name) { onNew(name) }
            }
            Dialog.Rename -> TextInputDialog(stringResource(Res.string.main_rename_title), hSong.name, onDismiss = { put(null) }, onRandom = ::randomTitle) { name ->
                put(null)
                val q = if (hOther) queue.otherCopy else null
                if (name != hEditor.song.name) unlessTaken(name) {
                    if (q != null) {
                        val old = q.song.name
                        queue.renamedQueued(SongStore.rename(q.song, old, name))
                        com.rm.acidulous.model.SetStore.renameSong(old, name)
                        queue.songRenamed(old, name)
                    } else {
                        onRename(name)
                    }
                }
            }
            is Dialog.SaveFirst -> PlainDialog(
                title = stringResource(Res.string.main_unsaved_title),
                onDismiss = { put(null) },
                confirmLabel = stringResource(Res.string.main_save_first),
                onConfirm = { put(null); onSave(); d.then() },
            ) {
                Text(
                    stringResource(Res.string.main_unsaved_note, song.name),
                    color = Acid.colors.textDim, fontSize = AcidText.label, lineHeight = 14.sp,
                )
                TextButton(onClick = { put(null); d.then() }) {
                    Text(stringResource(Res.string.main_dont_save), color = Acid.colors.red, fontSize = 13.sp)
                }
            }
            is Dialog.Drop -> PlainDialog(title = stringResource(Res.string.deck_drop_title, d.name), onDismiss = { put(null) }) {
                TextButton(onClick = { put(null); queue.drop(d.queuedSong, com.rm.acidulous.model.DropAt.NextLine) }) {
                    Text(stringResource(Res.string.deck_drop_line), fontSize = 13.sp)
                }
                TextButton(onClick = { put(null); queue.drop(d.queuedSong, com.rm.acidulous.model.DropAt.LoopEnd) }) {
                    Text(stringResource(Res.string.deck_drop_loop), fontSize = 13.sp)
                }
            }
            is Dialog.Replace -> PlainDialog(
                title = stringResource(Res.string.main_replace_title, d.name),
                onDismiss = { put(null) },
                confirmLabel = stringResource(Res.string.main_replace),
                onConfirm = { put(null); d.then() },
            ) {
                Text(
                    stringResource(Res.string.main_replace_note),
                    color = Acid.colors.textDim, fontSize = AcidText.label, lineHeight = 14.sp,
                )
            }
        }
    }
    /**
     * Song position and engine load.
     *
     * Its own slot because upright it sits above the buttons in the bar, and
     * sideways the buttons are in the header so it's drawn at the bottom on its
     * own.
     */
    val readoutSlot: @Composable ColumnScope.() -> Unit = {
            val where =
                if (clipMode) {
                    // One entry per sounding track: its name and how far
                    // through its own clip's cycle it is. Every track keeps
                    // its own count. The focused song's tracks, with two on the grid.
                    val song = hSong
                    val launchesNow = if (hOther || aIsOther) otherNow() else launchNow()
                    val live = song.tracks.indices.mapNotNull { t ->
                        val st = launchesNow.getOrElse(t) { LaunchState.idle }
                        if (!st.playing) {
                            null
                        } else {
                            val tpb = song.scenes.getOrNull(st.scene)
                                ?.let { song.signatureOf(it).ticksPerBar } ?: (4 * PPQN)
                            val sc = song.scenes.getOrNull(st.scene)
                            val cyc = (song.tracks[t].clips[sc?.id]?.bars ?: 1) * (sc?.repeat ?: 1)
                            stringResource(Res.string.main_where_clip, song.tracks[t].name,
                                (st.tickInCycle / tpb + 1).toInt(), ((st.tickInCycle % tpb) / PPQN + 1).toInt(), cyc)
                        }
                    }
                    if (live.isEmpty()) stringResource(Res.string.main_where_clips_idle)
                    else live.joinToString("  ")
                } else if (countInBeats > 0) {
                    // The count-in replaces the position while it runs.
                    stringResource(Res.string.main_counting_in, countInBeats)
                } else {
                    val at = positionNow()
                    val scene = song.scenes.getOrNull(at.scene)
                    val ticksPerBar = scene?.let { song.signatureOf(it).ticksPerBar } ?: (4 * PPQN)
                    stringResource(
                        Res.string.main_where_song,
                        at.scene + 1, scene?.name ?: "-", at.repeat + 1, scene?.repeat ?: 1,
                        (at.tickInIteration / ticksPerBar + 1).toInt(), ((at.tickInIteration % ticksPerBar) / PPQN + 1).toInt(),
                    )
                }
            val whereColour = if (countInBeats > 0) Acid.colors.accent else Acid.colors.textHi
            // The time, on the right. In clip mode only the time since play
            // means anything; in song mode a tap goes through the three.
            val time = if (clipMode) {
                stringResource(Res.string.main_time_since, clock(elapsedSeconds()))
            } else {
                val length = song.durationSeconds()
                val now = positionNow()
                val at = song.secondsAt(now.scene, now.repeat, now.tickInIteration)
                when (UiPrefs.songTime) {
                    SongTime.Position -> stringResource(Res.string.main_time_at, clock(at.toInt()), clock(length.toInt()))
                    SongTime.Remaining -> stringResource(Res.string.main_time_left, clock(kotlin.math.ceil(length - at).toInt().coerceAtLeast(0)))
                    SongTime.Elapsed -> stringResource(Res.string.main_time_since, clock(elapsedSeconds()))
                }
            }
            val timeLabel = stringResource(Res.string.main_time_switch)
            // Square screens get one line instead of two, since the grid pays
            // for every line here: the position first, then the engine's
            // numbers cut where they run out.
            val middle: (@Composable () -> Unit)? = if (xfInStatus) {
                { CrossfaderLine(queue, song.name, Modifier.fillMaxSize(), compact = true) }
            } else null
            val rightSide: @Composable () -> Unit = {
                Box(
                    Modifier.padding(start = 12.dp)
                        .then(if (clipMode) Modifier else Modifier.clickable(onClickLabel = timeLabel) { UiPrefs.nextSongTime() }),
                ) { BarReadout(time, Acid.colors.textHi) }
            }
            if (shape == ScreenShape.Square) {
                StatusLine(Modifier.fillMaxWidth(), middle, reserve = xfReserve, left = {
                    Row {
                        Box(Modifier.weight(1f, fill = false)) { BarReadout(where, whereColour) }
                        Box(Modifier.weight(1f).padding(start = 12.dp)) {
                            if (UiPrefs.showDiagnostics) LiveReadout(diagnostics, Acid.colors.textFaint, size = 10)
                        }
                    }
                }, right = rightSide)
            } else {
                StatusLine(Modifier.fillMaxWidth(), middle, reserve = xfReserve, left = { BarReadout(where, whereColour) }, right = rightSide)
                if (UiPrefs.showDiagnostics) LiveReadout(diagnostics, Acid.colors.textFaint, size = 10)
            }
    }

    /** What the song is doing, as opposed to the transport. */
    val songSlot: @Composable BarScope.() -> Unit = {
        // In clip mode stop has two stages: once to let every clip finish its
        // cycle, again to cut.
        if (clipMode) {
            // What a tap waits for. "end" is the default, the clip being
            // replaced finishes what it was doing. "q:" goes before the value
            // so it's clear what the number means.
            BarButton(
                if (words) stringResource(Res.string.main_quantise_pill, quantiseShort(UiPrefs.launchQuantise)) else quantiseShort(UiPrefs.launchQuantise),
                anchor, icon = BarIcon.Quantise,
                description = stringResource(Res.string.main_quantise_pill, quantiseShort(UiPrefs.launchQuantise)),
            ) { dialog = Dialog.Quantise }
        } else {
            // Narrow, it's just the glyph.
            //
            // Two things on one pill. A tap picks what repeats, the song or the
            // current scene. A hold picks whether it repeats at all, so an
            // arrangement can play to the end and stop. ⟳ repeats, ⇥ runs to
            // the end and stops, and the colour shows the same.
            val repeating = song.loopSong
            BarButton(
                label = when {
                    !repeating -> if (words) stringResource(Res.string.main_loop_end) else "\u21E5"
                    !words -> "\u27F3"
                    loopScene -> stringResource(Res.string.main_loop_scene)
                    else -> stringResource(Res.string.main_loop_song)
                },
                modifier = anchor.mappable(MapTargets.action(Action.LoopScene.name)),
                icon = when {
                    !repeating -> BarIcon.LoopEnd
                    loopScene -> BarIcon.LoopScene
                    else -> BarIcon.LoopSong
                },
                colour = if (repeating) Acid.colors.teal else Acid.colors.textDim,
                description = stringResource(Res.string.a11y_loop),
                state = stringResource(
                    when {
                        !repeating -> Res.string.a11y_loop_none
                        loopScene -> Res.string.a11y_loop_scene
                        else -> Res.string.a11y_loop_song
                    },
                ),
                holdName = stringResource(if (repeating) Res.string.a11y_loop_stop else Res.string.a11y_loop_again),
                onLongPress = {
                    val on = !repeating
                    editor.replace(song.copy(loopSong = on))
                    // Playing to the end and looping one scene forever
                    // contradict each other, so choosing the ending turns off
                    // the scene loop.
                    if (!on) onLoopScene(false)
                },
            ) {
                // Choosing what repeats also turns repeat on, otherwise a tap
                // while it says "end" would have no visible effect.
                if (!repeating) editor.replace(song.copy(loopSong = true))
                onLoopScene(!loopScene)
            }
        }
    }
    val footerSlot: @Composable () -> Unit = {
            BottomBar(
                inline = landscape,
                // The readout sits above the buttons so the button row lands at
                // the same height as on the other screens.
                readout = readoutSlot,
            ) {
                // In clip mode stop has two stages: once to let every clip
                // finish its cycle, again to cut.
                val anyLaunched = clipMode && (launches.any { it.playing } || otherLaunched.any { it.playing })
                val anyStopping = clipMode && (launches.any { it.stopping } || otherLaunched.any { it.stopping })
                // Upright the whole row is one bar: panic and the song pill at
                // the left, the transport on the right, and the slack between
                // them.
                //
                // Use barWeight, not Modifier.weight. Modifier.weight here
                // would be ColumnScope's weight on a Row child.
                songSlot()
                if (landscape) {
                    // The song pill, with the same gap to the file menu on one
                    // side as to the transport on the other.
                    Spacer(Modifier.width(HeaderIslandGap))
                } else {
                    Spacer(Modifier.barSpace())
                }
                // The five buttons that end every row in the app, in this order
                // and at this width, see BarAnchor. Undo and redo are the
                // song's here and the clip's in the editor: the undo for
                // whatever this screen edits.
                BarButton(
                    "\u21B6", Modifier.width(BarAnchor), enabled = hEditable && hEditor.canUndoSong(),
                    description = stringResource(Res.string.a11y_undo), icon = BarIcon.Undo,
                ) { hEditor.undoSong(); lostKeys = 0 to lostKeys.second }
                // Mapping mode is on a long press of redo instead of its own
                // button, there's no room for one.
                BarButton(
                    "\u21B7",
                    Modifier.width(BarAnchor).onLongPress { UiPrefs.chooseMapMode(!UiPrefs.mapMode) }.holdMark(),
                    colour = if (UiPrefs.mapMode) Acid.colors.accent else Color.Unspecified,
                    enabled = hEditable && hEditor.canRedoSong(),
                    description = stringResource(Res.string.a11y_redo), icon = BarIcon.Redo,
                    actions = listOf(
                        action(stringResource(if (UiPrefs.mapMode) Res.string.a11y_mapping_off else Res.string.a11y_mapping_on)) {
                            UiPrefs.chooseMapMode(!UiPrefs.mapMode)
                        },
                    ),
                ) { hEditor.redoSong() }
                BarButton(
                    "\u21C5", Modifier.width(BarAnchor),
                    colour = if (showMixer) Acid.colors.accent else Color.Unspecified,
                    description = stringResource(Res.string.a11y_panel), icon = BarIcon.Panel,
                    state = stringResource(if (showMixer) Res.string.a11y_open else Res.string.a11y_closed),
                ) { showMixer = !showMixer }
                BarButton(
                    // The icon shows two states, since the pill has two
                    // controls: a tap arms recording, a long press turns the
                    // click on.
                    "\u25CB",
                    // Hold for the click, same as in the editor.
                    Modifier.width(BarAnchor).mappable(MapTargets.action(Action.RecordArm.name)),
                    border = if (armed) Acid.colors.red else null,
                    onLongPress = { if (!UiPrefs.mapMode) onClick(!clickOn) },
                    description = stringResource(Res.string.a11y_record), icon = if (armed) BarIcon.Armed else BarIcon.Record, click = clickOn,
                    state = stringResource(if (armed) Res.string.a11y_armed else Res.string.a11y_not_armed)
                        .let { if (clickOn) stringResource(Res.string.a11y_with_click, it) else it },
                    holdName = stringResource(if (clickOn) Res.string.a11y_click_off else Res.string.a11y_click_on),
                ) { onArm(!armed) }
                BarButton(
                    if (playing) "\u25A0" else "\u25B6",
                    Modifier.width(BarAnchor).mappable(MapTargets.action(Action.PlayStop.name)),
                    colour = if (anyStopping) Acid.colors.red else Color.Unspecified,
                    // Hold to stop everything: every voice, tail and held note.
                    // Skipped in mapping mode, where mappable uses long press
                    // to clear a mapping.
                    onLongPress = { if (!UiPrefs.mapMode) panicEverything() },
                    description = stringResource(if (playing) Res.string.a11y_stop else Res.string.a11y_play),
                    icon = if (playing) BarIcon.Stop else BarIcon.Play,
                    holdName = stringResource(Res.string.a11y_stop_all),
                ) {
                    when {
                        !playing -> com.rm.acidulous.engine.EngineSync.play(if (clipMode) 0 else positionNow().scene, clipMode)
                        clipMode && anyLaunched && !anyStopping -> com.rm.acidulous.AppState.queue.stopAllClips()
                        else -> NativeEngine.transportStop()
                    }
                }
            }
    }

    // Keyboard shortcuts here, each doing what its button on this screen does.
    // See ui/Keys.kt.
    KeyScope(
        KeyAction.PlayStop to {
            val anyLaunched = clipMode && (launches.any { it.playing } || otherLaunched.any { it.playing })
            val anyStopping = clipMode && (launches.any { it.stopping } || otherLaunched.any { it.stopping })
            when {
                !playing -> com.rm.acidulous.engine.EngineSync.play(if (clipMode) 0 else positionNow().scene, clipMode)
                clipMode && anyLaunched && !anyStopping -> com.rm.acidulous.AppState.queue.stopAllClips()
                else -> NativeEngine.transportStop()
            }
        },
        KeyAction.Record to { onArm(!armed) },
        KeyAction.Loop to {
            if (!song.loopSong) editor.replace(song.copy(loopSong = true))
            onLoopScene(!loopScene)
        },
        KeyAction.Undo to { if (kEditor != null && kEditor.canUndoSong()) { kEditor.undoSong(); lostKeys = 0 to lostKeys.second } },
        KeyAction.Redo to { if (kEditor != null && kEditor.canRedoSong()) kEditor.redoSong() },
        KeyAction.Panel to { showMixer = !showMixer },
        // The track the keys, MIDI and controller play.
        KeyAction.TrackPrev to { stepPlayedTrack(song, -1)?.let { picked = it to picked.second + 1 } },
        KeyAction.TrackNext to { stepPlayedTrack(song, 1)?.let { picked = it to picked.second + 1 } },
        KeyAction.Save to { saveFocused() },
        KeyAction.FileMenu to { fileMenu = true },
        KeyAction.Help to { dialog = Dialog.Help },
    )
    Box(modifier.fillMaxSize().background(Acid.colors.bg)) {
    Column(Modifier.fillMaxSize()) {
        // --- Header: song, structure undo, file ----------------------------------------
        CutoutRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            spacing = 4.dp,
            // The queue tag takes room the name would have had; a shorter name keeps the row beside the camera hole.
            minFlexible = if (showsQueueTag(queue)) 56.dp else 72.dp,
        ) {
            // The song's name; a dot after it means changes that aren't saved. Tap to rename.
            Text(
                if (hEditable && hEditor.dirty) "${hSong.name} •" else hSong.name,
                color = Acid.colors.text, fontSize = 16.sp,
                modifier = Modifier.flexible().clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = hEditable) { dialog = Dialog.Rename }
                    .button(stringResource(Res.string.main_rename_title), onClick = { if (hEditable) dialog = Dialog.Rename }, keyFocus = false),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            QueueTag(queue) { dialog = Dialog.QueueChange }
            // The tempo, as plain text like save and the file menu beside it,
            // since it's a readout you tap to change. Lit while the click is
            // running, since the metronome settings live there.
            HeaderTextButton(
                "%.1f".format(bpm),
                description = stringResource(Res.string.a11y_tempo, "%.1f".format(bpm)),
                color = if (clickOn) Acid.colors.accent else Acid.colors.text,
            ) { dialog = Dialog.Tempo }
            HeaderTextButton(stringResource(Res.string.main_save), onClick = { saveFocused() })
            // Button and menu in one box because a Popup anchors to its parent
            // layout node. Loose in the row, the parent is the whole header and
            // the menu opens at the far left.
            Box {
                HeaderTextButton(stringResource(Res.string.main_file), description = stringResource(Res.string.a11y_file_menu), color = Acid.colors.accent) { fileMenu = true }
                // A scrollbar, for a phone held sideways at a big size. See
                // ui/Scrollbar.kt. Three groups: the song's files, the set, and
                // the app.
                val fileScroll = rememberScrollState()
                DropdownMenu(expanded = fileMenu, onDismissRequest = { fileMenu = false }) {
                    ScaledMenu(fileScroll) {
                        val rule: @Composable () -> Unit = {
                            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Acid.colors.textDim.copy(alpha = 0.4f))
                        }
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_new_song)) }, onClick = { fileMenu = false; afterSaving { dialog = Dialog.NewSong } })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_songs)) }, onClick = { fileMenu = false; dialog = Dialog.Songs })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_save_as)) }, onClick = { fileMenu = false; dialog = Dialog.SaveAs })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_import)) }, onClick = { fileMenu = false; onImport() })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_export)) }, onClick = { fileMenu = false; onExport() })
                        rule()
                        DropdownMenuItem(text = { Text(stringResource(Res.string.queue_menu)) }, onClick = { fileMenu = false; dialog = Dialog.QueueSong })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.sets_menu)) }, onClick = { fileMenu = false; dialog = Dialog.Sets })
                        rule()
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_midi)) }, onClick = { fileMenu = false; dialog = Dialog.Midi })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_settings)) }, onClick = { fileMenu = false; com.rm.acidulous.Incoming.window = com.rm.acidulous.AppWindow.Settings })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.main_help)) }, onClick = { fileMenu = false; dialog = Dialog.Help })
                    }
                }
            }
            // In landscape the transport goes last in the header, at the far
            // right, where the editor puts it too. Upright the bottom bar has
            // it.
            if (landscape) Spacer(Modifier.width(HeaderIslandGap))
            if (landscape) footerSlot()
            // Last, at the far edge, like on the editors. It's a readout, so it
            // goes after the things you press.
            LoadMeter()
        }
        UpdateReminder()
        // Where the messages float: just under the header, over what's below, taking no room.
        Spacer(Modifier.onGloballyPositioned { noticeY = it.positionInParent().y.toInt() })

        // --- Song section -----------------------------------------------------------------
        // Saveable, so a rotation keeps the scroll position and zoom.
        val vScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
        val hScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
        // The other song's scenes, when the two songs sit side by side or
        // stacked, and its tracks when stacked.
        val otherScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
        val otherVScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
        // Both blocks and the divider in one row, on a phone side by side.
        // Its own, so the open song's scenes keep their place under it.
        val pairScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
        // Grid zoom, 0 for the default size. Like the roll's zoom it survives
        // rotation but isn't stored in UiPrefs.
        var gridZoom by rememberSaveable { mutableStateOf(0f) }
        // The grid's available width, measured below.
        var gridW by remember { mutableIntStateOf(0) }
        var gridH by remember { mutableIntStateOf(0) }
        // On a tablet, before any pinch, the cells grow to fill the room. Each
        // axis is fitted separately between the base size and three times it,
        // and neither may outgrow the other by more than [FitAspectMax] so a
        // clip stays a tile. A pinch takes over from wherever this left the
        // width. Big screens have a higher ceiling, see [CellMaxWLarge]. A
        // desktop window fits to [DesktopFitMax] at most, or an empty song
        // fills a monitor with four tiles. A window a tablet's size fits as one.
        val large = largeScreen()
        val cellMax = if (large) CellMaxWLarge else CellMaxW
        val talkBack = rememberTalkBack()
        // Upright, one song above the other (UiPrefs.twoSongs). Worked out
        // without the other song, so the grid's shape stays the same when it
        // comes and goes and the open song's cells aren't built again.
        val stack = stackDecks(UiPrefs.twoSongs, shape)
        val stacked = stack && gridOther != null
        // Two songs on a tablet too narrow for the open song's block and the
        // start of the other: each block takes half the width and scrolls
        // its own scenes, so both songs' tracks stay on screen.
        val split = gridOther != null && !stack && large && !talkBack && gridW > 0 &&
            with(LocalDensity.current) { deckSplit(gridW.toDp().value, maxOf(song.scenes.size, gridOther!!.scenes.size)) }
        // Read as the band counts, so a tempo or signature change on the way follows.
        val bandSong by remember { mutableStateOf(song, referentialEqualityPolicy()) }.apply { value = song }
        LaunchedEffect(vacant) {
            if (vacant < 0) {
                // Shut, or never open: once it has slid away the song left is slot 0, so the next one comes in after it.
                kotlinx.coroutines.delay(SLOT_SLIDE_MS.toLong())
                queue.settle()
                return@LaunchedEffect
            }
            // VACANT_BARS bars of the song left, counted a step at a time at its tempo then.
            var bars = 0f
            var last = kotlin.time.TimeSource.Monotonic.markNow()
            while (bars < VACANT_BARS) {
                kotlinx.coroutines.delay(50)
                val now = kotlin.time.TimeSource.Monotonic.markNow()
                bars += barsIn((now - last).inWholeMicroseconds / 1000f, bandSong.tempo, bandSong.signature)
                last = now
            }
            // A set's next song, or one being read, is on its way into it.
            androidx.compose.runtime.snapshotFlow { queue.setWantsNext || queue.loading != null || queue.waitingName != null }.first { !it }
            vacant = -1
        }
        val fit: Pair<Float, Float>? = if (!large || gridZoom > 0f || gridW <= 0 || gridH <= 0) null else {
            with(LocalDensity.current) {
                val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
                val longSide = maxOf(window.width, window.height).toDp()
                val top = if (com.rm.acidulous.AppHost.current.onDesktop && longSide > DesktopTabletMax) DesktopFitMax else cellMax / CELL_W
                val shownA = if (bottomB && other != null && queue.slotOf(queue.playingDeck) != 0) other else song
                val rows = maxOf(shownA.tracks.size, gridOther?.tracks?.size ?: 0)
                gridFit(gridW.toDp().value, gridH.toDp().value, top, shownA.scenes.size, gridOther?.scenes?.size, rows, split, stacked)
            }
        }
        val cellW = if (fit != null) CELL_W * fit.first
                    else (CELL_W * (if (gridZoom > 0f) gridZoom else 1f)).coerceIn(CellMinW, cellMax)
        // The zoom factor actually in use, which is the clamped width read
        // back. Every other size follows it, so a cell keeps its shape, unless
        // the tablet fit gave the height its own factor.
        val z = cellW / CELL_W
        val zy = fit?.second ?: z
        val cell = SongCell(TRACK_W * z, cellW, CELL_H * zy, SCENE_H * zy)
        // With TalkBack on, scenes are shown a page at a time instead of
        // scrolling. TalkBack only reads what's on screen and scrolls a
        // container after reading it, so in a sideways-scrolling grid it
        // skipped hidden scenes in every row but the first. A page is as many
        // scenes as fit, and without a scroller between them each track header
        // is read just before its clips.
        var scenePage by rememberSaveable { mutableIntStateOf(0) }
        val sceneCount = song.scenes.size.coerceAtLeast(1)
        val perPage = if (!talkBack || gridW == 0) sceneCount else with(LocalDensity.current) {
            ((gridW.toDp() - cell.trackW) / cell.cellW).toInt().coerceAtLeast(1)
        }
        val pages = (sceneCount + perPage - 1) / perPage
        val page = scenePage.coerceIn(0, pages - 1)
        val shownScenes = page * perPage until minOf(song.scenes.size, (page + 1) * perPage)
        // + scene where there's room: always without TalkBack, and on the last
        // page with it. A full last page leaves it out, each scene's menu can
        // add one too.
        val showAddScene = !talkBack || (page == pages - 1 && shownScenes.count() < perPage)
        // Stacked, both songs keep a row and the band between them.
        val minGridPx = with(androidx.compose.ui.platform.LocalDensity.current) {
            if (stacked) ((cell.sceneH + cell.cellH) * 2 + DECK_BAND_H).roundToPx() else (cell.sceneH + cell.cellH).roundToPx()
        }
        // The grid and panel's room, measured with or without the panel. When the
        // mixer would leave less grid than minGridPx, the panel takes it all.
        var areaPx by remember { mutableIntStateOf(0) }
        val barPx = with(androidx.compose.ui.platform.LocalDensity.current) { mixerBarHeight(song).roundToPx() }
        val fillPanel = showMixer && areaPx > 0 && areaPx - barPx < minGridPx
        if (pages > 1) {
            val first = shownScenes.first + 1
            val last = shownScenes.last + 1
            val pageSaid = if (first == last) {
                stringResource(Res.string.a11y_scene_page_one, first, song.scenes.size)
            } else {
                stringResource(Res.string.a11y_scene_page, first, last, song.scenes.size)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                HeaderButton("◀", description = stringResource(Res.string.a11y_prev_scenes)) { scenePage = (page - 1 + pages) % pages }
                Text(
                    stringResource(Res.string.main_scene_page, first, last, song.scenes.size),
                    color = Acid.colors.accent, fontSize = AcidText.body, fontFamily = FontFamily.Monospace, maxLines = 1,
                    // Announced when it changes, so pressing either arrow says
                    // where it went.
                    modifier = Modifier.semantics {
                        contentDescription = pageSaid
                        liveRegion = LiveRegionMode.Polite
                    },
                )
                HeaderButton("▶", description = stringResource(Res.string.a11y_next_scenes)) { scenePage = (page + 1) % pages }
            }
        }
        // Read by the gestures below, which are set up once: where a block
        // scrolls on its own, a scroll or pan moves the focused song's block.
        val focusedDeck = if (queue.focusQueued && other != null) queue.freeDeck else queue.playingDeck
        val ownScroll = stack || split || gridOther == null
        val acrossScroll = rememberUpdatedState(if (!ownScroll) pairScroll else if (focusedDeck == 1) otherScroll else hScroll)
        // The pair's row starts where slot 0's song was scrolled, so its scenes don't move.
        LaunchedEffect(ownScroll) {
            if (ownScroll) return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { }
            pairScroll.scrollTo((if (queue.deckIn(0) == 0) hScroll else otherScroll).value)
        }
        val downScroll = rememberUpdatedState(if (stack && focusedDeck == 1) otherVScroll else vScroll)
        GridOverPanel(minGridPx, fillPanel, Acid.colors.panelAlt, Modifier.fillMaxWidth().weight(1f).onSizeChanged { areaPx = it.height }, grid = {
        Row(
            Modifier.fillMaxSize()
                .onSizeChanged { gridW = it.width; gridH = it.height }
                // Not on to the time readout either.
                .rowEnd()
                // Mouse wheel on desktop (see onWheel). Up/down is the column's
                // own scroll, sideways moves a scene per notch, and Ctrl zooms
                // the cells like a pinch.
                .onWheel { w ->
                    when {
                        w.zoom -> {
                            val was = if (gridZoom > 0f) gridZoom else z
                            gridZoom = (was / w.zoomFactor).coerceIn(CellMinW / CELL_W, cellMax / CELL_W)
                            true
                        }
                        w.across != 0f -> {
                            acrossScroll.value.dispatchRawDelta(w.across * cellW.toPx())
                            true
                        }
                        else -> false
                    }
                }
                // Two fingers move the grid, one finger launches a clip.
                //
                // Watched on the Initial pass (parent to child), because every
                // cell has a combinedClickable or detectTapGestures and both
                // axes scroll, so they would otherwise take the gesture first.
                // Once it commits everything is consumed, so the clip the
                // finger landed on isn't launched on release.
                //
                // TwoFingers and decideTwoFinger are shared with the editors:
                // pan vs pinch is decided once one wins by 24 px and held until
                // the fingers lift.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var second = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val down = event.changes.count { it.pressed }
                            if (down == 0) break
                            if (down >= 2) { second = true; break }
                        }
                        if (!second) return@awaitEachGesture
                        val start = TwoFingers.of(currentEvent) ?: return@awaitEachGesture
                        var last = start
                        var mode = TwoFingerMode.Undecided
                        // The live factor, compounded here instead of read back
                        // from composition. A pinch sends many events per frame,
                        // and multiplying a value that hasn't been recomposed
                        // yet would lose most of the gesture.
                        var live = z
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                            if (event.changes.count { it.pressed } < 2) break
                            val now = TwoFingers.of(event) ?: continue
                            if (mode == TwoFingerMode.Undecided) mode = decideTwoFinger(start, now)
                            when (mode) {
                                TwoFingerMode.Pan -> {
                                    // Both axes at once, unlike the editors,
                                    // since both scroll directions are real
                                    // here.
                                    acrossScroll.value.dispatchRawDelta(last.centre.x - now.centre.x)
                                    downScroll.value.dispatchRawDelta(last.centre.y - now.centre.y)
                                }
                                // Either direction drives the one zoom factor
                                // (see SongCell), so both are handled the same.
                                TwoFingerMode.ZoomTime, TwoFingerMode.ZoomPitch -> {
                                    val wasSpread = if (mode == TwoFingerMode.ZoomTime) last.spreadX else last.spreadY
                                    val nowSpread = if (mode == TwoFingerMode.ZoomTime) now.spreadX else now.spreadY
                                    if (wasSpread > TwoFingers.MinSpread && nowSpread > TwoFingers.MinSpread) {
                                        live *= nowSpread / wasSpread
                                        gridZoom = live.coerceIn(
                                            CellMinW / CELL_W, cellMax / CELL_W,
                                        )
                                        live = gridZoom
                                    }
                                }
                                TwoFingerMode.Undecided -> {}
                            }
                            last = now
                        }
                    }
                }
                // Stacked, each song's block scrolls its own tracks.
                .then(if (stack) Modifier else Modifier.verticalScrollWithBar(vScroll)),
        ) {
        CompositionLocalProvider(LocalSongCell provides cell) {
            // Each song has a fixed place, slot 0 on top or on the left and
            // slot 1 below or on the right (see SongQueue.topDeck), from load
            // to unload, so a change only moves which song is open. Each
            // block is keyed by its engine deck, so a change recomposes it
            // rather than building another, and it moves without being
            // built again when its slot is renumbered.
            val kept = gridOther
            val openSlot = queue.slotOf(queue.playingDeck)
            val otherSlot = 1 - openSlot
            fun hasSong(slot: Int) = if (bottomB && other != null) slot == 0 else slot == openSlot || (slot == otherSlot && kept != null)
            // The one place showing when a single block fills the grid.
            val soleSlot = if (bottomB && other != null) 0 else openSlot
            // The mode switch sits in the corner of the first block shown.
            val toggleSlot = if (hasSong(0)) 0 else 1
            // Song mode: a tap on the other song's scene changes into it from there.
            fun jumpInto(index: Int) {
                val q = queue.queued ?: return
                when {
                    // Started by hand in clip mode: it becomes the open song and plays this scene
                    // next. The old one, if it plays, stops at the end of its scene and unloads.
                    NativeEngine.deckIsPlaying(1) -> {
                        val endOld = openPlaying()
                        queue.complete()
                        NativeEngine.queuedScene = index
                        if (endOld) NativeEngine.deckSetStopAtEnd(1, true)
                    }
                    // Nothing to change from: it becomes the open song and starts here.
                    !openPlaying() -> {
                        queue.complete()
                        onLoopScene(q.song.loopSong)
                        com.rm.acidulous.engine.EngineSync.play(index, false)
                    }
                    else -> queue.jumpTo(index)
                }
            }
            // One song's track names, scene headers and clips, in [slot]'s
            // place. The open song's acts on the open deck and its editor;
            // the other's on its own deck, and a dropped one playing out can only be
            // launched. Its windows open with `other` set, so they act on its song.
            val songBlock: @Composable (slot: Int, scenesModifier: Modifier) -> Unit = { slot, scenesModifier ->
            val open = slot == openSlot
            val bSong = if (open) song else other ?: song
            val ed: SongEditor? = if (open) editor else otherEditor
            val editable = ed != null
            val ls = if (open) launches else otherLaunched
            val lsNow = if (open) launchNow else otherNow
            val bLooper = if (open) looper else otherLooper
            val bUndo = looperUndos.of(queue.deckIn(slot), bSong.name)
            val onBottom = LocalDeckBottom.current
            fun bDialog(d: Dialog) { if (editable) { if (!open) queue.focus(true); if (onBottom) bottomDialog = d else dialog = d } }
            fun bEdit(f: (Song) -> Song) { ed?.let { if (!open) queue.focus(true); it.editSong(f) } }
            fun bDeck(): com.rm.acidulous.model.SongDeck? = if (open) queue.openDeck else queue.queuedDeck
            val cell = LocalSongCell.current
            Column(Modifier.width(cell.trackW)) {
                if (slot == toggleSlot) ModeToggle(clipMode, onClipMode) else Spacer(Modifier.height(cell.sceneH))
                bSong.tracks.forEachIndexed { index, track ->
                    val row = remember(Same(bSong), index) { Freeze.track(bSong, index) }
                    val rowFrozen = remember(Same(bSong), index) {
                        bSong.scenes.count { track.clips[it.id]?.frozen != null }
                    }
                    val accent = Acid.colors.accent
                    Box(Modifier.drawWithContent {
                        drawContent()
                        if (open && picked.first == index && pickGlow.value > 0f) drawRoundRect(
                            accent.copy(alpha = 0.35f * pickGlow.value),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()),
                        )
                    }) {
                    TrackHeader(
                        hot = open && straining && rackHot.getOrElse(index) { false },
                        name = track.name, machine = track.machine.type, colour = trackColour(index, track.colour),
                        onChangeMachine = { bDialog(Dialog.PickMachine(index, other = !open)) },
                        onSettings = { bDialog(Dialog.TrackSettings(index, other = !open)) },
                        onRename = { bDialog(Dialog.RenameTrack(index, other = !open)) },
                        onDuplicate = { bEdit { it.duplicateTrack(index) } },
                        onDelete = {
                            if (open) {
                                val lost = editor.song.modsKeyedFrom(index)
                                editor.editSong { it.deleteTrack(index) }
                                note = Note(deletedTrack, editor.song)
                                if (lost > 0) lostKeys = lost to lostKeys.second + 1
                            } else {
                                otherEditor?.let { oe ->
                                    queue.focus(true)
                                    oe.editSong { it.deleteTrack(index) }
                                    note = Note(deletedTrack, oe.song, by = oe)
                                }
                            }
                        },
                        freezable = if (editable) row.size else 0, frozen = if (editable) rowFrozen else 0,
                        onFreeze = { if (!open) queue.focus(true); bDeck()?.let { onFreeze(it, row) } },
                        onThaw = { if (!open) queue.focus(true); bDeck()?.let { onThaw(it, bSong.scenes.map { Freeze.Target(index, it.id) }) } },
                    )
                    }
                }
                // A slim row with just "+", as the add scene column.
                if (editable) {
                    val addTrack = { bDialog(Dialog.PickMachine(null, other = !open)) }
                    Box(
                        Modifier.width(cell.trackW).height(ADD_SCENE_W).padding(vertical = 2.dp, horizontal = 3.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, Acid.colors.lineStrong, RoundedCornerShape(6.dp))
                            .clickable(onClick = addTrack)
                            .button(stringResource(Res.string.main_add_track), onClick = addTrack, keyFocus = false),
                        contentAlignment = Alignment.Center,
                    ) { Text("+", color = Acid.colors.textMid, fontSize = AcidText.body, maxLines = 1) }
                }
            }
            // Scenes, scrolling horizontally. With TalkBack the open song's go a page at a time.
            Column(scenesModifier) {
                val sceneRange = if (open) shownScenes else bSong.scenes.indices
                Row {
                    for (index in sceneRange) {
                        val scene = bSong.scenes[index]
                        // A header is live when some rack is sounding a clip
                        // from it, and its progress is that rack's own cycle.
                        // The open song's in song mode follows the arranger
                        // instead, since its launcher's playhead is stale.
                        val onThisScene = if (open && !clipMode) null else bSong.tracks.indices.firstNotNullOfOrNull { t ->
                            ls.getOrElse(t) { LaunchState.idle }
                                .takeIf { it.playing && it.scene == index }?.let { t to it }
                        }
                        val isCurrent = open && (if (clipMode) onThisScene != null else playing && atScene == index)
                        val bars = bSong.barsOf(scene)
                        val iterTicks = bars * bSong.signatureOf(scene).ticksPerBar
                        // bars x repeat, the same cycle the launcher counts.
                        val cycleTicks = if (onThisScene == null) 0 else {
                            (bSong.tracks[onThisScene.first].clips[scene.id]?.bars ?: bars) *
                                bSong.signatureOf(scene).ticksPerBar * scene.repeat
                        }
                        // The other song's scene: a launch in clip mode, a change into it from there in song mode.
                        val otherTap = { queue.focus(true); if (clipMode) queue.launchScene(scene.engineId) else jumpInto(index) }
                        SceneHeader(
                            index = index, name = scene.name, repeat = scene.repeat, bars = bars,
                            isFirst = index == 0, isLast = index == bSong.scenes.lastIndex,
                            hasTempo = scene.tempo != null,
                            // Which way the tempo ramp goes, if the scene has
                            // one.
                            rampMark = scene.ramp?.let { r -> if (r.toBpm < (scene.tempo?.bpm ?: bSong.tempo)) "↘" else "↗" },
                            // Read as the bar draws, not here.
                            progress = when {
                                onThisScene != null && cycleTicks > 0 -> {
                                    { lsNow().getOrElse(onThisScene.first) { LaunchState.idle }.tickInCycle.toFloat() / cycleTicks }
                                }
                                !clipMode && isCurrent && iterTicks > 0 -> {
                                    { positionNow().tickInIteration.toFloat() / iterTicks }
                                }
                                else -> null
                            },
                            // Repeats, holding and finishing are arranger
                            // things. In clip mode each cell shows its own
                            // queue and stop, so the header shows nothing.
                            repeatIdx = if (isCurrent && !clipMode) atRepeat else null,
                            holding = isCurrent && loopScene && playing && !clipMode,
                            finishing = isCurrent && playing && (stopAtEnd || queue.jumpScene >= 0) && !clipMode,
                            queued = when {
                                clipMode -> ls.indices.any { t -> ls[t].pending == index }
                                open -> playing && !isCurrent && queuedScene == index
                                else -> queue.jumpScene == index
                            },
                            // A tap holds the scene it starts, and the menu
                            // offers the other choice.
                            onAudition = {
                                when {
                                    !open -> otherTap()
                                    // Clip mode: a scene chip launches the
                                    // column. Its clips in, every other track
                                    // out, on one tick.
                                    clipMode -> {
                                        NativeEngine.launchScene(scene.engineId)
                                        if (!openPlaying()) com.rm.acidulous.engine.EngineSync.play(0, clipMode)
                                    }
                                    // Already running: a tap means "finish the
                                    // remaining repeats and stop", and another
                                    // tap cancels that.
                                    playing && isCurrent -> NativeEngine.stopAtEnd = !stopAtEnd
                                    // Something else is running: queue this one
                                    // instead of cutting in. Tap again to
                                    // unqueue.
                                    playing -> NativeEngine.queuedScene = if (queuedScene == index) -1 else index
                                    // Stopped: start here and do what the
                                    // loop pill says. ⟳ holds this scene, and
                                    // ⇥ end plays on to the end of the song.
                                    else -> { onLoopScene(song.loopSong); com.rm.acidulous.engine.EngineSync.play(index, clipMode) }
                                }
                            },
                            // Looping a scene means repeating, so it turns ⇥
                            // end back to ⟳, as a tap on the pill does.
                            onLoopThis = {
                                if (!open) {
                                    otherTap()
                                } else {
                                    if (!song.loopSong) editor.replace(song.copy(loopSong = true))
                                    onLoopScene(true)
                                    com.rm.acidulous.engine.EngineSync.play(index, clipMode)
                                }
                            },
                            onPlayThrough = {
                                if (!open) otherTap() else { onLoopScene(false); com.rm.acidulous.engine.EngineSync.play(index, clipMode) }
                            },
                            onSettings = { bDialog(Dialog.SceneSettings(index, other = !open)) },
                            onRename = { bDialog(Dialog.RenameScene(index, other = !open)) },
                            onInsertAfter = { bEdit { it.addScene(afterIndex = index) } },
                            onDuplicate = { bEdit { it.duplicateScene(index) } },
                            onDelete = {
                                ed?.let { e ->
                                    if (!open) queue.focus(true)
                                    e.editSong { it.deleteScene(index) }
                                    note = if (open) Note(deletedScene, e.song) else Note(deletedScene, e.song, by = e)
                                }
                            },
                            onMoveLeft = { bEdit { it.moveScene(index, index - 1) } },
                            onMoveRight = { bEdit { it.moveScene(index, index + 1) } },
                            freezable = if (editable) Freeze.scene(bSong, scene.id).size else 0,
                            frozen = if (editable) bSong.tracks.count { it.clips[scene.id]?.frozen != null } else 0,
                            onFreeze = { if (!open) queue.focus(true); bDeck()?.let { onFreeze(it, Freeze.scene(bSong, scene.id)) } },
                            onThaw = { if (!open) queue.focus(true); bDeck()?.let { onThaw(it, bSong.tracks.indices.map { Freeze.Target(it, scene.id) }) } },
                        )
                    }
                    // A slim column with just "+", the scene row's height.
                    if (open && showAddScene) {
                        val addScene = { editor.editSong { it.addScene() } }
                        Box(
                            Modifier.width(ADD_SCENE_W).height(cell.sceneH).padding(vertical = 3.dp, horizontal = 2.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(1.dp, Acid.colors.lineStrong, RoundedCornerShape(6.dp))
                                .clickable(onClick = addScene)
                                .button(stringResource(Res.string.main_add_scene), onClick = addScene, keyFocus = false),
                            contentAlignment = Alignment.Center,
                        ) { Text("+", color = Acid.colors.textMid, fontSize = AcidText.body, maxLines = 1) }
                    }
                    // Past the right edge in clip mode: queue a song to mix in beside this one.
                    if (open && clipMode && showAddScene && !queue.active && queue.loading == null) OutlinedButton(
                        onClick = { dialog = Dialog.QueueSong },
                        modifier = Modifier.width(cell.cellW).height(cell.sceneH.coerceAtMost(SCENE_H * AddButtonMax)).padding(3.dp),
                        contentPadding = PaddingValues(4.dp),
                    ) { Text(stringResource(Res.string.queue_add_cell), fontSize = AcidText.label, maxLines = 1) }
                }
                bSong.tracks.forEachIndexed { trackIndex, track ->
                    Row(Modifier.rowEnd()) {
                        for (sceneIndex in sceneRange) {
                            val scene = bSong.scenes[sceneIndex]
                            val clip = track.clips[scene.id]
                            val launch = ls.getOrElse(trackIndex) { LaunchState.idle }
                            val live = when {
                                !open -> launch.playing && launch.scene == sceneIndex
                                clipMode -> launch.scene == sceneIndex
                                else -> atScene == sceneIndex
                            }
                            val sounding = if (open) playing && live else live
                            ClipCell(
                                clip = clip,
                                name = stringResource(Res.string.a11y_cell, track.name, scene.name),
                                ticksPerBar = bSong.signatureOf(scene).ticksPerBar,
                                colour = trackColour(trackIndex, track.colour),
                                playing = sounding,
                                // Whether it draws a playhead is decided in
                                // composition and rarely changes. Where the
                                // head is changes all the time and is read in
                                // the draw, so it costs no recomposition.
                                progress = if (sounding && clip != null && !clip.mute &&
                                    bSong.clipLengthTicks(scene.id, clip) > 0
                                ) {
                                    {
                                        val len = bSong.clipLengthTicks(scene.id, clip)
                                        // In clip mode, and on the other
                                        // song, each track has its own tick.
                                        val at = if (open && !clipMode) positionNow().tickInIteration
                                            else lsNow().getOrElse(trackIndex) { LaunchState.idle }.tickInCycle
                                        (at % len).toFloat() / len
                                    }
                                } else {
                                    null
                                },
                                onOpen = {
                                    if (open) {
                                        onOpenClip(trackIndex, scene.id, com.rm.acidulous.model.SongDeck.OPEN)
                                    } else if (editable) {
                                        queue.focus(true)
                                        queue.otherCopy?.let { onOpenClip(trackIndex, scene.id, it.id) }
                                    }
                                },
                                onSettings = { bDialog(Dialog.ClipSettings(trackIndex, scene.id, other = !open)) },
                                focusKey = if (open) "cell $trackIndex ${scene.id}" else "other $trackIndex ${scene.id}",
                                frozen = clip?.frozen != null,
                                stale = clip != null && Freeze.stale(bSong, scene.id, clip),
                                audioLanes = clip?.audioLaneCount() ?: 0,
                                audioStale = clip != null && !track.followsTempo() &&
                                    bSong.takeTempoDiffers(scene.id, clip),
                                clipMode = clipMode,
                                queued = clipMode && launch.pending == sceneIndex,
                                stopping = clipMode && launch.stopping && launch.scene == sceneIndex,
                                loopPhase = if (clipMode && editable) bLooper?.phaseOf(trackIndex, scene.id) else null,
                                onCancelLaunch = {
                                    val undo = bUndo.remove(trackIndex to scene.id)
                                    when {
                                        undo != null -> undo()
                                        open -> NativeEngine.cancelLaunch(trackIndex)
                                        else -> queue.cancelLaunch(trackIndex)
                                    }
                                },
                                onLaunch = {
                                    if (!open) queue.focus(true)
                                    // An empty cell, or one looping, goes to the
                                    // looper.
                                    val deckPlaying = if (open) playing else NativeEngine.deckIsPlaying(1)
                                    val undo = if (editable) bLooper?.tap(bSong, trackIndex, scene, sceneIndex, launch, deckPlaying) else null
                                    if (undo != null) {
                                        bUndo[trackIndex to scene.id] = undo
                                    } else if (clip != null) {
                                        if (open) {
                                            NativeEngine.launchClip(trackIndex, scene.engineId)
                                            // The clip first, then the transport.
                                            // start() resets the launcher, and a
                                            // waiting tap is picked up on the first
                                            // block, so the first clip you touch
                                            // sounds immediately.
                                            if (!openPlaying()) com.rm.acidulous.engine.EngineSync.play(0, clipMode)
                                        } else {
                                            queue.launchClip(trackIndex, scene.engineId)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            }
            // The divider between the two songs, naming the one that isn't
            // open, or the band between stacked songs, naming the one below
            // it. Its edge beside the focused song's block is lit.
            // [pair] is the song beside the open one, [undoOf] the song whose undo and redo
            // a header shows (deck B's on the second screen), and [put] opens the drop's window.
            val pairDivider: @Composable (pair: Song, band: Boolean, size: Dp, undoOf: SongEditor?, put: (Dialog) -> Unit) -> Unit = { pair, band, size, undoOf, put ->
                val namesOpen = band && openSlot == 1
                val focusSlot = if (queue.focusQueued) otherSlot else openSlot
                DeckDivider(
                    song = if (namesOpen) song else pair,
                    dirty = if (namesOpen) editor.dirty else otherEditor?.dirty == true,
                    otherName = pair.name, otherDirty = otherEditor?.dirty == true, leads = if (namesOpen) !queue.handedOver else queue.handedOver,
                    height = size, band = band,
                    focusLeft = focusSlot == 0, focusRight = focusSlot == 1,
                    queued = queue.queued != null, handedOver = queue.handedOver,
                    onHandOver = { bars -> queue.handOver(bars) },
                    onSave = { queue.saveQueued(); note = Note(savedWord, null, 2000L) },
                    onUnload = { if (queue.queued != null) queue.unload() else queue.unloadPlayingOut() },
                    openName = song.name.ifEmpty { untitled },
                    onDrop = { queuedSong -> put(Dialog.Drop(queuedSong, if (queuedSong) pair.name else song.name.ifEmpty { untitled })) },
                    header = undoOf != null, undoOf = undoOf,
                    menuOpen = if (undoOf != null) deckBMenu else deckMenu,
                )
            }
            val divider: @Composable (band: Boolean, size: Dp) -> Unit = { band, size ->
                if (kept != null) pairDivider(kept, band, size, null) { dialog = it }
            }
            // Deck B's tab on the second screen builds this same block for place B, with
            // the band naming its song as its header.
            val deckBHost = if (!bottomB) null else DeckBHost(
                if (other == null) null else if (openSlot == 1) song else other,
                { bottomDialog = Dialog.QueueSong },
                { dialogHost(bottomDialog) { bottomDialog = it } },
                { h -> if (other != null) pairDivider(other, true, h, bEditor) { bottomDialog = it } },
            ) { m -> songBlock(1, m) }
            SideEffect { com.rm.acidulous.AppState.deckB.value = deckBHost }
            // A place left empty when a song unloads: a band to queue the
            // next song into it, which slides shut after a few bars.
            val bandSlot = vacant.takeIf { it >= 0 && !hasSong(it) && kept == null && !bottomB }
            // [side] is the band between blocks side by side, whose width slides: its words keep
            // the open band's width and are cut off, rather than wrapping a letter a line.
            val emptyBand: @Composable (Modifier, Boolean) -> Unit = { m, side ->
                Box(
                    m.clipToBounds().background(Acid.colors.panelAlt)
                        .clickable { dialog = Dialog.QueueSong }
                        .button(stringResource(Res.string.queue_slot), onClick = { dialog = Dialog.QueueSong }, keyFocus = false),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(Res.string.queue_slot), color = Acid.colors.textMid, fontSize = AcidText.label,
                        maxLines = 4, overflow = TextOverflow.Clip, textAlign = TextAlign.Center,
                        modifier = (if (side) Modifier.requiredWidth(DIVIDER_MIN) else Modifier).padding(4.dp),
                    )
                }
            }
            // Scene and track scrolls by engine deck, so they stay with the song whichever slot it's in.
            val deckH = arrayOf(hScroll, otherScroll)
            val deckV = arrayOf(vScroll, otherVScroll)
            if (stack) {
                // One above the other, each song's block scrolling both ways
                // on its own, the band with the other song's name between.
                // Each place's height slides when a song comes or goes.
                val addH = cell.cellH.coerceAtMost(CELL_H * AddButtonMax)
                fun need(slot: Int): Float {
                    val s = (if (!hasSong(slot)) null else if (slot == openSlot) song else other) ?: return 0f
                    val add = if (slot == openSlot || otherEditor != null) addH else 0.dp
                    return (cell.sceneH + cell.cellH * s.tracks.size + add + (if (slot == 1) StackBottomRoom else 0.dp)).value
                }
                val gridDp = with(LocalDensity.current) { gridH.toDp().value }
                val band = DECK_BAND_H.value
                val targets: Pair<Float, Float>? = when {
                    gridH <= 0 -> null
                    kept != null -> stackHeights(gridDp, band, need(0), need(1))
                    bandSlot == 0 -> band to (gridDp - band)
                    bandSlot == 1 -> (gridDp - band) to band
                    soleSlot == 0 -> gridDp to 0f
                    else -> 0f to gridDp
                }
                // Animated by deck, so a song keeps its height when its slot is renumbered (see SongQueue.settle).
                val slide = androidx.compose.animation.core.tween<Dp>(SLOT_SLIDE_MS)
                fun target(deck: Int) = ((if (queue.slotOf(deck) == 0) targets?.first else targets?.second) ?: 0f).dp
                val deckHeight = arrayOf(
                    androidx.compose.animation.core.animateDpAsState(target(0), slide),
                    androidx.compose.animation.core.animateDpAsState(target(1), slide),
                )
                Column(Modifier.fillMaxSize()) {
                    for (slot in 0..1) {
                        val deck = queue.deckIn(slot)
                        val h = deckHeight[deck].value
                        if (slot == 1 && kept != null) divider(true, DECK_BAND_H)
                        key(deck) {
                            if (hasSong(slot)) {
                                val place = Modifier.fillMaxWidth().then(if (targets != null) Modifier.height(h) else Modifier.weight(1f))
                                val scenes = when {
                                    talkBack && slot == openSlot -> Modifier
                                    stacked -> Modifier.fadeEnd(deckH[deck]).horizontalScrollWithBar(deckH[deck])
                                    else -> Modifier.horizontalScrollWithBar(deckH[deck])
                                }
                                Column(place.verticalScrollWithBar(deckV[deck]).onTouch { queue.focus(queue.playingDeck != deck) }) {
                                    Row { songBlock(slot, scenes) }
                                    if (kept != null && slot == 1) Spacer(Modifier.height(StackBottomRoom))
                                }
                            } else if (h > 0.5.dp) {
                                emptyBand(Modifier.fillMaxWidth().height(h), false)
                            }
                        }
                    }
                }
            } else {
                // Two songs: slot 0's block, the divider, slot 1's block, all
                // scrolling together. On a phone a block fills most of the
                // width, so the next one peeks in.
                val blockMin = if (large || gridW <= 0) 0.dp else with(LocalDensity.current) { (gridW * PhoneBlockShare).toDp() }
                val tall = cell.sceneH + cell.cellH * (maxOf(song.tracks.size, kept?.tracks?.size ?: 0) + 1)
                val bandW by androidx.compose.animation.core.animateDpAsState(
                    if (bandSlot != null) DIVIDER_MIN else 0.dp, androidx.compose.animation.core.tween(SLOT_SLIDE_MS),
                )
                // Which place the band shows in while it slides shut.
                var lastBand by remember { mutableIntStateOf(-1) }
                if (bandSlot != null) lastBand = bandSlot
                val sideScenes = (0..1).map { deck ->
                    when {
                        kept == null -> if (talkBack) Modifier else Modifier.horizontalScrollWithBar(deckH[deck])
                        split -> Modifier.fadeEnd(deckH[deck]).horizontalScrollWithBar(deckH[deck])
                        else -> Modifier
                    }
                }
                // Side by side (see deckSplit), each block in half the width scrolling its own scenes.
                Row(if (kept == null || split) Modifier.fillMaxWidth() else Modifier.horizontalScrollWithBar(pairScroll)) {
                    for (slot in 0..1) {
                        val deck = queue.deckIn(slot)
                        if (slot == 1 && kept != null) divider(false, tall)
                        key(deck) {
                            if (hasSong(slot)) {
                                val place = (if (kept == null || split) Modifier.weight(1f) else Modifier)
                                    .then(if (kept != null && slot == 1) Modifier.widthIn(min = blockMin) else Modifier)
                                Row(place.onTouch { queue.focus(queue.playingDeck != deck) }) {
                                    songBlock(slot, if (split) Modifier.weight(1f).then(sideScenes[deck]) else sideScenes[deck])
                                }
                            } else if (lastBand == slot && bandW > 0.5.dp) {
                                emptyBand(Modifier.width(bandW).height(tall), true)
                            }
                        }
                    }
                }
            }
        }
        }
        }, panel = {
        if (showMixer) {
            // The tabs run across the top of the panel. The perform pages get the
            // mixer's height so switching doesn't move the grid, unless the line
            // above has been dragged, then every page fills the panel.
            val density = androidx.compose.ui.platform.LocalDensity.current
            // On a square screen the mixer gets a ceiling, otherwise its strips
            // take most of the screen. The strips shorten their faders to fit
            // the room they're given.
            val mixerCap = if (shape == ScreenShape.Square) {
                with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } * SquareMixerShare
            } else {
                Dp.Unspecified
            }
            // The dragged share, live while the finger is down and saved when it lifts.
            var liveSplit by remember { mutableFloatStateOf(0f) }
            var panelPx by remember { mutableIntStateOf(0) }
            val share = if (liveSplit > 0f) liveSplit else UiPrefs.mixerSplit
            val splitH = if (share > 0f && areaPx > 0 && !fillPanel) {
                with(density) { (clampMixerSplit(share, areaPx, minGridPx) * areaPx).toDp() }
            } else {
                Dp.Unspecified
            }
            val stretch = fillPanel || splitH != Dp.Unspecified
            // Grouped so TalkBack reads the tabs, then the page, instead of
            // mixing them.
            Column(
                Modifier.fillMaxWidth().background(Acid.colors.panelAlt)
                    .then(
                        if (splitH != Dp.Unspecified) Modifier.height(splitH)
                        else if (mixerCap != Dp.Unspecified) Modifier.heightIn(max = mixerCap) else Modifier,
                    )
                    .onSizeChanged { panelPx = it.height }
                    .together(),
            ) {
                PanelSplitHandle(
                    onStart = { liveSplit = if (UiPrefs.mixerSplit > 0f) UiPrefs.mixerSplit else panelPx.toFloat() / areaPx.coerceAtLeast(1) },
                    onDrag = { dy -> liveSplit = clampMixerSplit(liveSplit - dy / areaPx.coerceAtLeast(1), areaPx, minGridPx) },
                    onEnd = { if (liveSplit > 0f) UiPrefs.chooseMixerSplit(liveSplit); liveSplit = 0f },
                    onReset = { liveSplit = 0f; UiPrefs.chooseMixerSplit(0f) },
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp).together().semantics { traversalIndex = -1f },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    stringArrayResource(Res.array.main_panel_pages).forEachIndexed { i, label ->
                        PanelTab(label, panelPage == i, Modifier.weight(1f)) { panelPage = i }
                    }
                }
                val pageModifier = Modifier.fillMaxWidth()
                    .then(if (stretch) Modifier.weight(1f) else Modifier.height(if (panelH == Dp.Unspecified) PERFORM_H else panelH))
                    .together()
                // The mixer and live page show the focused song; hold and pad the song notes are played on.
                val focusedDeck = if (focusOther) queue.queuedDeck ?: queue.openDeck else queue.openDeck
                val played = com.rm.acidulous.AppState.playedDeck
                val playedSong = played.shownSong() ?: song
                val playedEditor = played.editor ?: editor
                // CrossfaderRow under the panel shows whenever the crossfader does (SongQueue.showsCrossfader).
                CompositionLocalProvider(LocalCrossfaderRow provides queue.showsCrossfader) {
                when (panelPage) {
                    1 -> CompositionLocalProvider(LocalSongDeck provides played) { HoldPage(playedSong, playedEditor, performTrack, performState, pageModifier) }
                    2 -> CompositionLocalProvider(LocalSongDeck provides played) { PadPage(playedSong, playedEditor, performTrack, performState, pageModifier) }
                    3 -> CompositionLocalProvider(LocalSongDeck provides focusedDeck) { LivePage(fSong, fEditor, playing, atScene, pageModifier) }
                    else -> CompositionLocalProvider(LocalSongDeck provides focusedDeck) {
                        MixerPanel(
                            fSong, fEditor, rackPeaks, masterPeak, clickOn, onClick,
                            Modifier.fillMaxWidth().then(if (stretch) Modifier.weight(1f) else Modifier)
                                .onSizeChanged { if (!stretch) panelH = with(density) { it.height.toDp() } }.together(),
                            rows = false,
                            tall = stretch,
                            setStrips = true,
                        )
                    }
                }
                }
            }
        }
        })

        if (showsXf && !xfInStatus) CrossfaderRow(queue, song.name)
        // In landscape the pills are in the header and this is just the
        // readout, with the bar behind it so it doesn't read as part of the
        // grid.
        if (landscape) {
            Column(
                Modifier.fillMaxWidth().background(Acid.colors.bar)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) { readoutSlot() }
        } else {
            footerSlot()
        }
    }
    // The messages float over the screen, so showing one moves nothing. The box is only as big
    // as the messages, so touches outside it reach what's below.
    Column(
        Modifier.offset { androidx.compose.ui.unit.IntOffset(0, noticeY) }.fillMaxWidth()
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } },
    ) {
        note?.let { n ->
            // An undo is only offered while the song is as the edit left it.
            val by = n.by ?: editor
            val undoable = n.after != null && n.after == by.song && by.canUndoSong()
            if (n.after == null || undoable) NoticeLine(
                n.text, { note = null },
                action = if (undoable) stringResource(Res.string.main_note_undo) to { by.undoSong(); note = null } else null,
            )
        }
        if (lostKeys.first > 0) {
            NoticeLine(pluralStringResource(Res.plurals.mods_lost_key, lostKeys.first, lostKeys.first), { lostKeys = 0 to lostKeys.second })
        }
    }
    }

    // --- Dialogs ------------------------------------------------------------------------------
    UnloadSaveDialog(queue)
    dialogHost(dialog) { dialog = it }
    exportState?.let { ExportDialog(it, onCancel = onExportCancel, onDismiss = onExportDismiss, onShare = onShareExport) }
}

/** The line under the header: [after] is the song once the edit it can undo was made, null for a plain message. */
private class Note(val text: String, val after: Song?, val ms: Long = NOTICE_MS, val by: SongEditor? = null)

private sealed class Dialog {
    /** A window on one song of the grid: [other] for the song on the other deck. */
    interface OfSong { val other: Boolean }
    data class SceneSettings(val index: Int, override val other: Boolean = false) : Dialog(), OfSong
    data class ClipSettings(val track: Int, val sceneId: String, override val other: Boolean = false) : Dialog(), OfSong
    data class PickMachine(val track: Int?, override val other: Boolean = false) : Dialog(), OfSong // null = new track
    data class RenameTrack(val index: Int, override val other: Boolean = false) : Dialog(), OfSong
    data class RenameScene(val index: Int, override val other: Boolean = false) : Dialog(), OfSong
    data class TrackSettings(val index: Int, override val other: Boolean = false) : Dialog(), OfSong
    object Tempo : Dialog()
    object Songs : Dialog()
    object QueueSong : Dialog()
    object QueueChange : Dialog()
    object Sets : Dialog()
    /** Song [name] queued by hand while a set plays: skip the set's next song, or come back to it. */
    class HandQueue(val name: String) : Dialog()
    object SaveAs : Dialog()
    object Rename : Dialog()
    /** Load or New asked while the song has unsaved changes; [then] carries on. */
    class SaveFirst(val then: () -> Unit) : Dialog()
    /** [name] is a saved song already; [then] writes over it. */
    class Replace(val name: String, val then: () -> Unit) : Dialog()
    object NewSong : Dialog()
    object Midi : Dialog()
    object Help : Dialog()
    object Quantise : Dialog()
    /** Where the dropped song's clips stop: [queuedSong] or the open one, called [name]. */
    class Drop(val queuedSong: Boolean, val name: String) : Dialog()
}

/**
 * Right off the end of a row of the grid wraps back to its start (see
 * KeyHub.moveFocus), rather than on to whatever is further right on another row.
 */
private fun Modifier.rowEnd(): Modifier = focusProperties {
    onExit = { if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Right) cancelFocusChange() }
}.focusGroup()

@Composable
private fun SceneHeader(
    index: Int, name: String, repeat: Int, bars: Int, hasTempo: Boolean,
    rampMark: String? = null,
    /** How far through it is, read as the bar draws; null when it isn't playing. */
    progress: (() -> Float)?, repeatIdx: Int?, holding: Boolean, finishing: Boolean, queued: Boolean,
    onAudition: () -> Unit, onLoopThis: () -> Unit, onPlayThrough: () -> Unit,
    onSettings: () -> Unit, onRename: () -> Unit, onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit, onDelete: () -> Unit, onMoveLeft: () -> Unit, onMoveRight: () -> Unit,
    /** First or last in the song, where the move that way is left out. */
    isFirst: Boolean = false, isLast: Boolean = false,
    /** How many clips in this scene could be frozen, and how many already are. */
    freezable: Int, frozen: Int,
    onFreeze: () -> Unit, onThaw: () -> Unit,
) {
    val cell = LocalSongCell.current
    var menu by remember { mutableStateOf(false) }
    val pulse = pulseWhile(finishing || queued, 1f, 0.25f, 520, "finishing")
    Box(
        Modifier
            .width(cell.cellW).height(cell.sceneH).padding(3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    // Both pending states pulse, so a scene about to end or
                    // start isn't mistaken for a settled one.
                    finishing -> Acid.colors.green.copy(alpha = pulse)
                    queued -> Acid.colors.sceneQueued.copy(alpha = pulse)
                    progress != null -> Acid.colors.green
                    else -> Acid.colors.control
                },
            )
            .onRightClick { menu = true }
            .combinedClickable(onClick = onAudition, onLongClick = { menu = true })
            .holdMark()
            .button(
                listOfNotNull(
                    stringResource(Res.string.a11y_scene, index + 1, name),
                    pluralStringResource(Res.plurals.a11y_cell_bars, bars, bars),
                    pluralStringResource(Res.plurals.a11y_scene_repeats, repeat, repeat),
                    if (hasTempo) stringResource(Res.string.a11y_scene_tempo) else null,
                    if (rampMark != null) stringResource(Res.string.a11y_scene_ramp) else null,
                ).joinToString(stringResource(Res.string.list_separator)),
                when {
                    finishing -> stringResource(Res.string.a11y_scene_finishing)
                    queued -> stringResource(Res.string.a11y_queued)
                    holding -> stringResource(Res.string.a11y_scene_looping)
                    progress != null -> stringResource(Res.string.a11y_playing)
                    else -> null
                },
                listOf(action(stringResource(Res.string.a11y_scene_menu)) { menu = true }),
            ),
    ) {
        if (progress != null) {
            val fill = Acid.colors.sceneProgress
            Box(
                Modifier.fillMaxSize().drawBehind {
                    drawRect(fill, size = androidx.compose.ui.geometry.Size(size.width * progress().coerceIn(0f, 1f), size.height))
                },
            )
        }
        Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text(
                // The loop mark goes on the scene being held.
                when {
                    finishing -> "${index + 1} $name ■"
                    queued -> "${index + 1} $name →"
                    holding -> "${index + 1} $name ⟳"
                    else -> "${index + 1} $name"
                },
                color = Acid.colors.text, fontSize = AcidText.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("×$repeat ").append(stringResource(Res.string.main_bars_short, bars))
                    if (hasTempo) append(" ♩")
                    if (rampMark != null) append(" $rampMark")
                    if (repeatIdx != null) append(" ").append(stringResource(Res.string.main_repeat_short, repeatIdx + 1))
                },
                color = Acid.colors.textMid, fontSize = AcidText.caption, fontFamily = FontFamily.Monospace,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // A scrollbar, since twelve items is taller than a phone held sideways.
        // See ui/Scrollbar.kt.
        val menuScroll = rememberScrollState()
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ScaledMenu(menuScroll) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_loop_this_scene)) }, onClick = { menu = false; onLoopThis() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_play_on)) }, onClick = { menu = false; onPlayThrough() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_settings)) }, onClick = { menu = false; onSettings() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_rename)) }, onClick = { menu = false; onRename() })
                if (freezable > 0) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.main_freeze_scene, freezable)) }, onClick = { menu = false; onFreeze() })
                }
                if (frozen > 0) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.main_thaw_scene, frozen)) }, onClick = { menu = false; onThaw() })
                }
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_insert_after)) }, onClick = { menu = false; onInsertAfter() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_duplicate)) }, onClick = { menu = false; onDuplicate() })
                if (!isFirst) DropdownMenuItem(text = { Text(stringResource(Res.string.main_move_left)) }, onClick = { menu = false; onMoveLeft() })
                if (!isLast) DropdownMenuItem(text = { Text(stringResource(Res.string.main_move_right)) }, onClick = { menu = false; onMoveRight() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_delete)) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun TrackHeader(
    /**
     * Glows when this track costs a big share of a block while the engine is
     * late.
     */
    hot: Boolean = false,
    name: String, machine: String, colour: Color,
    onChangeMachine: () -> Unit, onRename: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit,
    freezable: Int, frozen: Int, onFreeze: () -> Unit, onThaw: () -> Unit,
    /** The track's settings, from a tap on the header or from the menu. */
    onSettings: () -> Unit = {},
) {
    val cell = LocalSongCell.current
    var menu by remember { mutableStateOf(false) }
    // A slow fade in and out instead of a blink, so it reads as a state and not
    // an alarm. It never stops anything.
    val glow = pulseWhile(hot, 0.18f, 0.42f, 900, "hot")
    Box(
        Modifier
            .width(cell.trackW).height(cell.cellH).padding(3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (hot) Acid.colors.red.copy(alpha = glow) else Acid.colors.control)
            .onRightClick { menu = true }
            .combinedClickable(onClick = onSettings, onLongClick = { menu = true })
            .holdMark()
            .button(
                stringResource(Res.string.a11y_track, name, machine),
                if (hot) stringResource(Res.string.a11y_track_hot) else null,
                listOf(action(stringResource(Res.string.a11y_track_menu)) { menu = true }),
            ),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(if (hot) Acid.colors.red else colour))
        Column(Modifier.padding(start = 10.dp, top = 4.dp, end = 4.dp)) {
            Text(name, color = Acid.colors.text, fontSize = AcidText.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(machine, color = Acid.colors.textMid, fontSize = AcidText.caption, maxLines = 1)
        }
        // A scrollbar, since freeze and thaw come and go and the height depends
        // on the song. See ui/Scrollbar.kt.
        val menuScroll = rememberScrollState()
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ScaledMenu(menuScroll) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_change_machine)) }, onClick = { menu = false; onChangeMachine() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_settings)) }, onClick = { menu = false; onSettings() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_rename)) }, onClick = { menu = false; onRename() })
                if (freezable > 0) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.main_freeze_track, freezable)) }, onClick = { menu = false; onFreeze() })
                }
                if (frozen > 0) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.main_thaw_track, frozen)) }, onClick = { menu = false; onThaw() })
                }
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_duplicate)) }, onClick = { menu = false; onDuplicate() })
                DropdownMenuItem(text = { Text(stringResource(Res.string.main_delete)) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun ClipCell(
    clip: com.rm.acidulous.model.Clip?, ticksPerBar: Int, colour: Color, playing: Boolean,
    /** Its track and scene, for TalkBack: "Drums, Intro". */
    name: String = "",
    /**
     * How far through its own loop this clip is, 0..1, or null when silent.
     *
     * A lambda read in the draw phase. As a plain Float it changed on every
     * position update and every visible cell recomposed and re-laid out, on the
     * same cores the audio thread needs. Deferred like this, a moving playhead
     * only costs a redraw.
     */
    progress: (() -> Float)?,
    onOpen: () -> Unit, onSettings: () -> Unit,
    /** Unique on the screen, so focus comes back here from the editor. */
    focusKey: String = "",
    frozen: Boolean = false,
    /** Frozen, but at another tempo or edited since, so the machine is playing after all. */
    stale: Boolean = false,
    /** How many tape lanes hold a recording here, and whether any is off-tempo. */
    audioLanes: Int = 0,
    audioStale: Boolean = false,
    clipMode: Boolean = false,
    /** Waiting to start, or playing but asked to stop. */
    queued: Boolean = false,
    stopping: Boolean = false,
    onLaunch: () -> Unit = {},
    /** Where this cell's loop is, if it's being recorded. See Looper. */
    loopPhase: Looper.Phase? = null,
    onCancelLaunch: () -> Unit = {},
) {
    // pointerInput keeps the lambdas it was built with, so they're read through
    // rememberUpdatedState, otherwise a cell would launch whatever it held when
    // first composed.
    val cell = LocalSongCell.current
    val launchNow by rememberUpdatedState(onLaunch)
    val cancelNow by rememberUpdatedState(onCancelLaunch)
    val openNow by rememberUpdatedState(onOpen)
    val settingsNow by rememberUpdatedState(onSettings)
    val doubleTapMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var lastTap by remember { mutableStateOf(0L) }
    val pulse = pulseWhile(loopPhase == Looper.Phase.Open || queued || stopping, 1f, 0.3f, 520, "queuedclip")
    val recording = loopPhase == Looper.Phase.Open || loopPhase == Looper.Phase.Overdub
    // What TalkBack says: which cell, what's in it, and what it's doing.
    val said = listOfNotNull(
        name,
        if (clip == null) stringResource(Res.string.a11y_cell_empty)
        else pluralStringResource(Res.plurals.a11y_cell_bars, clip.bars, clip.bars),
        if (clip?.playMode == com.rm.acidulous.model.PlayMode.OneShot) stringResource(Res.string.a11y_cell_once) else null,
        if (clip?.mute == true) stringResource(Res.string.a11y_cell_muted) else null,
        if (frozen) stringResource(if (stale) Res.string.a11y_cell_stale else Res.string.a11y_cell_frozen) else null,
        if (audioLanes > 0) pluralStringResource(Res.plurals.a11y_cell_takes, audioLanes, audioLanes) else null,
    ).joinToString(stringResource(Res.string.list_separator))
    val doing = when {
        recording -> stringResource(Res.string.a11y_looping)
        queued -> stringResource(Res.string.a11y_queued)
        stopping -> stringResource(Res.string.a11y_stopping)
        playing -> stringResource(Res.string.a11y_playing)
        else -> null
    }
    val a11yActions = listOfNotNull(
        action(stringResource(Res.string.a11y_clip_settings)) { settingsNow() },
        if (clipMode && clip != null) action(stringResource(Res.string.a11y_open_editor)) { openNow() } else null,
    )
    val edge = when {
        loopPhase == Looper.Phase.Open -> Acid.colors.red.copy(alpha = pulse)
        loopPhase == Looper.Phase.Overdub -> Acid.colors.red
        queued -> Acid.colors.sceneQueued.copy(alpha = pulse)
        stopping -> Acid.colors.red.copy(alpha = pulse)
        playing -> colour
        else -> Acid.colors.line
    }
    Box(
        Modifier
            .width(cell.cellW).height(cell.cellH).padding(3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Acid.colors.card)
            .border(if (queued || stopping || recording) 2.dp else 1.dp, edge, RoundedCornerShape(6.dp))
            .keepsFocus(focusKey)
            .then(
                if (clipMode) {
                    // A tap launches and a double tap edits. A double-tap
                    // handler would make Compose delay every tap by the
                    // double-tap timeout, so instead the launch goes out on the
                    // first tap and the second tap undoes it: queue, unqueue,
                    // open. A double tap ends up changing nothing and opening
                    // the editor.
                    Modifier.onRightClick { settingsNow() }.pointerInput(clipMode) {
                        detectTapGestures(
                            onLongPress = { settingsNow() },
                            onTap = {
                                val now = System.currentTimeMillis()
                                if (now - lastTap <= doubleTapMs) {
                                    lastTap = 0L
                                    cancelNow()
                                    openNow()
                                } else {
                                    lastTap = now
                                    launchNow()
                                }
                            },
                        )
                    }
                } else {
                    Modifier.onRightClick(onSettings).combinedClickable(onClick = onOpen, onLongClick = onSettings)
                },
            )
            // A tap launches in the launcher, which the gesture detector
            // doesn't tell TalkBack or the keys, so the click is declared
            // here, and it's the keys' focus stop. In song mode the
            // clickable above is.
            .button(said, doing, a11yActions, onClick = if (clipMode) ({ launchNow() }) else null, keyFocus = clipMode),
    ) {
        if (clip == null) {
            Text("+", color = Acid.colors.textFaint, fontSize = 18.sp, modifier = Modifier.align(Alignment.Center))
        } else {
            ClipThumbnail(clip, ticksPerBar, colour, Modifier.fillMaxSize())
            // A clip shorter than its scene comes round more than once, so the
            // scene's progress bar can't show it.
            if (progress != null) {
                // One draw and no layout: the shade behind the played part and
                // the line at its head, from a value read here.
                val overlay = Acid.colors.overlay
                val head = Acid.colors.accent
                Box(
                    Modifier.matchParentSize().drawBehind {
                        val at = progress().coerceIn(0f, 1f)
                        drawRect(overlay, size = Size(size.width * at, size.height))
                        val x = (size.width - 6.dp.toPx()) * at
                        drawRect(head, topLeft = Offset(x, 0f), size = Size(2.dp.toPx(), size.height))
                    },
                )
            }
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append(stringResource(Res.string.main_bars_short, clip.bars))
                    if (clip.playMode == com.rm.acidulous.model.PlayMode.OneShot) append(" " + stringResource(Res.string.main_clip_once_short))
                    if (clip.mute) append(" " + stringResource(Res.string.main_clip_mute_short))
                    // How many takes are layered here, in amber when one was
                    // recorded at another tempo and the track isn't following it.
                    if (audioLanes > 0) {
                        append(" ")
                        withStyle(
                            androidx.compose.ui.text.SpanStyle(
                                color = if (audioStale) Acid.colors.accent else Acid.colors.teal,
                            ),
                        ) { append("\u266A$audioLanes") }
                    }
                },
                color = Acid.colors.textHi, fontSize = 9.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
            )
            // A frozen clip plays audio, not notes. It gets a corner mark since
            // the notes in it haven't changed.
            if (frozen) {
                Text(
                    // U+FE0E asks for the text form of the snowflake. Without
                    // it Android draws the blue emoji and the teal/amber
                    // colours are lost.
                    "\u2744\uFE0E", color = if (stale) Acid.colors.accent else Acid.colors.teal, fontSize = AcidText.label,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 3.dp),
                )
            }
            // A loop being recorded is drawn over everything so the playhead
            // shading can't hide it.
            if (recording) {
                Text("\u25CF", color = Acid.colors.red, fontSize = AcidText.label, modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            if (clipMode) {
                val mark = when {
                    stopping -> "\u25A0"
                    queued -> "\u2192"
                    playing -> "\u25B6"
                    else -> ""
                }
                if (mark.isNotEmpty()) {
                    Text(
                        mark,
                        color = if (playing && !stopping) Acid.colors.green else Acid.colors.sceneQueued,
                        fontSize = AcidText.label,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = 3.dp),
                    )
                }
            }
        }
    }
}

/** "clip end", or a number of bars, as the dialog lists them. */
@Composable
internal fun quantiseLabel(bars: Int): String =
    if (bars <= 0) stringResource(Res.string.quantise_clip_end) else stringResource(Res.string.quantise_bars, bars)

/**
 * The short form, for places without room: a bottom bar pill is about 60 dp
 * wide and the readout is one ellipsised line. "end" and "4b", like the scene
 * chips.
 */
@Composable
internal fun quantiseShort(bars: Int): String =
    if (bars <= 0) stringResource(Res.string.quantise_end_short) else stringResource(Res.string.main_bars_short, bars)

/**
 * How long a tapped clip waits. 0 means the clip being replaced finishes its
 * cycle, the rest are a grid for cutting in.
 */
@Composable
private fun QuantiseDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    PlainDialog(title = stringResource(Res.string.quantise_title), onDismiss = onDismiss, dismissLabel = stringResource(Res.string.done)) {
        Section(stringResource(Res.string.quantise_clips_start), stringResource(Res.string.quantise_clips_start_note, Res.string.quantise_clips_start_note_mouse)) {
            for (bars in listOf(0, 1, 2, 4, 8)) {
                Choice(quantiseLabel(bars), bars == current) { onPick(bars); onDismiss() }
            }
        }
        // How long an empty cell records into itself when tapped.
        Section(stringResource(Res.string.quantise_loops_record)) {
            for (bars in listOf(0, 1, 2, 4, 8)) {
                Choice(if (bars == 0) stringResource(Res.string.quantise_until_tapped, Res.string.quantise_until_tapped_mouse) else pluralStringResource(Res.plurals.bars, bars, bars), bars == UiPrefs.loopBars) {
                    UiPrefs.chooseLoopBars(bars)
                    onDismiss()
                }
            }
        }
    }
}

/**
 * The corner where the scene row meets the track column. The mode switch goes
 * here: it's part of the grid but not either axis, and nowhere near anything
 * that makes a sound.
 */
@Composable
private fun ModeToggle(clipMode: Boolean, onClipMode: (Boolean) -> Unit) {
    val cell = LocalSongCell.current
    // The whole grid is built again for the other mode, which takes a frame
    // or more on a phone. So a tap shows the new mode on the button first and
    // the switch itself goes out on the frame after.
    var showing by remember { mutableStateOf<Boolean?>(null) }
    val modeNow by rememberUpdatedState(clipMode)
    val switchNow by rememberUpdatedState(onClipMode)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val shown = showing ?: clipMode
    Box(
        Modifier
            .mappable(MapTargets.action(Action.ClipMode.name))
            .width(cell.trackW).height(cell.sceneH).padding(3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (shown) Acid.colors.accentDim else Acid.colors.control)
            .clickable {
                val waiting = showing != null
                showing = !shown
                if (!waiting) scope.launch {
                    // The first frame draws the button, the second takes the switch.
                    androidx.compose.runtime.withFrameNanos { }
                    androidx.compose.runtime.withFrameNanos { }
                    val to = showing
                    showing = null
                    if (to != null && to != modeNow) switchNow(to)
                }
            }
            .button(
                stringResource(Res.string.a11y_grid_mode),
                stringResource(if (shown) Res.string.a11y_grid_clips else Res.string.a11y_grid_song),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // The same colour in both modes, the background shows which. onAccent
        // is near black and accentDim is dark olive in the dark theme, so
        // onAccent here would be unreadable.
        Text(
            stringResource(if (shown) Res.string.main_mode_clip else Res.string.main_mode_song),
            color = Acid.colors.textMid,
            fontSize = AcidText.label, maxLines = 1,
        )
    }
}

/**
 * A remember key that matches only the same instance. remember keeps the
 * first of two equal keys, so a Song key after a load or an edit that changed
 * nothing compared every note on each recomposition.
 */
private class Same(val of: Any?) {
    override fun equals(other: Any?): Boolean = other is Same && other.of === of
    override fun hashCode(): Int = 0
}

private val TRACK_W = 96.dp
/**
 * The gap either side of the song pill in the header, the same on both sides so
 * it reads as its own group. The row's normal spacing isn't enough.
 */
private val HeaderIslandGap = 16.dp

private val CELL_W = 84.dp
private val CELL_H = 56.dp
private val SCENE_H = 54.dp

/**
 * How wide a clip cell can be drawn, which limits the pinch.
 *
 * A width rather than a multiplier range, like DrumGrid's MinRow/MaxRow in
 * ui/GridMetrics.kt. Below the floor a cell isn't worth tapping. Above the
 * ceiling one clip takes a quarter of a phone. Both are dp, so they scale with
 * the interface setting.
 */
private val CellMinW = 48.dp
/** How long a notice line stays up. */
private const val NOTICE_MS = 5000L
/**
 * How far the fit can grow a cell in a desktop window, as a multiple of the
 * base size. A window no longer than [DesktopTabletMax] fits as a tablet does.
 */
private const val DesktopFitMax = 1.5f
private val DesktopTabletMax = 1440.dp
/** How much wider than tall a tablet's fitted cell can get, and the reverse. */
private const val FitAspectMax = 1.6f
/**
 * How much + track and + queue grow with the cells. They're pills, and a pill
 * the height of a tablet cell looks wrong.
 */
private const val AddButtonMax = 1.25f
/** The fit leaves a little over so the last row isn't cut off by rounding. */
private const val FitSlack = 0.98f
private val CellMaxW = 168.dp
/**
 * The ceiling on a big screen, fitted or pinched: three times the base size.
 */
private val CellMaxWLarge = 252.dp

/**
 * The four sizes the song grid is drawn at, after a pinch.
 *
 * One factor for all of them instead of one per axis like the roll, since a
 * cell is a tile and scaling one side turns it into a sliver.
 *
 * A composition local instead of four more parameters because only the four
 * cell composables below read it, same as LocalHeaderBand and
 * LocalPanelStacked.
 */
private data class SongCell(val trackW: Dp, val cellW: Dp, val cellH: Dp, val sceneH: Dp)

private val LocalSongCell = compositionLocalOf { SongCell(TRACK_W, CELL_W, CELL_H, SCENE_H) }

/** The perform page's height before the mixer has been measured, about a strip's. */
private val PERFORM_H = 320.dp

/** One of the slide-up panel's pages, as a tab across the top of the panel. */
@Composable
private fun PanelTab(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Acid.colors
    // 36 dp to touch, drawn 28.
    Box(modifier.height(36.dp).clickable(onClick = onClick).choice(label, on, tab = true), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(4.dp))
                .background(if (on) c.accent.copy(alpha = 0.25f) else c.raised),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = if (on) c.accent else c.textMid, fontSize = AcidText.label, maxLines = 1) }
    }
}

/**
 * The line between the song grid and the panel under it: drag it up or down, hold or double tap to
 * put the panel back to its own height.
 */
@Composable
private fun PanelSplitHandle(onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: () -> Unit, onReset: () -> Unit) {
    val c = Acid.colors
    Box(
        Modifier.fillMaxWidth().height(20.dp)
            .onRightClick { onReset() }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }, onLongPress = { onReset() }) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { onStart() },
                    onDragEnd = onEnd,
                    onDragCancel = onEnd,
                ) { change, dy -> change.consume(); onDrag(dy) }
            }
            .silent(),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.lineStrong)) }
}

/** How much of a square screen the mixer and the perform pages may take. */
private const val SquareMixerShare = 0.55f

/** A readout that reads its own text, so only it redraws as the numbers change. */
@Composable
private fun LiveReadout(text: () -> String, color: androidx.compose.ui.graphics.Color, size: Int) {
    BarReadout(text(), color, size = size)
}

/** m:ss, or h:mm:ss from an hour. */
private fun clock(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * A value going from [from] to [to] and back every [ms], while [on]; [from]
 * when not. An infinite transition asks for every frame for as long as it's
 * on screen, whether or not anything shows it, so one in every cell kept the
 * whole grid redrawing even when stopped.
 */
@Composable
internal fun pulseWhile(on: Boolean, from: Float, to: Float, ms: Int, label: String): Float {
    if (!on) return from
    val value by rememberInfiniteTransition(label = label).animateFloat(
        initialValue = from, targetValue = to,
        animationSpec = infiniteRepeatable(tween(ms), RepeatMode.Reverse), label = label,
    )
    return value
}

/**
 * The song grid with the panel under it, laid out in one pass. The panel takes
 * its own height and the grid the rest. With [fill] the panel takes it all.
 * Otherwise, if the grid would be left less than [minGridPx], the grid gets
 * nothing and the panel's colour fills the gap above it, so opening the panel
 * never moves anything a frame later.
 */
@Composable
private fun GridOverPanel(
    minGridPx: Int,
    fill: Boolean,
    panelColour: Color,
    modifier: Modifier,
    grid: @Composable () -> Unit,
    panel: @Composable () -> Unit,
) {
    val gap = remember { IntArray(1) }
    Layout(
        contents = listOf(grid, panel),
        modifier = modifier.drawBehind { if (gap[0] > 0) drawRect(panelColour, size = androidx.compose.ui.geometry.Size(size.width, gap[0].toFloat())) },
    ) { (grids, panels), c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val p = panels.firstOrNull()?.measure(if (fill) Constraints.fixed(w, h) else Constraints(0, w, 0, h))
        val ph = p?.height ?: 0
        val gh = if (p != null && h - ph < minGridPx) 0 else h - ph
        gap[0] = h - ph - gh
        val g = grids.map { it.measure(Constraints.fixed(w, gh.coerceAtLeast(0))) }
        layout(w, h) {
            g.forEach { it.place(0, 0) }
            p?.place(0, h - ph)
        }
    }
}

/** Moves the played track ([AppState.midiTrack]) by [by], round the ends, and returns it. */
private fun stepPlayedTrack(song: Song, by: Int): Int? {
    val n = song.tracks.size
    if (n == 0) return null
    val t = com.rm.acidulous.AppState.midiTrack
    t.value = ((t.value + by) % n + n) % n
    return t.value
}

/** How much of a phone's width each song's block takes at least, with two songs on the grid. */
private const val PhoneBlockShare = 0.88f

/** How long a song's place takes to open or close on the grid. */
private const val SLOT_SLIDE_MS = 250

/** How many bars the band for queuing a song stays where a song left. */
internal const val VACANT_BARS = 4f

/** How many bars of [signature] go by in [ms] at [tempo] (quarter notes a minute). */
internal fun barsIn(ms: Float, tempo: Float, signature: com.rm.acidulous.model.Signature): Float =
    ms * tempo.coerceAtLeast(1f) / 60_000f * PPQN / signature.ticksPerBar

/**
 * Whether two songs on a tablet go side by side, half the width each with
 * their own scene scroll: when the open song's block, the divider and the
 * other song's track names and first scene don't fit across [gridW] (dp) at
 * the base size. Wider screens keep one scroll for both, the other song
 * after the first.
 */
internal fun deckSplit(gridW: Float, scenes: Int): Boolean {
    val block = TRACK_W.value + CELL_W.value * scenes + ADD_SCENE_W.value
    return block + DIVIDER_MAX.value + TRACK_W.value + CELL_W.value > gridW
}

/**
 * The tablet fit's cell factors, width then height, for a grid [gridW] by
 * [gridH] dp. Each axis fits between the base size and [top], and neither
 * outgrows the other by more than [FitAspectMax] so a clip stays a tile.
 * With a second song ([otherScenes]) side by side ([split]), each block gets
 * half the width less the divider, the width may grow to keep up with the
 * height, and never so far that a block's track names and first scene stop
 * fitting in its half. The + scene column and the divider keep their size.
 * [stacked], each song gets the full width and half the height less the band.
 */
internal fun gridFit(
    gridW: Float, gridH: Float, top: Float, scenes: Int, otherScenes: Int?, rows: Int, split: Boolean,
    stacked: Boolean = false,
): Pair<Float, Float> {
    val trackW = TRACK_W.value
    val cellW = CELL_W.value
    val add = ADD_SCENE_W.value
    val divider = DIVIDER_MAX.value
    if (stacked && otherScenes != null) {
        val half = (gridH - DECK_BAND_H.value) / 2
        var zy = (half * FitSlack / (SCENE_H.value + CELL_H.value * (rows + 1))).coerceIn(1f, top)
        var zx = ((gridW * FitSlack - add) / (trackW + cellW * maxOf(scenes, otherScenes))).coerceIn(1f, top)
        zx = zx.coerceAtMost(zy * FitAspectMax)
        zy = zy.coerceAtMost(zx * FitAspectMax)
        return zx to zy
    }
    var zy = (gridH * FitSlack / (SCENE_H.value + CELL_H.value * (rows + 1))).coerceIn(1f, top)
    if (split && otherScenes != null) {
        val half = (gridW - divider) / 2
        val most = maxOf(scenes, otherScenes)
        // The largest factor that still shows the track names and one scene in a half.
        val firstFits = (half * FitSlack / (trackW + cellW)).coerceIn(1f, top)
        var zx = ((half * FitSlack - add) / (trackW + cellW * most)).coerceIn(1f, top)
        zx = maxOf(zx, zy / FitAspectMax).coerceAtMost(firstFits)
        zy = zy.coerceAtMost(zx * FitAspectMax)
        return zx to zy
    }
    // With a second song beside it, both blocks and the divider.
    var zx = if (otherScenes == null) (gridW * FitSlack - add) / (trackW + cellW * scenes)
        else (gridW * FitSlack - add - divider) / (trackW * 2f + cellW * (scenes + otherScenes))
    zx = zx.coerceIn(1f, top)
    zx = zx.coerceAtMost(zy * FitAspectMax)
    zy = zy.coerceAtMost(zx * FitAspectMax)
    return zx to zy
}

/**
 * The heights in dp of the two songs' blocks stacked in [gridH], with [band]
 * between them, when they'd be [needA] and [needB] tall in full. Each gets
 * half, or all it needs if that's less, and a short one leaves its spare room
 * to the other.
 */
internal fun stackHeights(gridH: Float, band: Float, needA: Float, needB: Float): Pair<Float, Float> {
    val room = (gridH - band).coerceAtLeast(0f)
    val a = minOf(needA, maxOf(room / 2, room - needB))
    val b = minOf(needB, room - a)
    return a to b
}

/** Room under the lower stacked song's last row, so its + track clears the crossfader row below. */
private val StackBottomRoom = 12.dp

/** The band between two stacked songs: name, tempo, key and the menu in one row. */
internal val DECK_BAND_H = 40.dp

/** The divider between two songs' blocks fits its text between these. */
private val DIVIDER_MIN = 52.dp
private val DIVIDER_MAX = 76.dp

/** The + scene column at the end of the scene headers. */
private val ADD_SCENE_W = 28.dp

/**
 * Fades the right edge of a sideways scroll while there's more past it, so a
 * cut-off cell reads as more to scroll and not as part of what's beside it.
 */
private fun Modifier.fadeEnd(state: ScrollState): Modifier =
    graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if (state.canScrollForward) {
                val w = minOf(FADE_END.toPx(), size.width)
                drawRect(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = size.width - w, endX = size.width),
                    topLeft = Offset(size.width - w, 0f), size = Size(w, size.height),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstOut,
                )
            }
        }

private val FADE_END = 28.dp

/** Runs [action] when a finger or the mouse goes down anywhere in it, before its children see it. [action] is kept from the first composition. */
private fun Modifier.onTouch(action: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        action()
    }
}

/** The song key as the divider shows it: "A minor", "E♭ Dorian". */
private fun keyLabel(song: Song): String? = song.key?.let { k ->
    val scale = com.rm.acidulous.model.Scales.names.getOrNull(k.scale) ?: ""
    // "Aeolian (Minor)" reads as "minor".
    val short = Regex("\\((.*)\\)").find(scale)?.groupValues?.get(1)?.lowercase() ?: scale
    "${com.rm.acidulous.model.Scales.rootName(k.root, k.scale)} $short"
}

/**
 * Between the two songs' blocks: the other song's name, bpm and key, and its
 * menu. The edge beside the focused block is lit. As a [band] between stacked
 * blocks it's one row [height] tall, lit above or below, and names the song
 * below it, which may be the open one.
 */
@Composable
private fun DeckDivider(
    song: Song, dirty: Boolean, height: Dp, focusLeft: Boolean, focusRight: Boolean,
    /** A queued song rather than one playing out. */
    queued: Boolean, handedOver: Boolean,
    onHandOver: (glideBars: Int) -> Unit, onSave: () -> Unit, onUnload: () -> Unit,
    /** The open song's name, for its drop. */
    openName: String,
    /** Drop the queued song (true) or the open one, after asking where its clips stop. */
    onDrop: (queuedSong: Boolean) -> Unit,
    band: Boolean = false,
    /** The other song's name, for its menu, when [song] is the open one (the band names the block below it). */
    otherName: String = song.name,
    otherDirty: Boolean = dirty,
    /** [song] sets the tempo, so its tempo is lit. */
    leads: Boolean = handedOver,
    /**
     * Song B's header on the second screen, a small copy of the top bar: its name (a tap
     * opens the menu), tempo, and undo and redo for [undoOf].
     */
    header: Boolean = false,
    undoOf: SongEditor? = null,
    /** Whether the menu is open, for a caller that keeps it across layouts. */
    menuOpen: androidx.compose.runtime.MutableState<Boolean>? = null,
) {
    val ownMenu = remember { mutableStateOf(false) }
    var menu by (menuOpen ?: ownMenu)
    val accent = Acid.colors.accent
    val name = if (dirty) "${song.name} •" else song.name
    val tempoColour = if (leads) Acid.colors.accent else Acid.colors.textMid
    val menuItems: @Composable () -> Unit = {
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!handedOver) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.deck_hand_over)) }, onClick = { menu = false; onHandOver(0) })
                for (n in com.rm.acidulous.model.ChangeSettings.GLIDE_BARS.filter { it > 0 }) DropdownMenuItem(
                    text = { Text(stringResource(Res.string.deck_hand_over_glide, pluralStringResource(Res.plurals.bars, n, n))) },
                    onClick = { menu = false; onHandOver(n) },
                )
            }
            DropdownMenuItem(text = { Text(stringResource(Res.string.deck_drop, otherName)) }, onClick = { menu = false; onDrop(true) })
            DropdownMenuItem(text = { Text(stringResource(Res.string.deck_drop, openName)) }, onClick = { menu = false; onDrop(false) })
            if (otherDirty) DropdownMenuItem(text = { Text(stringResource(Res.string.deck_save)) }, onClick = { menu = false; onSave() })
            DropdownMenuItem(text = { Text(stringResource(Res.string.queue_unload)) }, onClick = { menu = false; onUnload() })
            // The set's recording, also in the sets window.
            DropdownMenuItem(
                text = { Text(stringResource(if (SetRecorder.recording) Res.string.set_record_stop else Res.string.set_record)) },
                onClick = { menu = false; SetRecorder.toggle() },
            )
        }
    }
    if (header) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
            // The top bar's pills at its width, narrower before the name runs out of room.
            val pill = if (maxWidth >= 220.dp) BarAnchor else 36.dp
            val tempo = maxWidth >= 180.dp
            val glyph = with(LocalDensity.current) { (height * 0.6f).toSp() }
            Row(
                Modifier.fillMaxSize().drawBehind {
                    if (focusRight) drawRect(accent, topLeft = Offset(0f, size.height - 2.dp.toPx()), size = Size(size.width, 2.dp.toPx()))
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                        .then(if (queued) Modifier.clickable { menu = true } else Modifier)
                        .button(stringResource(Res.string.a11y_deck_menu, otherName), onClick = if (queued) ({ menu = true }) else null, keyFocus = false)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Like the top bar's "file ▾": the name, then the mark of its menu.
                    Box(Modifier.weight(1f, fill = false)) {
                        Text(
                            if (queued) "$name ▾" else name,
                            color = Acid.colors.textHi, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        menuItems()
                    }
                    if (tempo) Text("%.1f".format(song.tempo), color = tempoColour, fontSize = AcidText.caption, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
                }
                if (undoOf != null) {
                    BarButton(
                        "\u21B6", Modifier.width(pill).fillMaxHeight(), enabled = undoOf.canUndoSong(),
                        description = stringResource(Res.string.a11y_undo), icon = BarIcon.Undo, iconSize = glyph,
                    ) { undoOf.undoSong() }
                    BarButton(
                        "\u21B7", Modifier.width(pill).fillMaxHeight(), enabled = undoOf.canRedoSong(),
                        description = stringResource(Res.string.a11y_redo), icon = BarIcon.Redo, iconSize = glyph,
                    ) { undoOf.redoSong() }
                }
            }
        }
        return
    }
    if (band) {
        Row(
            Modifier.fillMaxWidth().height(height).background(Acid.colors.panelAlt).drawBehind {
                val w = 2.dp.toPx()
                if (focusLeft) drawRect(accent, size = Size(size.width, w))
                if (focusRight) drawRect(accent, topLeft = Offset(0f, size.height - w), size = Size(size.width, w))
            }
                .then(if (queued) Modifier.clickable { menu = true } else Modifier)
                .button(stringResource(Res.string.a11y_deck_menu, otherName), onClick = if (queued) ({ menu = true }) else null, keyFocus = false)
                .padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(name, color = Acid.colors.text, fontSize = AcidText.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("%.1f".format(song.tempo), color = tempoColour, fontSize = AcidText.caption, fontFamily = FontFamily.Monospace, maxLines = 1)
            keyLabel(song)?.let { Text(it, color = Acid.colors.textMid, fontSize = AcidText.caption, maxLines = 1) }
            if (queued) Box(
                Modifier.width(44.dp).fillMaxHeight().padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Acid.colors.raised),
                contentAlignment = Alignment.Center,
            ) {
                Text("▾", color = Acid.colors.accent, fontSize = 20.sp)
                menuItems()
            }
        }
        return
    }
    Box(
        Modifier.widthIn(min = DIVIDER_MIN, max = DIVIDER_MAX).width(IntrinsicSize.Max).height(height).background(Acid.colors.panelAlt).drawBehind {
            val w = 2.dp.toPx()
            if (focusLeft) drawRect(accent, size = Size(w, size.height))
            if (focusRight) drawRect(accent, topLeft = Offset(size.width - w, 0f), size = Size(w, size.height))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(4.dp))
                .then(if (queued) Modifier.clickable { menu = true } else Modifier)
                .button(stringResource(Res.string.a11y_deck_menu, song.name), onClick = if (queued) ({ menu = true }) else null, keyFocus = false),
        ) {
            Text(name, color = Acid.colors.text, fontSize = AcidText.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "%.1f".format(song.tempo),
                color = tempoColour,
                fontSize = AcidText.caption, fontFamily = FontFamily.Monospace, maxLines = 1,
            )
            keyLabel(song)?.let { Text(it, color = Acid.colors.textMid, fontSize = AcidText.caption, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            // The menu's mark, sized to tap though the whole column opens it.
            if (queued) Box(
                Modifier.padding(top = 6.dp).fillMaxWidth().height(36.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Acid.colors.raised),
                contentAlignment = Alignment.Center,
            ) {
                Text("▾", color = Acid.colors.accent, fontSize = 20.sp)
                // In the mark's box so the menu opens beside it, not at the divider's top or bottom edge.
                menuItems()
            }
        }
    }
}

/** The song block is being drawn on the second screen, so its windows open there. */
private val LocalDeckBottom = androidx.compose.runtime.compositionLocalOf { false }

/**
 * The second screen's deck B tab: place B's song block, built by [MainScreen] and drawn here
 * in the bottom's own composition, or the queue band while [song] is null. Windows it
 * opens come up on the bottom screen.
 */
class DeckBHost internal constructor(
    private val song: Song?,
    private val onQueue: () -> Unit,
    private val windows: @Composable () -> Unit,
    private val header: @Composable (height: Dp) -> Unit,
    private val block: @Composable (Modifier) -> Unit,
) {
    /** Song B's name and menu (hand over, save, drop, unload), tempo, undo and redo, [height] tall. Nothing while its place is empty. */
    @Composable
    fun Header(height: Dp) = header(height)

    @Composable
    fun Show(modifier: Modifier) {
        val queue = com.rm.acidulous.AppState.queue
        windows()
        Box(modifier.background(Acid.colors.panelAlt)) {
            if (song == null) {
                val label = stringResource(Res.string.queue_slot)
                Box(Modifier.fillMaxSize().clickable { onQueue() }.button(label, onClick = onQueue, keyFocus = false), contentAlignment = Alignment.Center) {
                    Text(label, color = Acid.colors.textMid, fontSize = AcidText.label, textAlign = TextAlign.Center)
                }
            } else BoxWithConstraints(Modifier.fillMaxSize()) {
                val top = (if (largeScreen()) CellMaxWLarge else CellMaxW) / CELL_W
                val fit = gridFit(maxWidth.value, maxHeight.value, top, song.scenes.size, null, song.tracks.size, false)
                val cell = SongCell(TRACK_W * fit.first, CELL_W * fit.first, CELL_H * fit.second, SCENE_H * fit.second)
                val h = androidx.compose.foundation.rememberScrollState()
                val v = androidx.compose.foundation.rememberScrollState()
                CompositionLocalProvider(LocalSongCell provides cell, LocalDeckBottom provides true) {
                    Column(
                        Modifier.fillMaxSize().verticalScrollWithBar(v)
                            .onTouch { queue.focus(queue.playingDeck != queue.deckIn(1)) },
                    ) { Row { block(Modifier.horizontalScrollWithBar(h)) } }
                }
            }
        }
    }
}

/** A song title for the name field's dice, in the app's language, that no saved song has. */
private fun randomTitle(): String =
    com.rm.acidulous.model.SongTitles.shared.next(
        french = androidx.compose.ui.text.intl.Locale.current.language == "fr",
        taken = SongStore::exists,
    )
