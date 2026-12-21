package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import com.rm.acidulous.util.Math

import com.rm.acidulous.util.format

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.AppState
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.engine.Position
import com.rm.acidulous.model.Action
import com.rm.acidulous.model.MachineKind
import com.rm.acidulous.model.audioLaneCount
import com.rm.acidulous.model.NoteClipboard
import com.rm.acidulous.model.withDuplicated
import com.rm.acidulous.model.drumPasteMap
import com.rm.acidulous.model.withPasted
import com.rm.acidulous.model.withoutNotes
import com.rm.acidulous.model.MachineUi
import com.rm.acidulous.model.Scales
import com.rm.acidulous.model.MODIFIER_SLOTS
import com.rm.acidulous.model.modifierUnit
import com.rm.acidulous.model.withModifier
import com.rm.acidulous.model.withModifierBypass
import com.rm.acidulous.model.withModifierParam
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.saveable.rememberSaveable
import com.rm.acidulous.model.Note
import com.rm.acidulous.model.PPQN
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.Track
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.clipLengthTicks
import com.rm.acidulous.model.withSetting
import com.rm.acidulous.model.emptyClipFor
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.ui.theme.AcidColors
import com.rm.acidulous.res.*

/**
 * The edit screen: header, piano roll, footer, and the machine panel under the
 * roll.
 */
@Composable
fun EditScreen(
    song: Song,
    editor: SongEditor,
    trackIndex: Int,
    sceneId: String,
    /**
     * Read where it's drawn, not here: the position moves many times a second
     * while playing, and taking it as a value rebuilt the whole editor each time.
     */
    position: () -> Position,
    playing: Boolean,
    armed: Boolean,
    onArm: (Boolean) -> Unit,
    onBack: () -> Unit,
    /** Edit another track's clip in this scene, by index (previous and next track). */
    onTrack: (Int) -> Unit = {},
    /** Edit another track's or scene's clip, as tapping its cell on the song grid does. */
    onOpenClip: (track: Int, sceneId: String) -> Unit = { _, _ -> },
    /** Patches, imports and the windows the machine panel opens. */
    actions: PanelActions,
    /**
     * For the mixer, which opens over the editor. Read by its meters, not
     * here, so a level changing doesn't rebuild the editor.
     */
    rackPeaks: () -> FloatArray = { FloatArray(16) },
    masterPeak: () -> Float = { 0f },
    clickOn: Boolean = false,
    onClick: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val deck = songDeck()
    val track = song.tracks.getOrNull(trackIndex) ?: return
    val scene = song.scenes.firstOrNull { it.id == sceneId } ?: return
    val clip = track.clips[sceneId] ?: song.emptyClipFor(sceneId)
    // Which of the panel's knobs a lane in this clip moves; see AutomationMarks.
    val markedLanes = clip.automation.keys
    androidx.compose.runtime.SideEffect { AutomationMarks.lanes = markedLanes }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { AutomationMarks.lanes = emptySet() } }
    val ticksPerBar = song.signatureOf(scene).ticksPerBar
    val clipLen = song.clipLengthTicks(sceneId, clip)

    var mode by remember { mutableStateOf(EditMode.Draw) }

    // Step parameter locks. The ◆ in the header makes a tap on the grid choose
    // steps, and while steps are chosen every knob on the panel writes a lock
    // onto them instead of moving (see LockEdit and model/Locks.kt). It's a
    // mode rather than hold-a-step-and-turn because long press on a drum hit is
    // already accent.
    var lockMode by remember { mutableStateOf(false) }
    // Steps chosen in the drum grid and the step row, by tick. The roll uses
    // its own selection.
    var lockTicks by remember(trackIndex, sceneId) { mutableStateOf(emptySet<Int>()) }
    // The hits chosen in the drum grid's select mode, as (tick, note) pairs.
    var gridPicked by remember(trackIndex, sceneId) { mutableStateOf(emptySet<Pair<Int, Int>>()) }
    // With accent on, the drum grid's new hits and taps are accented.
    var accentOn by remember { mutableStateOf(false) }
    LaunchedEffect(mode) { gridPicked = emptySet() }
    val lockedTicks = remember(clip, clipLen) { com.rm.acidulous.model.Locks.startTicks(clip, clipLen) }
    androidx.compose.runtime.SideEffect {
        AutomationMarks.locks = clip.automation.filterValues { com.rm.acidulous.model.Locks.isLocks(it) }.keys
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            AutomationMarks.locks = emptySet()
            LockEdit.clear()
        }
    }
    val kind = MachineUi.kindOf(track.machine)
    // The machine's alternate editor over the same clip. Drum machines open on
    // the grid, keyboard machines on the roll.
    var steps by remember(trackIndex, kind) { mutableStateOf(kind == MachineKind.Drums) }
    val voices = MachineUi.voicesOf(track.machine)
    var selectedPad by AppState.selectedPad(track.id)
    // Only Reflux can switch views, between a roll and a step row. Drum
    // machines start on the grid (steps is true) and stay there.
    val hasSteps = track.machine.type == "Reflux"
    var laneKey by remember { mutableStateOf<String?>(null) }
    val slotTypes = track.effects.map { it.type } + track.modifiers.map { it.type }
    // A slot's mod lanes are offered while its mod is on.
    val modsOn = track.effects.map { com.rm.acidulous.model.InsertMod.isOn(it) }
    val laneKeys = remember(track.machine.type, slotTypes, modsOn) { automationKeysFor(track) }
    var panel by remember { mutableStateOf(0) } // 0 machine, 1 effects, 2 mixer, all in the same space
    // Sideways, a mixer row's whole strip, shown over the roll beside the
    // mixer. It goes with the mixer.
    var mixerStrip by remember { mutableStateOf<OpenStrip?>(null) }
    LaunchedEffect(panel) { if (panel != 2) mixerStrip = null }
    // Which modifier the chips have opened, if any.
    var modifierSlot by remember { mutableStateOf(-1) }
    var selection by remember { mutableStateOf(emptySet<Int>()) }
    // The length and velocity the roll gives the next new note, for this
    // editor session.
    var lastNote by remember { mutableStateOf(LastNote()) }
    // One per surface that drags, so a finger on each works at once.
    val rollHold = rememberGestureHold()
    val laneHold = rememberGestureHold()
    val autoHold = rememberGestureHold()
    var scaleDialog by remember { mutableStateOf(false) }
    var generateDialog by remember { mutableStateOf(false) }
    var quantiseDialog by remember { mutableStateOf(false) }
    // Select mode's copy, paste and delete work on this: the roll's selection,
    // or on the drum grid the notes on the steps chosen in lock mode.
    val onGrid = steps && kind == MachineKind.Drums
    val picked: Set<Int> = when {
        kind == MachineKind.Audio -> emptySet()
        onGrid -> if (lockMode) clip.notes.indices.filter { clip.notes[it].tick in lockTicks }.toSet()
            else if (mode == EditMode.Select) clip.notes.indices.filter { (clip.notes[it].tick to clip.notes[it].pitch) in gridPicked }.toSet()
            else emptySet()
        steps -> emptySet()
        else -> selection.filter { it in clip.notes.indices }.toSet()
    }
    val selecting = kind != MachineKind.Audio && (if (onGrid) lockMode || mode == EditMode.Select else !steps && (mode == EditMode.Select || lockMode))
    // Where the keyboard cursor is in the roll, which paste follows.
    var cursorTick by remember { mutableStateOf<Int?>(null) }
    var cursorPitch by remember { mutableStateOf<Int?>(null) }
    val deleteNotes = {
        if (picked.isNotEmpty()) {
            editor.editClip(trackIndex, sceneId) { it.withoutNotes(picked) }
            selection = emptySet()
            lockTicks = emptySet()
            gridPicked = emptySet()
        }
    }
    val copyNotes = { NoteClipboard.copy(clip, picked) }
    val cutNotes = { if (picked.isNotEmpty()) { NoteClipboard.copy(clip, picked); deleteNotes() } }
    // The pasted notes end up selected, so they can be dragged.
    val pasteNotes = { at: Int?, atPitch: Int? ->
        if (NoteClipboard.has && kind != MachineKind.Audio && (onGrid || !steps)) {
            var added = emptySet<Int>()
            var ticks = emptySet<Int>()
            var hits = emptySet<Pair<Int, Int>>()
            editor.editClip(trackIndex, sceneId) { c ->
                val pitch = atPitch ?: cursorPitch ?: NoteClipboard.originPitch
                // On the grid the rows are the voices, so the pitch moves by rows.
                val rows = if (onGrid) drumPasteMap(voices.map { it.note }, NoteClipboard.notes, NoteClipboard.originPitch, pitch) else null
                val (next, idx) = c.withPasted(
                    NoteClipboard.notes, NoteClipboard.origin, at ?: cursorTick ?: NoteClipboard.origin, clipLen,
                    NoteClipboard.originPitch, pitch, rows,
                )
                added = idx
                ticks = idx.mapNotNull { next.notes.getOrNull(it)?.tick }.toSet()
                hits = idx.mapNotNull { i -> next.notes.getOrNull(i)?.let { it.tick to it.pitch } }.toSet()
                next
            }
            if (onGrid) {
                if (lockMode) { if (ticks.isNotEmpty()) lockTicks = ticks } else if (hits.isNotEmpty()) gridPicked = hits
            } else selection = added
        }
    }
    val duplicateNotes = {
        if (picked.isNotEmpty()) {
            var added = emptySet<Int>()
            var made = emptySet<Int>()
            var madeHits = emptySet<Pair<Int, Int>>()
            editor.editClip(trackIndex, sceneId) { c ->
                val (next, idx) = c.withDuplicated(picked, clipLen)
                added = idx
                made = idx.mapNotNull { next.notes.getOrNull(it)?.tick }.toSet()
                madeHits = idx.mapNotNull { i -> next.notes.getOrNull(i)?.let { it.tick to it.pitch } }.toSet()
                next
            }
            if (onGrid) {
                if (lockMode) lockTicks = made.ifEmpty { lockTicks } else gridPicked = madeHits.ifEmpty { gridPicked }
            } else selection = added
        }
    }
    val barActions = if (selecting) SelectionActions(
        onDelete = { deleteNotes() }, onCopy = { copyNotes() }, onDuplicate = { duplicateNotes() },
        canPaste = NoteClipboard.has, onPaste = { t, p -> pasteNotes(t, p) },
        count = picked.size,
    ) else null
    // What the knobs lock onto: a grid step on drums and Reflux, a note's own
    // length in the roll.
    val lockSpans: List<IntRange> = when {
        !lockMode -> emptyList()
        lockTicks.isNotEmpty() -> lockTicks.sorted().map { it..(it + clip.grid.coerceAtLeast(1) - 1).coerceAtMost(clipLen - 1) }
        else -> selection.mapNotNull { clip.notes.getOrNull(it) }.map { it.tick..(it.tick + maxOf(1, it.length) - 1).coerceAtMost(clipLen - 1) }
    }
    androidx.compose.runtime.SideEffect {
        if (lockSpans.isEmpty()) {
            LockEdit.clear()
        } else {
            LockEdit.trackIndex = trackIndex
            LockEdit.sceneId = sceneId
            LockEdit.spans = lockSpans
            LockEdit.clipTicks = clipLen
            LockEdit.lanes = clip.automation
        }
    }
    // Folding the strip is an app-wide preference, see UiPrefs.
    val shape = screenShape()
    // Tablet: the side column is twice as wide, the keys are held to an
    // instrument's height, and upright they're taller.
    val large = largeScreen()
    val wide = shape == ScreenShape.Wide
    val landscape = wide
    // Square: the roll on top, and under it the keyboard or the panel, there
    // isn't room for both. See the square body below.
    val square = shape == ScreenShape.Square
    // What the square editor's lower half is showing.
    var squareKeys by rememberSaveable { mutableStateOf(true) }
    // The fx or mixer panel folds the keys while it's up, and unfolds them when it goes, unless
    // they were folded already or were changed by hand meanwhile. The square screen shows one or
    // the other, and keys on the second screen aren't ours to fold.
    val keysTakenAway = AppState.secondScreenShown.value && UiPrefs.secondScreen && UiPrefs.secondPageTrack == 0
    val panelOverKeys = panel != 0 && !square && kind != MachineKind.Audio && !keysTakenAway
    androidx.compose.runtime.LaunchedEffect(panelOverKeys) {
        if (panelOverKeys) {
            if (!UiPrefs.keysFolded) { UiPrefs.foldKeysTemporarily(true); UiPrefs.keysFoldedByPanel = true }
        } else if (UiPrefs.keysFoldedByPanel) {
            UiPrefs.keysFoldedByPanel = false
            UiPrefs.foldKeysTemporarily(false)
        }
    }
    // Unfolded by hand while the panel is up: their choice stays.
    androidx.compose.runtime.LaunchedEffect(UiPrefs.keysFolded) {
        if (!UiPrefs.keysFolded) UiPrefs.keysFoldedByPanel = false
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (UiPrefs.keysFoldedByPanel) { UiPrefs.keysFoldedByPanel = false; UiPrefs.foldKeysTemporarily(false) }
        }
    }
    // Each lane has separate fold flags for landscape and portrait, since a
    // lane takes a big share of the height sideways and starts folded there. A
    // square screen is as short as a turned one, so it uses the landscape
    // flags.
    val autoFolded = if (landscape || square) UiPrefs.automationFoldedLand else UiPrefs.automationFolded
    val noteFolded = if (landscape || square) UiPrefs.noteLaneFoldedLand else UiPrefs.noteLaneFolded
    // Which note property the lane shows. Per track, like the roll's zoom, and
    // not saved in the song.
    var noteProp by remember(trackIndex) { mutableStateOf(NoteProp.Velocity) }
    // A singer's notes have words; the note tapped in the words row, while its window is open.
    val sings = com.rm.acidulous.model.MachineUi.takesWords(track)
    if (!sings && noteProp == NoteProp.Words) noteProp = NoteProp.Velocity
    var wordsFrom by remember(trackIndex, sceneId) { mutableStateOf<Int?>(null) }
    // Which pitch the note lane shows, or every pitch. Keyed on the track so
    // the filter doesn't carry over to another machine.
    var notePitch by remember(trackIndex) { mutableStateOf<Int?>(null) }
    var scaleView by rememberSaveable { mutableStateOf(ScaleView.Dim) }
    // The roll's own slot, measured, since it's a weight(1f) of whatever the
    // rest leaves. Same reason DrumGrid measures.
    //
    // Zoom and scroll are kept per track, not per clip. A zoom of 0 means use
    // the default for the screen, so turning the phone still gets the landscape
    // default until you pinch.
    var rollPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // How much taller than its stated height the instrument has been dragged,
    // upright. Live while the finger is down and saved when it lifts, like the
    // landscape divider.
    var keysStretch by remember { androidx.compose.runtime.mutableFloatStateOf(UiPrefs.keysStretch) }
    val scale = LocalUiScale.current
    // Each track keeps its own zoom, even after the editor closes. See
    // UiPrefs.zoomOf.
    var zoomRows by rememberSaveable(track.id) { mutableStateOf(UiPrefs.zoomOf(track.id).second) }
    var zoomTicks by rememberSaveable(track.id) { mutableStateOf(UiPrefs.zoomOf(track.id).first) }
    // Saved once it settles instead of on every pinch step, and on the way out.
    LaunchedEffect(track.id) {
        androidx.compose.runtime.snapshotFlow { zoomTicks to zoomRows }.collectLatest { (ticks, rows) ->
            kotlinx.coroutines.delay(400)
            UiPrefs.chooseZoom(track.id, ticks, rows)
        }
    }
    val zoomNow by androidx.compose.runtime.rememberUpdatedState(zoomTicks to zoomRows)
    androidx.compose.runtime.DisposableEffect(track.id) { onDispose { UiPrefs.chooseZoom(track.id, zoomNow.first, zoomNow.second) } }
    var scrollTick by rememberSaveable(trackIndex, sceneId) { mutableStateOf(0f) }

    // The scale chip and its dialog are a shortcut to the Scale modifier.
    fun currentScale(): ScaleSetting = scaleSettingOf(track)

    fun applyScale(s: ScaleSetting) = applyScaleTo(editor, trackIndex, s)
    var lowestPitch by remember {
        val lowest = clip.notes.minOfOrNull { it.pitch } ?: 36
        mutableStateOf((lowest - 3).coerceIn(0, 127 - ROWS))
    }
    val scope = rememberCoroutineScope()

    val playhead: () -> Long? = {
        val at = position()
        if (playing && song.scenes.getOrNull(at.scene)?.id == sceneId) at.tickInIteration % clipLen else null
    }

    /**
     * The same position counted across the scene's repeats instead of reset at
     * each one.
     *
     * This is what a tape plays against (SceneScheduler::rackCycleTick), so
     * it's what its editor draws against. It counts in the scene's repeats and
     * wraps on the clip's cycle, the same way the scheduler does.
     */
    val cycleTicks = (clipLen * scene.repeat).coerceAtLeast(1)
    val cyclePlayhead: () -> Int? = cycle@{
        playhead() ?: return@cycle null
        val at = position()
        val iteration = song.barsOf(scene) * ticksPerBar
        ((at.repeat.toLong() * iteration + at.tickInIteration) % cycleTicks).toInt()
    }

    // Two bars at a time in the roll, one in the step views, so notes stay wide
    // enough to grab.
    //
    // The row count comes from the available height (see RowTarget), so
    // landscape gets fewer rows automatically. Until the slot is measured the
    // default counts are used for one frame, like DrumGrid.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val rollDp = with(density) { rollPx.toDp().value }
    val windowDp = with(density) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp().value
    }
    // The maximum is a physical size written as a row count, so it's scaled by
    // the interface scale.
    val maxRows = (MaxRows / scale).roundToInt().coerceAtLeast(MinRows + 1)
    val base = if (landscape) ROWS_LAND else ROWS
    val defaultRows = if (rollPx == 0) base.coerceAtMost(maxRows)
    else rowsForSlot(rollDp, windowDp, scale, base, MinRows, maxRows)
    val rows = (if (zoomRows > 0f) zoomRows else defaultRows.toFloat())
        .toInt().coerceIn(MinRows, maxRows)
    val defaultBars = if (steps) 1 else if (wide) PAGE_BARS_LAND else PAGE_BARS
    val defaultTicks = (defaultBars * ticksPerBar).toFloat()
    // A pinch never shows less than a beat or more than the whole clip. A
    // tape's lanes always show all of it, so its automation does too (once
    // per pass, see AutomationStrip), or the two playheads would be in
    // different places.
    val pageTicks = (if (kind == MachineKind.Audio) clipLen.toFloat() else if (zoomTicks > 0f) zoomTicks else defaultTicks)
        .coerceIn(PPQN.toFloat(), clipLen.toFloat().coerceAtLeast(PPQN.toFloat()))
    val maxScroll = (clipLen - pageTicks).coerceAtLeast(0f)
    scrollTick = scrollTick.coerceIn(0f, maxScroll)
    // When a pinch that zoomed time lets go, the window eases onto whole bars,
    // starting on a bar line. A new pinch, a pan or a page change stops the ease.
    val snapScope = androidx.compose.runtime.rememberCoroutineScope()
    var snapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun stopSnap() { snapJob?.cancel(); snapJob = null }
    fun snapToBars() {
        if (kind == MachineKind.Audio) return
        val bar = ticksPerBar.toFloat().coerceAtLeast(1f)
        val span = clipLen.toFloat().coerceAtLeast(PPQN.toFloat())
        val fromTicks = if (zoomTicks > 0f) zoomTicks else defaultTicks
        val maxBars = (span / bar).toInt().coerceAtLeast(1)
        val toTicks = ((fromTicks / bar).roundToInt().coerceIn(1, maxBars) * bar).coerceAtMost(span)
        val fromScroll = scrollTick
        val toScroll = ((fromScroll / bar).roundToInt() * bar).coerceIn(0f, (span - toTicks).coerceAtLeast(0f))
        if (toTicks == fromTicks && toScroll == fromScroll) return
        stopSnap()
        snapJob = snapScope.launch {
            try {
                androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(160)) { t, _ ->
                    zoomTicks = fromTicks + (toTicks - fromTicks) * t
                    scrollTick = fromScroll + (toScroll - fromScroll) * t
                }
            } finally {
                if (snapJob === coroutineContext[kotlinx.coroutines.Job]) snapJob = null
            }
        }
    }
    // The drum grid's window is whole steps, starting on a step. Otherwise a
    // pinch or drag could leave the cells between the hits and the grid would
    // show none. The lane and automation strip use the same window so they stay
    // under the cells.
    val stepTicks = clip.grid.coerceAtLeast(1)
    val drumSteps = steps && kind == MachineKind.Drums
    val firstTick = if (drumSteps) scrollTick.toInt() / stepTicks * stepTicks else scrollTick.toInt()
    val visibleTicks = if (drumSteps) (pageTicks / stepTicks).roundToInt().coerceAtLeast(1) * stepTicks
    else pageTicks.toInt()
    val pages = kotlin.math.ceil(clipLen / pageTicks).toInt().coerceAtLeast(1)
    val page = (scrollTick / pageTicks).toInt().coerceIn(0, pages - 1)
    // While playing, follow the playhead onto its own page. Not during the
    // bar-snap ease, which moves the window itself; the page is picked up
    // once it lands.
    val latestPlayhead by rememberUpdatedState(playhead)
    val latestPageTicks by rememberUpdatedState(pageTicks)
    val latestPages by rememberUpdatedState(pages)
    LaunchedEffect(playing, clipLen > 0) {
        if (!playing || clipLen <= 0) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow {
            if (snapJob != null) null
            else latestPageTicks to (latestPlayhead()?.let { (it / latestPageTicks).toInt() } ?: -1)
        }.collect { at ->
            val (ticks, p) = at ?: return@collect
            if (p in 0 until latestPages) scrollTick = p * ticks
        }
    }

    fun preview(pitch: Int) {
        NativeEngine.noteOn(deck.rack(trackIndex), pitch, 100)
        scope.launch { delay(120); NativeEngine.noteOff(deck.rack(trackIndex), pitch) }
    }

    // The editor's keyboard shortcuts, each the same as its button here. Undo
    // is the clip's, like the undo button. See ui/Keys.kt.
    KeyScope(
        KeyAction.PlayStop to {
            if (playing) NativeEngine.transportStop()
            else com.rm.acidulous.engine.EngineSync.play(song.scenes.indexOf(scene), UiPrefs.clipMode)
        },
        KeyAction.Record to { onArm(!armed) },
        KeyAction.Undo to { if (editor.canUndo(trackIndex)) { selection = emptySet(); editor.undo(trackIndex) } },
        KeyAction.Redo to { if (editor.canRedo(trackIndex)) { selection = emptySet(); editor.redo(trackIndex) } },
        KeyAction.Panel to {
            if (square && squareKeys) { squareKeys = false; panel = 2 } else panel = if (panel == 2) 0 else 2
        },
        KeyAction.PagePrev to { if (pages > 1) { stopSnap(); scrollTick = ((page - 1 + pages) % pages) * pageTicks } },
        KeyAction.PageNext to { if (pages > 1) { stopSnap(); scrollTick = ((page + 1) % pages) * pageTicks } },
        KeyAction.TrackPrev to { onTrack((trackIndex - 1 + song.tracks.size) % song.tracks.size) },
        KeyAction.TrackNext to { onTrack((trackIndex + 1) % song.tracks.size) },
        KeyAction.ScenePrev to { song.scenes.getOrNull((song.scenes.indexOf(scene) - 1 + song.scenes.size) % song.scenes.size)?.let { onOpenClip(trackIndex, it.id) } },
        KeyAction.SceneNext to { song.scenes.getOrNull((song.scenes.indexOf(scene) + 1) % song.scenes.size)?.let { onOpenClip(trackIndex, it.id) } },
        KeyAction.EditMode to { if (!steps || onGrid) mode = if (mode == EditMode.Draw) EditMode.Select else EditMode.Draw },
        KeyAction.StepView to { if (hasSteps) steps = !steps },
        KeyAction.LockSteps to {
            if (kind != MachineKind.Audio) { lockMode = !lockMode; lockTicks = emptySet(); selection = emptySet() }
        },
        KeyAction.Copy to { copyNotes() },
        KeyAction.Cut to { cutNotes() },
        KeyAction.Paste to { pasteNotes(null, null) },
        KeyAction.Duplicate to { duplicateNotes() },
        KeyAction.Generate to { if (kind != MachineKind.Audio) generateDialog = true },
        KeyAction.Quantise to { if (kind != MachineKind.Audio) quantiseDialog = true },
        KeyAction.FoldPanel to { UiPrefs.foldPanel(!UiPrefs.panelFolded) },
        KeyAction.FoldKeys to { UiPrefs.foldKeys(!UiPrefs.keysFolded) },
        KeyAction.Back to { onBack() },
    )
    // The patch window open in the panel, kept here above the two layouts so
    // turning the phone doesn't close it. See [LocalPatchWindow].
    val patchWindow = remember(trackIndex) { mutableStateOf<String?>(null) }
    // The same for a Venue's capture window. See [LocalRoomCapture].
    val roomCapture = remember(trackIndex) { mutableStateOf<((String) -> Unit)?>(null) }
    roomCapture.value?.let { saved -> RoomCaptureDialog(onDismiss = { roomCapture.value = null }, onSaved = saved) }
    // modifier carries the Scaffold's system bar padding. Without it the footer
    // sits under the navigation bar and its taps become Back.
    Column(modifier.fillMaxSize().background(Acid.colors.bg)) {
        val footerSlot: @Composable () -> Unit = {
        // The bottom bar: this screen's view buttons, then mix, rec and play at
        // the same width and order as the arranger's, so they don't move when
        // you open a clip. See ui/BottomBar.kt. Undo and redo are anchors at
        // the arranger's width, see BarAnchor. In landscape the bar is a row in
        // the header, and anchor means the right size either way, see BarScope.
        //
        // The view buttons on the left take an anchor's width each, with a
        // spacer holding the right-hand group in place. Only when there are
        // three or more do they share the width, since that many won't fit at
        // anchor width.
        //
        // The strength toggle is one pill for whichever surface this machine
        // plays with, keys or pads.
        val padToggle = kind == MachineKind.Drums
        // Audio tracks have neither pads nor keys, so no strength toggle.
        val hasStrength = kind != MachineKind.Audio
        val fullStrength = if (padToggle) UiPrefs.padsFullStrength else UiPrefs.keysFullStrength
        // Fill only shows when the clip has a fill trig, since the row is
        // already full on a phone. While performing, Action.Fill and controller
        // pads reach it.
        val hasFill = clip.notes.any {
            it.trig == com.rm.acidulous.model.Trig.Fill || it.trig == com.rm.acidulous.model.Trig.NotFill
        }
        val hasKeysPill = square && kind != MachineKind.Audio
        val views = 1 + (if (hasStrength) 1 else 0) + (if (hasSteps) 1 else 0) +
            (if (!steps) 1 else 0) + (if (hasFill) 1 else 0) + (if (hasKeysPill) 1 else 0)
        BottomBar(
            // In landscape it sits in the header as a row, with no fold of its
            // own.
            inline = landscape,
        ) {
            val view = if (views >= 3) Modifier.barWeight() else anchor
            // Square only: the lower half shows the instrument or the panel,
            // and this toggles it. Lit while the instrument is up. fx and the
            // mixer bring the panel up.
            if (hasKeysPill) BarButton(
                stringResource(if (kind == MachineKind.Drums) Res.string.edit_pads else Res.string.edit_keys), view,
                icon = if (kind == MachineKind.Drums) BarIcon.Pads else BarIcon.Keys,
                colour = if (squareKeys) Acid.colors.accent else Color.Unspecified,
            ) { squareKeys = !squareKeys }
            BarButton(
                stringResource(Res.string.edit_fx), view, icon = BarIcon.Fx,
                colour = if (panel == 1 && !(square && squareKeys)) Acid.colors.accent else Color.Unspecified,
            ) {
                if (square && squareKeys) { squareKeys = false; panel = 1 }
                else panel = if (panel == 1) 0 else 1
            }
            // Velocity mode: a wedge for velocity from where it's struck, a
            // solid block for full strength everywhere, and for keys an arrow up
            // from a bar for struck velocity plus pressure from a held finger
            // sliding up. Tapping goes round them in that order.
            val pressure = !padToggle && UiPrefs.keysPressure
            if (hasStrength) BarButton(
                when { pressure -> "\u21A5"; fullStrength -> "\u25A0"; else -> "\u25E2" }, view,
                description = stringResource(Res.string.a11y_velocity),
                state = when {
                    pressure -> stringResource(Res.string.a11y_velocity_pressure)
                    fullStrength -> stringResource(Res.string.a11y_velocity_full)
                    else -> stringResource(Res.string.a11y_velocity_touch, Res.string.a11y_velocity_touch_mouse)
                },
                colour = if (fullStrength || pressure) Acid.colors.accent else Color.Unspecified,
            ) {
                when {
                    padToggle -> UiPrefs.choosePadsFullStrength(!fullStrength)
                    pressure -> UiPrefs.chooseKeysPressure(false)
                    fullStrength -> { UiPrefs.chooseKeysFullStrength(false); UiPrefs.chooseKeysPressure(true) }
                    else -> UiPrefs.chooseKeysFullStrength(true)
                }
            }
            if (hasFill) {
                BarHoldButton(
                    stringResource(Res.string.edit_fill),
                    view.mappable(MapTargets.action(com.rm.acidulous.model.Action.Fill.name)),
                    held = UiPrefs.fillHeld, icon = BarIcon.Fill,
                ) { UiPrefs.holdFill(it) }
            }
            if (hasSteps) {
                BarButton(
                    if (steps) "\u25A6" else "\u25A4", view,
                    colour = if (steps) Acid.colors.accent else Color.Unspecified,
                    description = stringResource(Res.string.a11y_step_view),
                    state = stringResource(if (steps) Res.string.a11y_on else Res.string.a11y_off),
                ) { steps = !steps }
            }
            if (onGrid) {
                BarButton(
                    stringResource(Res.string.edit_accent), anchor, icon = BarIcon.Accent,
                    colour = if (accentOn) Acid.colors.accent else Color.Unspecified,
                    description = stringResource(Res.string.a11y_accent_toggle),
                    state = stringResource(if (accentOn) Res.string.a11y_on else Res.string.a11y_off),
                ) { accentOn = !accentOn }
            }
            if (!steps || onGrid) {
                // Lock mode forces select, so the button shows the lock then.
                val drawing = mode == EditMode.Draw && !lockMode
                BarButton(
                    if (lockMode) "\u25C6" else if (drawing) "\u270E" else "\u2B1A", view,
                    colour = if (lockMode) Acid.colors.pink else if (drawing) Color.Unspecified else Acid.colors.accent,
                    description = stringResource(Res.string.a11y_edit_mode),
                    state = stringResource(if (drawing) Res.string.a11y_draw else Res.string.a11y_select),
                ) {
                    mode = if (mode == EditMode.Draw) EditMode.Select else EditMode.Draw
                }
            }
            // The gap that pushes the transport to the far end. Not in
            // landscape, where a weighted spacer would swallow the header.
            if (!landscape && views < 3) Spacer(Modifier.barSpace())
            BarButton(
                "\u21B6", anchor, enabled = editor.canUndo(trackIndex),
                description = stringResource(Res.string.a11y_undo), icon = BarIcon.Undo,
            ) { selection = emptySet(); editor.undo(trackIndex) }
            // Mapping mode on a long press of redo, same as the arranger.
            BarButton(
                "\u21B7",
                anchor.onLongPress { UiPrefs.chooseMapMode(!UiPrefs.mapMode) }.holdMark(),
                colour = if (UiPrefs.mapMode) Acid.colors.accent else Color.Unspecified,
                enabled = editor.canRedo(trackIndex),
                description = stringResource(Res.string.a11y_redo), icon = BarIcon.Redo,
                actions = listOf(
                    action(stringResource(if (UiPrefs.mapMode) Res.string.a11y_mapping_off else Res.string.a11y_mapping_on)) {
                        UiPrefs.chooseMapMode(!UiPrefs.mapMode)
                    },
                ),
            ) { selection = emptySet(); editor.redo(trackIndex) }
            // One glyph each so they read as one group at any width.
            BarButton(
                "\u21C5", anchor,
                description = stringResource(Res.string.a11y_panel), icon = BarIcon.Panel,
                state = stringResource(if (panel == 2) Res.string.a11y_open else Res.string.a11y_closed),
                colour = if (panel == 2 && !(square && squareKeys)) Acid.colors.accent else Color.Unspecified,
            ) {
                if (square && squareKeys) { squareKeys = false; panel = 2 }
                else panel = if (panel == 2) 0 else 2
            }
            BarButton(
                // The icon shows two states, since the pill has two controls:
                // a tap arms recording, a long press turns the click on.
                "\u25CB",
                // Hold for the click. Skipped in mapping mode, where mappable
                // uses long press to clear a mapping.
                anchor.mappable(MapTargets.action(Action.RecordArm.name)),
                border = if (armed) Acid.colors.red else null,
                onLongPress = { if (!UiPrefs.mapMode) onClick(!clickOn) },
                description = stringResource(Res.string.a11y_record), icon = if (armed) BarIcon.Armed else BarIcon.Record, click = clickOn,
                state = stringResource(if (armed) Res.string.a11y_armed else Res.string.a11y_not_armed)
                    .let { if (clickOn) stringResource(Res.string.a11y_with_click, it) else it },
                holdName = stringResource(if (clickOn) Res.string.a11y_click_off else Res.string.a11y_click_on),
            ) { onArm(!armed) }
            BarButton(
                if (playing) "\u25A0" else "\u25B6",
                anchor.mappable(MapTargets.action(Action.PlayStop.name)),
                // Hold to stop everything: every voice, tail and held note.
                // Same as the arranger's, and skipped in mapping mode for the
                // same reason.
                onLongPress = { if (!UiPrefs.mapMode) panicEverything() },
                description = stringResource(if (playing) Res.string.a11y_stop else Res.string.a11y_play),
                icon = if (playing) BarIcon.Stop else BarIcon.Play,
                holdName = stringResource(Res.string.a11y_stop_all),
            ) {
                if (playing) NativeEngine.transportStop() else com.rm.acidulous.engine.EngineSync.play(song.scenes.indexOf(scene), UiPrefs.clipMode)
            }
        }
        }

        // Header: back, track, scene, octave. It lays itself out around the
        // camera hole, so on a phone with a cutout this row costs no height.
        // See ui/Cutout.kt.
        CutoutRow(
            Modifier.fillMaxWidth(),
            // Thin padding because the buttons fill the band.
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            spacing = 2.dp,
            // The title gives up width before the row drops below the camera hole, which leaves an empty band above it.
            minFlexible = 40.dp,
        ) {
            HeaderTextButton(stringResource(Res.string.edit_back_song), description = stringResource(Res.string.a11y_back)) { onBack() }
            // A frozen clip plays audio, so edits here aren't heard until it's
            // thawed. This button thaws it.
            if (clip.frozen != null) {
                val stale = com.rm.acidulous.model.Freeze.stale(song, sceneId, clip)
                HeaderTextButton(
                    "\u2744\uFE0E",
                    color = if (stale) Acid.colors.accent else Acid.colors.teal,
                ) {
                    editor.editClipQuietly(trackIndex, sceneId) { it.copy(frozen = null) }
                }
            }
            // The title opens a list of the song's tracks and this track's clips.
            //
            // Spoken in words for TalkBack instead of "4b · 56n".
            val titleSaid = listOfNotNull(
                track.name, scene.name, pluralStringResource(Res.plurals.a11y_cell_bars, clip.bars, clip.bars),
                if (kind == MachineKind.Audio) clip.audioLaneCount().let { pluralStringResource(Res.plurals.clip_lanes, it, it) } else null,
            ).joinToString(", ")
            var switcher by remember { mutableStateOf(false) }
            Box(
                // The band's own height instead of fillMaxHeight, since the row
                // is a SubcomposeLayout and doesn't give children a bounded
                // height.
                Modifier.flexible()
                    .height(LocalHeaderBand.current)
                    .clickable { switcher = true }
                    .button(titleSaid, stringResource(Res.string.a11y_switch_clip)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    listOfNotNull(
                        track.name, scene.name, stringResource(Res.string.main_bars_short, clip.bars),
                        // A tape holds takes, not notes, so count lanes.
                        if (kind == MachineKind.Audio) clip.audioLaneCount().let { pluralStringResource(Res.plurals.clip_lanes, it, it) } else null,
                        // Note and lane point counts, diagnostics only.
                        if (!UiPrefs.showDiagnostics || kind == MachineKind.Audio) null else "${clip.notes.size}n",
                        if (!UiPrefs.showDiagnostics || clip.automation.isEmpty()) null else "${clip.automation.values.sumOf { it.points.size }}a",
                    ).joinToString(" · "),
                    color = Acid.colors.text, fontFamily = FontFamily.Monospace, fontSize = AcidText.body,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val switchScroll = rememberScrollState()
                DropdownMenu(expanded = switcher, onDismissRequest = { switcher = false }) {
                    ScaledMenu(switchScroll) {
                        // Opening is what tapping a cell on the song grid does, so
                        // an empty cell opens an empty clip and makes nothing until
                        // it's edited.
                        song.tracks.forEachIndexed { i, t ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${t.name} · ${t.machine.type}", fontSize = AcidText.body,
                                        color = if (i == trackIndex) Acid.colors.accent else Acid.colors.text,
                                    )
                                },
                                onClick = { switcher = false; if (i != trackIndex) onOpenClip(i, sceneId) },
                            )
                        }
                        androidx.compose.material3.HorizontalDivider(color = Acid.colors.textDim.copy(alpha = 0.4f))
                        song.scenes.forEach { sc ->
                            val c = track.clips[sc.id]
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        sc.name + " · " + if (c == null) stringResource(Res.string.edit_clip_empty)
                                        else stringResource(Res.string.main_bars_short, c.bars),
                                        fontSize = AcidText.body,
                                        color = when {
                                            sc.id == sceneId -> Acid.colors.accent
                                            c == null -> Acid.colors.textDim
                                            else -> Acid.colors.text
                                        },
                                    )
                                },
                                onClick = { switcher = false; if (sc.id != sceneId) onOpenClip(trackIndex, sc.id) },
                            )
                        }
                    }
                }
            }
            // The generators. In the header because the bar is full, and it's
            // about the clip like the title.
            if (kind != MachineKind.Audio) HeaderButton("\u2684", description = stringResource(Res.string.a11y_generate)) { generateDialog = true }
            if (kind != MachineKind.Audio) HeaderButton("\u229E", description = stringResource(Res.string.a11y_quantise)) { quantiseDialog = true }
            // Lock mode, lit while on. Leaving it clears the chosen steps.
            if (kind != MachineKind.Audio) HeaderButton(
                "\u25C6", color = if (lockMode) Acid.colors.pink else null,
                description = stringResource(Res.string.a11y_lock),
                state = stringResource(if (lockMode) Res.string.a11y_on else Res.string.a11y_off),
            ) {
                lockMode = !lockMode
                lockTicks = emptySet()
                selection = emptySet()
            }
            // Paging lives in the header, a row of its own would cost too much
            // height.
            if (pages > 1) {
                val pageSaid = stringResource(Res.string.a11y_page, page + 1, pages)
                HeaderButton("◀", description = stringResource(Res.string.a11y_prev_page)) { stopSnap(); scrollTick = ((page - 1 + pages) % pages) * pageTicks }
                Text(
                    "${page + 1}/$pages", color = Acid.colors.accent, fontSize = AcidText.body,
                    fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false,
                    modifier = Modifier.semantics { contentDescription = pageSaid },
                )
                HeaderButton("▶", description = stringResource(Res.string.a11y_next_page)) { stopSnap(); scrollTick = ((page + 1) % pages) * pageTicks }
            }
            // In landscape the transport goes in the header, which has spare
            // width. Upright it stays in the bottom bar.
            if (landscape) footerSlot()
            // Last, at the far edge, like on the patch editor. It's a readout,
            // so it goes after the things you press.
            LoadMeter()
        }
        // The editor is one stack in portrait and two panes in landscape. The
        // pieces are the same, so each is written once here and placed below.
        // Per track in AppState, so the second screen's keys agree.
        var octave by AppState.octave(track.id)
        // Typed notes start where the on-screen keys do (the first key is note
        // 12 x (octave + 1), which is KeyHub's octave too), and Z and X move
        // both.
        androidx.compose.runtime.SideEffect { KeyHub.follow(octave) { octave = it } }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { KeyHub.follow(0, null) } }
        // A pink border while choosing steps for locks.
        val lockEdge = if (lockMode) Modifier.border(1.dp, Acid.colors.pink) else Modifier
        val gridSlot: @Composable ColumnScope.() -> Unit = {
        if (kind == MachineKind.Audio) AudioLanes(
            clip = clip,
            ticksPerBar = ticksPerBar,
            // The whole cycle, not one pass, since a tape plays through the
            // scene's repeats.
            cycleTicks = cycleTicks,
            playheadTick = cyclePlayhead,
            trackIndex = trackIndex,
            sceneId = sceneId,
            editor = editor,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) else if (steps && kind == MachineKind.Drums) DrumGrid(
            clip = clip,
            ticksPerBar = ticksPerBar,
            voices = voices,
            playheadTick = playhead,
            firstTick = firstTick,
            visibleTicks = visibleTicks,
            onScrollTime = { ticks -> stopSnap(); scrollTick = (scrollTick + ticks).coerceIn(0f, maxScroll) },
            onZoomTime = { scale ->
                stopSnap()
                val was = if (zoomTicks > 0f) zoomTicks else defaultTicks
                val span = clipLen.toFloat().coerceAtLeast(PPQN.toFloat())
                val centre = scrollTick + was / 2f
                val want = (was * scale).coerceIn(PPQN.toFloat(), span)
                zoomTicks = want
                scrollTick = (centre - want / 2f).coerceIn(0f, (clipLen - want).coerceAtLeast(0f))
            },
            onZoomEnd = { snapToBars() },
            onSetHit = { tick, note, hit ->
                editor.editClip(trackIndex, sceneId) { c ->
                    val others = c.notes.filter { !(it.tick == tick && it.pitch == note) }
                    c.copy(notes = (if (hit != null) others + hit else others).sortedBy { it.tick })
                }
                // A new hit is heard, as a note put in the roll is.
                if (hit != null && clip.notes.none { it.tick == tick && it.pitch == note }) preview(note)
            },
            lockMode = lockMode,
            selectedTicks = lockTicks,
            lockedTicks = lockedTicks,
            onSelectStep = { t -> lockTicks = if (t in lockTicks) lockTicks - t else lockTicks + t },
            actions = barActions,
            selectMode = !lockMode && mode == EditMode.Select,
            pickedHits = gridPicked,
            onPickHits = { gridPicked = it },
            accentOn = accentOn,
            onPaintBegin = { hold -> hold.begin(editor, trackIndex) },
            onPaint = { hold, note, ticks, set ->
                hold.updateClip(sceneId) { base ->
                    base.copy(notes = DrumEdit.painted(base.notes, note, ticks, set, DrumEdit.newVelocity(accentOn)))
                }
            },
            onPaintEnd = { hold -> hold.end() },
            selectedNote = (voices.minOfOrNull { it.note } ?: 0) + selectedPad,
            onVoice = { note -> preview(note); selectedPad = note - (voices.minOfOrNull { it.note } ?: 0) },
            modifier = Modifier.fillMaxWidth().weight(1f).then(lockEdge),
        ) else if (steps) StepEditor(
            clip = clip,
            ticksPerBar = ticksPerBar,
            playheadTick = playhead,
            barIndex = page,
            onSetStep = { tick, note ->
                editor.editClip(trackIndex, sceneId) { c ->
                    val others = c.notes.filter { it.tick != tick }
                    c.copy(notes = (if (note != null) others + note else others).sortedBy { it.tick })
                }
            },
            onPitchGestureBegin = { hold -> hold.begin(editor, trackIndex) },
            onPitchGesture = { hold, tick, note ->
                hold.updateClip(sceneId) { base -> base.copy(notes = base.notes.map { if (it.tick == tick) note else it }) }
            },
            onPitchGestureEnd = { hold -> hold.end() },
            lockMode = lockMode,
            spelling = Scales.spellingFor(song, track),
            selectedTicks = lockTicks,
            lockedTicks = lockedTicks,
            onSelectStep = { t -> lockTicks = if (t in lockTicks) lockTicks - t else lockTicks + t },
            modifier = Modifier.fillMaxWidth().weight(1f).then(lockEdge),
        ) else PianoRoll(
            clip = clip,
            ticksPerBar = ticksPerBar,
            // Choosing notes to lock uses select mode.
            mode = if (lockMode) EditMode.Select else mode,
            selection = selection,
            playheadTick = playhead,
            lowestPitch = lowestPitch,
            rows = rows,
            lyrics = sings,
            onDeleteSelection = { deleteNotes() },
            onCursor = { t, p -> cursorTick = t; cursorPitch = p },
            onStepEnter = { tick, pitch, velocity, length ->
                selection = emptySet()
                editor.editClip(trackIndex, sceneId) { c -> c.copy(notes = StepEntry.placed(c.notes, tick, pitch, velocity, length)) }
            },
            actions = barActions,
            scalePitchClasses = Scales.activeFor(song, track),
            noteSpelling = Scales.spellingFor(song, track),
            rootPitchClass = Scales.rootFor(song, track),
            scaleView = scaleView,
            clipKey = trackIndex to sceneId,
            firstTick = firstTick,
            visibleTicks = visibleTicks,
            onCycleScaleView = {
                // Dim and fit need a scale, so without one this goes between all
                // notes and used notes, and opens the scale dialog after used.
                if (Scales.activeFor(song, track) == null) {
                    if (scaleView == ScaleView.Used) { scaleView = ScaleView.Dim; scaleDialog = true }
                    else scaleView = ScaleView.Used
                } else scaleView = when (scaleView) {
                    ScaleView.Chromatic -> ScaleView.Dim
                    ScaleView.Dim -> ScaleView.Fold
                    ScaleView.Fold -> ScaleView.Used
                    ScaleView.Used -> ScaleView.Chromatic
                }
            },
            onTapEmpty = { tick, pitch ->
                selection = emptySet()
                val len = lastNote.lengthOr(clip.grid, (clipLen - tick).coerceAtLeast(1))
                editor.editClip(trackIndex, sceneId) { c -> c.copy(notes = c.notes + Note(tick, len, pitch, lastNote.velocityOr())) }
                lastNote = lastNote.withLength(len)
                preview(pitch)
            },
            onTapNote = { index ->
                selection = emptySet()
                editor.editClip(trackIndex, sceneId) { c -> c.copy(notes = c.notes.filterIndexed { i, _ -> i != index }) }
            },
            onSelectionChange = { selection = it },
            onAudition = { pitch -> preview(pitch) },
            lockedTicks = lockedTicks,
            // Same clamp as the octave buttons, so the window can't run off
            // either end of the keyboard.
            onScrollPitch = { delta -> lowestPitch = (lowestPitch + delta).coerceIn(0, 127 - rows) },
            onScrollTime = { ticks -> stopSnap(); scrollTick = (scrollTick + ticks).coerceIn(0f, maxScroll) },
            // Zoom compounds in the state itself, never in rows or pageTicks.
            // Those are computed during composition, and a pinch sends many
            // events per frame, so multiplying them would lose most of the
            // gesture.
            onZoom = { pitchScale, timeScale ->
                if (pitchScale != 1f) {
                    val was = if (zoomRows > 0f) zoomRows else defaultRows.toFloat()
                    val want = (was * pitchScale).coerceIn(MinRows.toFloat(), maxRows.toFloat())
                    // Around the middle of the screen, so the row you were
                    // looking at stays put.
                    val centre = lowestPitch + was.toInt() / 2
                    zoomRows = want
                    lowestPitch = (centre - want.toInt() / 2).coerceIn(0, 127 - want.toInt())
                }
                if (timeScale != 1f) {
                    stopSnap()
                    val was = if (zoomTicks > 0f) zoomTicks else defaultTicks
                    val span = clipLen.toFloat().coerceAtLeast(PPQN.toFloat())
                    val centre = scrollTick + was / 2f
                    val want = (was * timeScale).coerceIn(PPQN.toFloat(), span)
                    zoomTicks = want
                    scrollTick = (centre - want / 2f).coerceIn(0f, (clipLen - want).coerceAtLeast(0f))
                }
            },
            onZoomEnd = { snapToBars() },
            onGestureBegin = { rollHold.begin(editor, trackIndex) },
            drawLength = lastNote.lengthOr(clip.grid),
            onMove = { indices, dTick, dPitch ->
                clip.notes.getOrNull(indices.minOrNull() ?: -1)?.let { lastNote = LastNote(it.length, it.velocity) }
                rollHold.updateClip(sceneId) { base ->
                    base.copy(notes = base.notes.mapIndexed { i, n ->
                        if (i in indices) n.copy(
                            tick = (n.tick + dTick).coerceIn(0, clipLen - 1),
                            pitch = (n.pitch + dPitch).coerceIn(0, 127),
                            // The played position moves with it, so "as played"
                            // keeps the feel.
                            rawTick = n.rawTick?.let { (it + dTick).coerceIn(0, clipLen - 1) },
                        ) else n
                    })
                }
            },
            onResize = { index, newLength ->
                lastNote = lastNote.withLength(newLength)
                clip.notes.getOrNull(index)?.let { lastNote = lastNote.withVelocity(it.velocity) }
                rollHold.updateClip(sceneId) { base ->
                    base.copy(notes = base.notes.mapIndexed { i, n -> if (i == index) n.copy(length = newLength) else n })
                }
            },
            onDraw = { tick, pitch, length ->
                val len = length.coerceAtMost((clipLen - tick).coerceAtLeast(1))
                rollHold.updateClip(sceneId) { base -> base.copy(notes = base.notes + Note(tick, len, pitch, lastNote.velocityOr())) }
                lastNote = lastNote.withLength(len)
            },
            onGestureEnd = { rollHold.end() },
            // The slot the rows are shared over, see RowTarget. Measured here
            // because this is where the count is worked out.
            modifier = Modifier.fillMaxWidth().weight(1f)
                .onSizeChanged { rollPx = it.height }.then(lockEdge),
        )
        }
        val noteLaneSlot: @Composable (Dp) -> Unit = { open ->
        NoteLane(
            clip = clip,
            ticksPerBar = ticksPerBar,
            playheadTick = playhead,
            firstTick = firstTick,
            visibleTicks = visibleTicks,
            prop = noteProp,
            onProp = { noteProp = it },
            // The drum grid gives every hit a whole cell, the roll draws the
            // note's length. The lane centres its bars on whichever is above
            // it.
            cellWide = steps && kind == MachineKind.Drums,
            pitchFilter = notePitch,
            onPitchFilter = { notePitch = it },
            // A drum voice by its short name, anything else by the note name
            // spelled like the roll's gutter.
            pitchName = { p ->
                voices.firstOrNull { it.note == p }?.short
                    ?: noteName(p, Scales.spellingFor(song, track))
            },
            onGestureBegin = { laneHold.begin(editor, trackIndex) },
            // Absolute, not relative: the gesture is applied to the base the
            // editor captured, so sweeping back over a note settles on the last
            // value instead of adding up.
            onSet = { values ->
                if (noteProp == NoteProp.Velocity) values.values.lastOrNull()?.let { lastNote = lastNote.withVelocity((it * 127f).roundToInt()) }
                laneHold.updateClip(sceneId) { base ->
                    val notes = base.notes.toMutableList()
                    for ((i, v) in values) {
                        val n = notes.getOrNull(i) ?: continue
                        notes[i] = when (noteProp) {
                            NoteProp.Velocity -> n.copy(velocity = (v * 127f).roundToInt().coerceIn(1, 127))
                            NoteProp.Chance -> n.copy(chance = (v * 100f).roundToInt().coerceIn(0, 100))
                            NoteProp.Ratchet -> n.copy(ratchet = (v * 8f).roundToInt().coerceIn(1, 8))
                            NoteProp.Nudge ->
                                n.copy(nudge = ((v - 0.5f) * 2f * NUDGE_RANGE).roundToInt()
                                    .coerceIn(-NUDGE_RANGE, NUDGE_RANGE))
                            // The same y mapping as the rest of the lane: the
                            // bottom is Always and the top is the last of the
                            // Nth family.
                            NoteProp.Cond -> {
                                val all = com.rm.acidulous.model.Trig.inOrder
                                val at = (v * (all.size - 1)).roundToInt().coerceIn(0, all.size - 1)
                                n.copy(trig = all[at])
                            }
                            NoteProp.Words -> n
                        }
                    }
                    base.copy(notes = notes)
                }
            },
            onGestureEnd = { laneHold.end() },
            selection = if (steps) emptySet() else selection,
            collapsed = noteFolded,
            onToggleCollapse = {
                if (landscape) UiPrefs.foldNoteLaneLand(!noteFolded) else UiPrefs.foldNoteLane(!noteFolded)
            },
            words = sings,
            onWords = { wordsFrom = it },
            // The same height as the automation strip below it.
            modifier = Modifier.fillMaxWidth().height(if (noteFolded) 24.dp else open).padding(top = 4.dp),
        )
        }

        val automationSlot: @Composable (Dp) -> Unit = { open ->
        val resources = AppStrings
        val laneWord: (String) -> String = { resources.panelWord(it) }
        // Automation: the parameter strip under the notes.
        AutomationStrip(
            clip = clip,
            ticksPerBar = ticksPerBar,
            // Under a tape, every pass of the scene side by side, like the
            // lanes above, so the playheads are in the same place.
            playheadTick = if (kind == MachineKind.Audio) { { cyclePlayhead()?.toLong() } } else playhead,
            firstTick = firstTick,
            visibleTicks = visibleTicks,
            passes = if (kind == MachineKind.Audio) scene.repeat.coerceAtLeast(1) else 1,
            laneKeys = laneKeys,
            nameOf = { com.rm.acidulous.model.laneLabel(track, it, laneWord) },
            shortOf = { com.rm.acidulous.model.laneShortLabel(track, it, laneWord) },
            selected = laneKey,
            onSelect = { laneKey = it },
            onGestureBegin = { autoHold.begin(editor, trackIndex) },
            onDraw = { key, points ->
                autoHold.updateClip(sceneId) { base ->
                    // A pedal is up or down, so drawing snaps to one or the
                    // other, and only where it changes; a piano's pedal can
                    // be drawn part of the way down.
                    val pedal = com.rm.acidulous.model.isPedalLane(key) && !MachineUi.halfPedal(track.machine.type)
                    var lane = base.automation[key]
                        ?: com.rm.acidulous.model.newLaneFor(key, points.keys.minOrNull() ?: 0)
                    for ((t, v) in points) lane = lane.withPoint(t, if (pedal) (if (v >= 0.5f) 1f else 0f) else v)
                    if (pedal) lane = lane.copy(points = lane.points.filterIndexed { i, p -> i == 0 || lane.points[i - 1].value != p.value })
                    base.copy(automation = base.automation + (key to lane))
                }
            },
            onGestureEnd = { autoHold.end() },
            onClear = { key -> editor.editClip(trackIndex, sceneId) { c -> c.copy(automation = c.automation - key) } },
            collapsed = autoFolded,
            onToggleCollapse = {
                if (landscape) UiPrefs.foldAutomationLand(!autoFolded) else UiPrefs.foldAutomation(!autoFolded)
            },
            modifier = Modifier.fillMaxWidth().height(if (autoFolded) 24.dp else open).padding(top = 4.dp),
            baseOf = { key -> com.rm.acidulous.engine.EngineSync.documentValue(track, key) },
        )
        }
        // [bar] and [body] are the machine panel's two halves. Upright they're
        // drawn together. Sideways the header runs down the left edge and the
        // cards are on the right with the roll between, so each is placed
        // separately. The fx slots and the mixer have their own headers and are
        // all body.
        //
        // A desktop window reads the header across, at the left of the
        // keyboard's strip, instead of turned down the left edge. A tape has no
        // strip, so it keeps the column.
        val barInStrip = com.rm.acidulous.AppHost.current.onDesktop && landscape &&
            panel == 0 && kind != MachineKind.Audio
        // With the second screen up, the patch bar and its fold are on it, so the bar leaves this one.
        val companion = AppState.secondScreenShown.value && UiPrefs.secondScreen
        // fxMax is how tall the fx slots may be; the upright layout works it out from the screen below.
        val panelSlot: @Composable (bar: Boolean, body: Boolean, fxMax: Dp) -> Unit = { bar, body, fxMax ->
        androidx.compose.runtime.CompositionLocalProvider(LocalPatchWindow provides patchWindow, LocalRoomCapture provides roomCapture) {
        // The machine panel (knobs go to the engine as gestures and into the document as undo
        // steps), or behind the fx toggle the track's two insert slots.
        if (panel == 1) { if (body) SlotsPanel(SlotKind.Effects, track, trackIndex, editor, Modifier.fillMaxWidth().padding(top = 4.dp).then(if (landscape) Modifier.fillMaxHeight() else Modifier), fxMax) }
        else if (panel == 2) {
            // Upright it gets the fx panel's band, so the roll keeps its floor and the keys their height.
            val band = if (!landscape && !square) Modifier.heightIn(max = editorMixerMax(song, fxMax)) else Modifier
            if (body) MixerPanel(
                song, editor, rackPeaks, masterPeak, clickOn, onClick, Modifier.fillMaxWidth().padding(top = 4.dp).then(band),
                openStrip = mixerStrip, onOpenStrip = if (landscape) ({ mixerStrip = it }) else null,
                setStrips = true,
            )
        }
        else TrackMachinePanel(
            track, trackIndex, editor, actions, selectedPad, sceneId,
            bar = bar && !companion, body = body, vertical = landscape,
            barInRow = barInStrip && !body,
            modifier = if (barInStrip && !body) Modifier
                else Modifier.fillMaxWidth()
                    .then(if (landscape) Modifier.fillMaxHeight() else Modifier.padding(top = 4.dp)),
        )
        }
        }
        // The performance controls are with the keys, see PlayStrip. The mod
        // wheel is per track in AppState, shared with the second screen.
        val mod by AppState.modWheel(track.id)
        // Not a gesture, so opening a track doesn't write a lane point.
        LaunchedEffect(trackIndex) { NativeEngine.controlChange(deck.rack(trackIndex), 1, (mod * 127f).toInt(), record = false) }

        // [grip] is the drag that moves the divider above the keys. Empty in
        // landscape, where there's no divider.
        // With the second screen up, what it shows leaves this one: its keys or pads take the
        // strip off, its machine panel takes the panel off, so the roll gets the height or width.
        val dropKeys = companion && UiPrefs.secondPageTrack == 0
        val dropPanel = companion && UiPrefs.secondPageTrack == 1 && panel == 0
        val keysSlot: @Composable (Dp, Modifier) -> Unit = { height, grip ->
            if (!dropKeys) PlayStrip(
                song, track, trackIndex, editor, height,
                selectedPad, { selectedPad = it },
                onOpenModifier = { modifierSlot = it },
                onOpenScale = { scaleDialog = true },
                grip = grip,
                bar = if (barInStrip) ({ panelSlot(true, false, FX_PANEL_MAX_H) }) else null,
                onEmptyPad = { pad -> if (MachineUi.acceptsSamples(track.machine.type)) actions.importSample(deck.rack(trackIndex), pad) },
            )
        }
        val pad = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
        if (landscape) {
            // Landscape: every row from portrait becomes a column, and the
            // keyboard takes the whole bottom. PianoKeys shows two octaves
            // there from its own measured width. Above it four columns: the
            // machine header on the left edge, the roll and lanes, the
            // machine's cards, and the transport on the right edge.
            //
            // Each edge column folds towards its edge.
            val panelFolded = UiPrefs.panelFolded
            // No fixed heights in landscape. The keyboard takes a share of the
            // window (dragged with the divider under the roll and remembered in
            // UiPrefs), the lanes take a share of what's left, and the roll
            // takes the rest.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val total = maxHeight
                // Live while the finger is down, saved when it lifts, so the
                // pref isn't written every frame.
                var frac by remember { mutableFloatStateOf(UiPrefs.keysFractionLand) }
                // Folded, it's just its control row, the share doesn't apply
                // and there's no grip.
                val keysFolded = UiPrefs.keysFolded
                val foldedH = if (kind == MachineKind.Drums) PADS_FOLDED_H else KEYS_FOLDED_H
                // No instrument means the lanes get its height. On a tablet the
                // share is capped at an instrument's height, otherwise a third
                // of a landscape tablet is a huge keyboard and the roll runs
                // short of rows.
                val keysH = if (kind == MachineKind.Audio || dropKeys) 0.dp
                            else if (keysFolded) foldedH
                            else (if (large) (total * frac).coerceAtMost(LARGE_KEYS_LAND_MAX) else total * frac)
                                // The pads' bar is taller than it was, so they get that back.
                                .let { if (kind == MachineKind.Drums) it + PADS_BAR_EXTRA else it }
                // An open lane gets about a quarter of what's above the
                // keyboard, with a floor at the height a finger needs to set a
                // value.
                val laneH = ((total - keysH) * 0.26f).coerceAtLeast(LaneMinH)
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f).then(pad),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Only a machine has a patch header, the fx slots and
                        // the mixer carry their own and are all body. It's
                        // never folded itself and holds the mark that folds the
                        // cards.
                        if (panel == 0 && !barInStrip && !companion) Column(
                            Modifier.width(PATCH_W).fillMaxHeight(),
                        ) { panelSlot(true, false, FX_PANEL_MAX_H) }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Column(Modifier.fillMaxSize()) {
                                gridSlot()
                                // A tape has no notes, so no note lane. Its mute
                                // automation is in the strip below, which stays.
                                if (kind != MachineKind.Audio) noteLaneSlot(laneH)
                                automationSlot(laneH)
                            }
                            val strip = mixerStrip
                            if (panel == 2 && strip != null) MixerStripPanel(
                                song, editor, strip, rackPeaks, masterPeak, clickOn, onClick,
                                onGone = { mixerStrip = null },
                                modifier = Modifier.align(Alignment.CenterEnd),
                            )
                        }
                        // The cards do their own scrolling (see GroupRow), so
                        // there's no scroller here. Folded, they're gone and
                        // the roll gets the width, and the strip on the left
                        // keeps the fold mark.
                        //
                        // Two knobs wide on every screen size.
                        if ((!panelFolded || panel != 0) && !dropPanel) Column(
                            Modifier.width(CONTROL_W).fillMaxHeight(),
                        ) { panelSlot(false, true, Dp.Infinity) }
                    }
                    keysSlot(
                        keysH,
                        if (keysFolded) Modifier else keysGrip(
                            onDrag = { dy -> frac = ((keysH - dy) / total).coerceIn(KeysFractionMin, KeysFractionMax) },
                            onEnd = { UiPrefs.chooseKeysFraction(frac) },
                        ),
                    )
                }
            }
        } else if (square) {
            // Square: the roll on top and one thing under it. The lanes start
            // folded, and the keyboard and panel take turns in the lower part
            // (the keys pill in the footer toggles, fx and the mixer bring the
            // panel up). The roll keeps the rest, never less than
            // [SquareRollMin].
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val total = maxHeight
                val keysFolded = UiPrefs.keysFolded
                val keysShown = (if (dropKeys) false else if (dropPanel) true else squareKeys) && kind != MachineKind.Audio
                val keysH = if (keysFolded) {
                    if (kind == MachineKind.Drums) PADS_FOLDED_H else KEYS_FOLDED_H
                } else {
                    (total * SquareKeysShare).coerceAtMost((total - SquareRollMin).coerceAtLeast(0.dp))
                }
                Column(Modifier.fillMaxSize().then(pad)) {
                    gridSlot()
                    if (kind != MachineKind.Audio) noteLaneSlot(LaneH)
                    automationSlot(LaneH)
                    if (keysShown) {
                        keysSlot(keysH, Modifier)
                    } else if (!dropPanel) {
                        Box(Modifier.fillMaxWidth().heightIn(max = (total - SquareRollMin).coerceAtLeast(0.dp))) {
                            Column { panelSlot(true, true, FX_PANEL_MAX_H) }
                        }
                    }
                }
            }
            footerSlot()
        } else {
            // The bar is outside the padding so it reaches the screen edges
            // like the arranger's. Everything above keeps its margins.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // The fx slots take what the lanes and the roll's floor leave,
            // never less than they always had.
            val lanes = (if (noteFolded || kind == MachineKind.Audio) 24.dp else LaneH) + (if (autoFolded) 24.dp else LaneH)
            // The instrument's height before the drag's stretch. The base is
            // divided by the interface scale (see below). Note pads get at
            // least two rows.
            val notePads = kind == MachineKind.Keyboard && UiPrefs.usesGrid(track.id)
            val keysBase = ((if (kind == MachineKind.Drums) PADS_H else KEYS_H) / scale * (if (large) LARGE_KEYS else 1f))
                .let { if (notePads) it.coerceAtLeast(GridStripMin) else it }
            // The stretch is shared with keys tracks and goes down to a third,
            // so the pads' height is clamped to two rows here, not the stretch.
            val stretched = (keysBase * keysStretch).let { if (notePads) it.coerceAtLeast(GridStripLeast) else it }
            val keysTaken = if (kind == MachineKind.Audio || dropKeys) 0.dp
                else if (UiPrefs.keysFolded) (if (kind == MachineKind.Drums) PADS_FOLDED_H else KEYS_FOLDED_H)
                else stretched
            val fxPanelMax = (maxHeight - lanes - keysTaken - FxRollMin).coerceAtLeast(FxUprightMin)
            Column(Modifier.fillMaxSize().then(pad)) {
                gridSlot()
                if (kind != MachineKind.Audio) noteLaneSlot(LaneH)
                automationSlot(LaneH)
                if (!dropPanel) panelSlot(true, true, fxPanelMax)
                // Upright the instrument can be dragged taller too, with the
                // same handle as in landscape. The height comes from the roll,
                // so the drag stops when the roll hits its floor. It's a
                // multiplier on the stated height, see UiPrefs.keysStretch.
                //
                // The base height is divided by the interface scale so the
                // keyboard stays the same physical size and the roll gets the
                // extra height, as taller rows. At 1.0 this changes nothing. A
                // tablet's keys are 1.5x taller.
                val keysH = if (kind == MachineKind.Audio || dropKeys) 0.dp else stretched
                keysSlot(
                    if (UiPrefs.keysFolded) {
                        if (kind == MachineKind.Drums) PADS_FOLDED_H else KEYS_FOLDED_H
                    } else {
                        keysH
                    },
                    if (UiPrefs.keysFolded) Modifier else keysGrip(
                        onDrag = { dy ->
                            // From the state, not the composed height. A drag
                            // sends many events per frame and keysH is computed
                            // during composition, so subtracting from it would
                            // lose most of the drag. Same rule as the zoom.
                            val live = keysBase * keysStretch
                            // What the roll can spare, no more.
                            val spare = (rollDp.dp - RollMinH).coerceAtLeast(0.dp)
                            val want = (live - dy).coerceAtMost(live + spare)
                            keysStretch = (want / keysBase).coerceIn(KeysStretchMin, KeysStretchMax)
                        },
                        onEnd = { UiPrefs.chooseKeysStretch(keysStretch) },
                    ),
                )
            }
            }
            footerSlot()
        }
    }

    if (modifierSlot >= 0) {
        SlotDialog(
            SlotKind.Modifiers, track, trackIndex, modifierSlot, editor,
            fixedType = if (modifierSlot == EV_CHORD) "Chord" else "Arp",
        ) { modifierSlot = -1 }
    }

    if (generateDialog) {
        GenerateDialog(
            editor = editor,
            trackIndex = trackIndex,
            sceneId = sceneId,
            base = clip,
            clipTicks = clipLen,
            ticksPerBeat = PPQN * 4 / song.signatureOf(scene).unit,
            pitchClasses = Scales.activeFor(song, track),
            voices = if (kind == MachineKind.Drums) voices else emptyList(),
            spelling = Scales.spellingFor(song, track),
            onDismiss = { generateDialog = false; selection = emptySet() },
        )
    }
    if (quantiseDialog) {
        QuantiseDialog(
            song = song,
            editor = editor,
            trackIndex = trackIndex,
            sceneId = sceneId,
            base = clip,
            clipTicks = clipLen,
            which = selection.takeIf { it.isNotEmpty() },
            onDismiss = { quantiseDialog = false; selection = emptySet() },
        )
    }
    // Guarded, since the notes can change under the window (a recording, an undo).
    wordsFrom?.takeIf { sings && it in clip.notes.indices }?.let { from ->
        // Opened from a note that's selected with others: the line goes
        // over the selection. From any other note, just its syllable.
        val over = selection.takeIf { from in it && it.size > 1 && it.all { i -> i in clip.notes.indices } }.orEmpty()
        WordsDialog(
            clip = clip,
            from = from,
            only = over,
            single = over.isEmpty(),
            accent = com.rm.acidulous.model.lyrics.Accent.of(com.rm.acidulous.model.MachineUi.wordsAccent(track.machine.type, track.machine.params)),
            onDismiss = { wordsFrom = null },
            onApply = { notes ->
                editor.editClip(trackIndex, sceneId) { it.copy(notes = notes) }
                wordsFrom = null
            },
        )
    }
    if (scaleDialog) {
        ScaleDialog(
            current = currentScale(),
            onDismiss = { scaleDialog = false },
            onApply = { applyScale(it); scaleDialog = false },
        )
    }
}

/**
 * The smallest roll worth leaving, which stops the keyboard drag. Below this
 * the grid is three rows and a ruler. If you want the instrument bigger, fold
 * the roll.
 */
private val RollMinH = 96.dp

/** The smallest roll the square editor leaves, whatever is under it. */
private val SquareRollMin = 140.dp

/** The fx slots' height where nothing works out a bigger one: about two full slots. */
private val FX_PANEL_MAX_H = 300.dp

/** What the roll keeps upright when the fx slots grow into a tall screen, the keyboard's strip included. */
private val FxRollMin = 200.dp

/**
 * The least the fx slots get upright, even from the roll: one slot open with
 * a row of knobs and the other three empty, so a phone shows them without
 * scrolling.
 */
private val FxUprightMin = 330.dp

/**
 * The keyboard's share of the square editor's height, not counting header and
 * footer.
 */
private const val SquareKeysShare = 0.40f

/** Narrow, because upright the row it ends has about 20 dp to spare. */
/**
 * The drag that moves the edge between the roll and the keyboard.
 *
 * A Modifier since there's nothing to draw. It goes on the blank parts of the
 * performance row and on the gap above the drum pads.
 *
 * [onDrag] has to be re-read, not captured. pointerInput(Unit) builds its block
 * once, and where the edge is changes every frame of the drag, hence
 * rememberUpdatedState.
 */
@Composable
private fun keysGrip(onDrag: (Dp) -> Unit, onEnd: () -> Unit): Modifier {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    return Modifier.pointerInput(Unit) {
        // The wheel and stepper inside this get the touch first and consume at
        // the slop, which cancels this. So a finger on the wheel rolls it and a
        // finger on the blank beside it moves the edge.
        detectDragGestures(onDragEnd = { end() }, onDragCancel = { end() }) { change, amount ->
            change.consume()
            drag(with(density) { amount.y.toDp() })
        }
    }
}


/**
 * What's left at the bottom when the instrument is folded: its control row
 * only. For the keyboard that's the performance strip (6 dp padding and a 26 dp
 * row), for the pads the strip above them. The roll gets the rest.
 */
private val KEYS_FOLDED_H = 32.dp
private val PADS_FOLDED_H = PadsGrip

/**
 * The shortest an open lane can be. Below this it's too short to set a value by
 * dragging. Upright lanes are [LaneH] and never get here, sideways they take a
 * share of what the keyboard leaves and can.
 */
private val LaneMinH = 56.dp

/** Lane height upright, where there's room. */
private val LaneH = 88.dp

/**
 * How many rows the roll shows at the base interface scale.
 *
 * 16 rather than two full octaves, so every row can show its name and be hit
 * with a finger. The arrows move the window. Fewer in landscape, since a row
 * shorter than about 11 dp loses its name.
 *
 * This is a base, not the answer. The chrome around the roll grows with the
 * interface scale, so rowsForSlot in ui/UiScale.kt keeps the roll's share and
 * gives fewer, taller rows above 1.0.
 */
private const val ROWS = 16
private const val ROWS_LAND = 12
private const val PAGE_BARS = 2

// Pinch limits. 6 rows is half an octave. 36 is three octaves, at which a row
// is about 4 dp on a phone.
private const val MinRows = 6
private const val MaxRows = 36

// Landscape shows twice as much clip since the roll is about twice as wide.
private const val PAGE_BARS_LAND = 4
/**
 * How wide the machine's cards are in landscape: two portrait knobs.
 *
 * 58 each plus 6 between, 12 of Group's padding, 12 of the panel's own, 22 for
 * the rotated section tabs plus 4 beside them, and the rest for the scrollbar
 * and slack. Any narrower and the second knob wraps to its own line.
 */
private val CONTROL_W = 180.dp
private val LARGE_KEYS_LAND_MAX = 180.dp

/**
 * The left edge column in landscape. Exactly a rotated BarIcon plus the panel's
 * padding, the same 40 dp the bar is tall in portrait, so the strip is the same
 * thickness either way. The fold in it puts away the cards on the right of the
 * roll, not this strip, so the strip has no folded width.
 */
private val PATCH_W = 40.dp
private val KEYS_H = 104.dp
private const val LARGE_KEYS = 1.5f
// Pads are sized like the keyboard, since they're a playing surface. Smaller
// and the rows get too small for a finger. Includes the 36 dp bar.
private val PADS_H = 150.dp
private val KEYS_H_LAND = 92.dp
// Landscape pad rows come out at 44.5 dp, just under the usual minimum, since
// the grid gets first claim on the ~360 dp of height.
private val PADS_H_LAND = 104.dp
// The pads' bar went from 18 to 36 dp.
private val PADS_BAR_EXTRA = 18.dp

@Composable
private fun KeyboardKey(note: Int, rack: Int, modifier: Modifier = Modifier) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (pressed) Acid.colors.teal else Acid.colors.knobPointer)
            .pointerInput(note, rack) {
                var down = false
                try {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                            val now = currentEvent.changes.any { it.pressed }
                            if (now != down) {
                                down = now
                                pressed = now
                                if (now) NativeEngine.noteOn(rack, note, 100) else NativeEngine.noteOff(rack, note)
                            }
                        }
                    }
                } finally {
                    // A cancelled gesture never reports the finger lifting.
                    if (down) NativeEngine.noteOff(rack, note)
                    pressed = false
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(note.toString(), color = Acid.colors.onAccent, fontSize = 9.sp, modifier = Modifier.padding(bottom = 4.dp))
    }
}
