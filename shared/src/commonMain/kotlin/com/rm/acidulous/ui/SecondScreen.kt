package com.rm.acidulous.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.AppState
import com.rm.acidulous.BottomPickers
import com.rm.acidulous.PresetChoice
import com.rm.acidulous.rememberOpenDocument
import com.rm.acidulous.util.format
import com.rm.acidulous.rememberOpenDocuments
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.withImpulseChanged
import com.rm.acidulous.model.withSetting
import com.rm.acidulous.ScaledTheme
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.Screen
import com.rm.acidulous.model.MachineKind
import com.rm.acidulous.model.MachineUi
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid

/**
 * Everything the second screen draws, with the same scale, theme and
 * language as the main one. It works on [AppState], so it plays the track
 * the main screen plays.
 */
@Composable
fun SecondScreenRoot() {
    // Set before anything here makes a file picker, so they know they are on the second screen.
    CompositionLocalProvider(LocalSecondScreen provides true) { SecondScreenContent() }
}

@Composable
private fun SecondScreenContent() {
    val song by AppState.song
    // The bottom's own pickers, so the system's file window opens on this display.
    val sample = rememberOpenDocument { AppState.pickerResults?.sample?.invoke(it) }
    val kit = rememberOpenDocuments { AppState.pickerResults?.kit?.invoke(it) }
    val soundFont = rememberOpenDocument { AppState.pickerResults?.soundFont?.invoke(it) }
    val zones = rememberOpenDocuments { AppState.pickerResults?.zones?.invoke(it) }
    DisposableEffect(Unit) {
        val mine = BottomPickers(sample, kit, soundFont, zones)
        AppState.bottomPickers = mine
        onDispose { if (AppState.bottomPickers === mine) AppState.bottomPickers = null }
    }
    // Windows asked for here go away with the screen.
    DisposableEffect(Unit) {
        onDispose {
            AppState.sampleEdit.value = AppState.sampleEdit.value?.takeIf { !it.third }
            AppState.presetChoice.value = AppState.presetChoice.value?.takeIf { !it.bottom }
            AppState.patchEdit.value = null
        }
    }
    ScaledTheme(UiPrefs.secondUiScale, SecondMinLongEdgeDp) {
        CompositionLocalProvider(
            LocalSongMappings provides song.mappings,
            LocalRoomChanged provides { old, new -> AppState.editor.editSong { it.withImpulseChanged(old, new) } },
            LocalSecondScreen provides true,
        ) {
            SecondFocus()
            Box(
                Modifier.fillMaxSize().background(Acid.colors.bg)
                    .onFocusChanged { KeyHub.secondAnyFocused = it.hasFocus },
            ) {
                SecondScreen()
                BottomWindows()
            }
        }
    }
}

/** Where arrows start on this screen when the keys are moved here and nothing has focus. */
@Composable
private fun SecondFocus() {
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    DisposableEffect(focusManager) {
        val mine: () -> Boolean = {
            // Keyboard mode, so the focus ring shows after a touch.
            if (inputMode.inputMode != androidx.compose.ui.input.InputMode.Keyboard) {
                inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)
        }
        KeyHub.secondFocusFirst = mine
        onDispose {
            if (KeyHub.secondFocusFirst === mine) KeyHub.secondFocusFirst = { false }
            KeyHub.secondAnyFocused = false
        }
    }
}

/** The windows a bottom panel opened: the sample editor, the SoundFont's presets and Nexus's graph. */
@Composable
private fun BottomWindows() {
    var sample by AppState.sampleEdit
    sample?.takeIf { it.third }?.let { (rack, pad) ->
        ForRack(rack) { song, track, editor -> SampleDialog(song.tracks[track], track, pad, editor) { sample = null } }
    }
    var preset by AppState.presetChoice
    preset?.takeIf { it.bottom }?.let { PresetChoiceWindow(it) { preset = null } }
    var patch by AppState.patchEdit
    patch?.let { (rack, _) ->
        ForRack(rack) { song, track, editor ->
            PatchScreen(song.tracks[track], track, editor, { patch = null }, Modifier.fillMaxSize().background(Acid.colors.bg))
        }
    }
}

/** Which SoundFont preset to play, as a list. */
@Composable
fun PresetChoiceWindow(choice: PresetChoice, onDone: () -> Unit) {
    fun label(line: String): String {
        val f = line.split('|')
        return if (f.size >= 3) "%03d:%03d  %s".format(f[0].toIntOrNull() ?: 0, f[1].toIntOrNull() ?: 0, f[2]) else line
    }
    PickerDialog(
        title = stringResource(Res.string.app_soundfont_preset),
        options = choice.presets.map { label(it) },
        onDismiss = onDone,
    ) { chosen ->
        val index = choice.presets.indexOfFirst { label(it) == chosen }
        val (deck, track) = AppState.songTrackOf(choice.rack) ?: (null to -1)
        if (index >= 0) deck?.editor?.edit(track) { t -> t.withSetting("sf2preset", index.toString()) }
        onDone()
    }
}

/**
 * What goes with the main screen. Under the song screen: the mixer or the
 * effects of the track being played. Under a track's editor: its keys or pads,
 * or its machine's panel. The page last chosen for each is kept in [UiPrefs].
 * Windows opened here open on this screen.
 */
@Composable
private fun SecondScreen() {
    val hooks by AppState.hooks
    val top by AppState.screen
    val rack by AppState.midiTrack
    // The editor's track, or the one notes go to.
    val (trackIndex, sceneId) = when (val s = top) {
        is Screen.Edit -> s.track to s.sceneId
        is Screen.Patch -> s.track to s.sceneId
        Screen.Main -> rack to ""
    }
    // The song the track pages act on: the top's track's, or under the grid the
    // one notes are played on. The mixer and fx under the grid show the focused song.
    val trackDeck = when (val s = top) {
        is Screen.Edit -> AppState.queue.deckOf(s.song)
        is Screen.Patch -> AppState.queue.deckOf(s.song)
        Screen.Main -> AppState.playedDeck
    }
    val mixDeck = AppState.queue.focusedDeck
    val song = trackDeck.shownSong() ?: AppState.song.value
    val editor = trackDeck.editor ?: AppState.editor
    val mixSong = mixDeck.shownSong() ?: AppState.song.value
    val mixEditor = mixDeck.editor ?: AppState.editor
    CompositionLocalProvider(LocalSongDeck provides trackDeck, LocalCrossfaderRow provides AppState.queue.showsCrossfader) {
        SecondScreenPages(hooks, top, rack, trackIndex, sceneId, song, editor, mixDeck, mixSong, mixEditor)
    }
}

@Composable
private fun SecondScreenPages(
    hooks: com.rm.acidulous.TopHooks?, top: Screen, rack: Int, trackIndex: Int, sceneId: String,
    song: com.rm.acidulous.model.Song, editor: com.rm.acidulous.model.SongEditor,
    mixDeck: com.rm.acidulous.model.SongDeck, mixSong: com.rm.acidulous.model.Song, mixEditor: com.rm.acidulous.model.SongEditor,
) {
    val home = top is Screen.Main
    val queue = AppState.queue
    // Without App's hooks there's nothing but the keys to show. Deck B's
    // page is there while two songs are loaded, the mixer otherwise.
    val chosen = if (hooks == null) 0 else if (home) UiPrefs.secondPageHome else UiPrefs.secondPageTrack
    // Deck B's tab stays through the band that shows where song B was, then goes.
    val deckBTab = queue.twoSongs || AppState.vacantSlot.intValue == 1
    val page = if (home && chosen == DECK_B_PAGE && !deckBTab) 0 else chosen
    // A song with no tracks still has a mixer.
    // A stale index falls back to the first track, and its index goes on with it.
    val index = if (trackIndex in song.tracks.indices) trackIndex else 0
    val track = song.tracks.getOrNull(index) ?: if (home && page != 1) null else return
    var selectedPad by AppState.selectedPad(track?.id ?: "")
    // The fx page: 0 the sends, 1 the master's inserts, 2 a track's. A tap on the track's chip
    // again goes to the next track.
    var fxChip by remember { mutableStateOf(0) }
    var fxTrack by remember { mutableStateOf("") }
    var fxSlot by remember { mutableStateOf(0) }
    val fxIndex = mixSong.tracks.indexOfFirst { it.id == fxTrack }.takeIf { it >= 0 } ?: index.coerceAtMost(mixSong.tracks.lastIndex.coerceAtLeast(0))
    val c = Acid.colors
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // With a track on top, its patch bar takes the name's place. Its fold folds the top
            // screen's cards, so it's there while the keys are here and the cards up there.
            val topHooks = hooks
            if (!home && track != null && topHooks != null) Box(Modifier.weight(1f)) {
                TrackMachinePanel(
                    track, index, editor, remember(topHooks.panel) { topHooks.panel.forSecondScreen() }, selectedPad, sceneId,
                    body = false, barInRow = true, barOnSecond = true, foldable = page == 0,
                )
            } else if (home && page == DECK_B_PAGE) Box(Modifier.weight(1f)) {
                AppState.deckB.value?.Header(28.dp)
            } else if (home && page !in 2..3 && queue.twoSongs) {
                // With two songs, ⇄ in the corner (or a tap on the name) shows the
                // other one here and makes it the touched song everywhere. ⇄ comes
                // first so it stays put when the name changes.
                val swap = stringResource(Res.string.second_other_song)
                Row(
                    Modifier.weight(1f).fillMaxHeight()
                        .clickable(onClickLabel = swap) { queue.focus(!queue.focusQueued) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("⇄", color = c.accent, fontSize = 17.sp, modifier = Modifier.padding(end = 10.dp))
                    Text(
                        mixSong.name, color = c.textHi, fontSize = 15.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else Text(
                if (home && page !in 2..3 || track == null) mixSong.name else track.name,
                color = c.textHi, fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (hooks != null && home) {
                // The perform pages, before fx and mix: 2 hold, 3 pad, 4 live.
                stringArrayResource(Res.array.main_panel_pages).drop(1).forEachIndexed { i, name ->
                    PageTab(name, page == i + 2) { UiPrefs.chooseSecondPage(true, i + 2) }
                }
            }
            if (hooks != null) {
                // Page numbers and their order on screen: fx then mix under the song screen.
                val tabs = if (home) {
                    listOf(1 to stringResource(Res.string.edit_fx), 0 to stringResource(Res.string.second_mix)) +
                        if (deckBTab) listOf(DECK_B_PAGE to stringResource(Res.string.second_deck_b)) else emptyList()
                }
                else listOf(
                    0 to stringResource(if (track != null && MachineUi.kindOf(track.machine) == MachineKind.Drums) Res.string.edit_pads else Res.string.edit_keys),
                    1 to stringResource(Res.string.second_panel),
                )
                tabs.forEach { (i, name) -> PageTab(name, page == i) { UiPrefs.chooseSecondPage(home, i) } }
            }
        }
        val body = Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)
        val h = hooks
        // Its own state, so the position changing every poll doesn't rebuild the screen.
        val scene by remember(h) { androidx.compose.runtime.derivedStateOf { h?.scene?.invoke() ?: 0 } }
        when {
            h != null && home && page == 2 -> HoldPage(song, editor, rack, h.perform, body, fill = true)
            h != null && home && page == 3 -> PadPage(song, editor, rack, h.perform, body, fill = true)
            h != null && home && page == 4 -> CompositionLocalProvider(LocalSongDeck provides mixDeck) {
                LivePage(mixSong, mixEditor, h.playing(), scene, body, fill = true)
            }
            h != null && home && page == DECK_B_PAGE -> AppState.deckB.value?.let { it.Show(body) }
            track == null || h != null && home && page == 0 -> if (h != null) CompositionLocalProvider(LocalSongDeck provides mixDeck) {
                MixerPanel(mixSong, mixEditor, h.rackPeaks, h.masterPeak, h.clickOn(), h.onClick, body, fill = true, setStrips = true)
            }
            h != null && home -> CompositionLocalProvider(LocalSongDeck provides mixDeck) { BoxWithConstraints(body) {
                // Too narrow for two slots side by side, one slot shows at a time, picked by number.
                val slots = when (fxChip) {
                    0 -> com.rm.acidulous.model.SEND_SLOTS
                    1 -> com.rm.acidulous.model.MASTER_INSERT_SLOTS
                    else -> SlotKind.Effects.slots
                }
                val single = maxWidth < 640.dp
                val shown = fxSlot.coerceIn(0, slots - 1)
                Column(Modifier.fillMaxSize()) {
                    FxChips(
                        fxChip, mixSong.tracks.getOrNull(fxIndex)?.name.orEmpty(),
                        onChip = { fxChip = it; fxSlot = 0 },
                        onTrack = {
                            if (fxChip == 2 && mixSong.tracks.size > 1) fxTrack = mixSong.tracks[(fxIndex + 1) % mixSong.tracks.size].id
                            fxChip = 2
                            fxSlot = 0
                        },
                        slots = if (single) slots else 0, slot = shown, onSlot = { fxSlot = it },
                    )
                    SecondFxPage(
                        fxChip, mixSong, mixSong.tracks.getOrNull(fxIndex), fxIndex, mixEditor,
                        Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp),
                        only = if (single) shown else -1,
                    )
                }
            } }
            h != null && page == 1 -> Box(body) {
                CompositionLocalProvider(LocalPanelGrid provides true) {
                    TrackMachinePanel(
                        track, index, editor, remember(h.panel) { h.panel.forSecondScreen() }, selectedPad, sceneId,
                        bar = false, foldable = false, modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            else -> PlayArea(song, editor, track, index, selectedPad, { selectedPad = it }, body)
        }
        // The set's crossfader, on every page, unless it's set to the main screen. With auto-hide
        // the strip keeps its room while it's away.
        if (queue.showsCrossfader && UiPrefs.crossfaderOn != CrossfaderOn.Main) {
            val strip = Modifier.fillMaxWidth().padding(top = 4.dp).height(24.dp)
            if (crossfaderWanted(queue)) CrossfaderLine(queue, mixSong.name, strip, compact = true) else Spacer(strip)
        }
    }
}

/** The editor's playing strip with the keys or pads filling the room. */
@Composable
private fun PlayArea(
    song: com.rm.acidulous.model.Song, editor: com.rm.acidulous.model.SongEditor, track: com.rm.acidulous.model.Track, rack: Int,
    selectedPad: Int, onSelectPad: (Int) -> Unit, modifier: Modifier,
) {
    var modifierSlot by remember(rack) { mutableStateOf(-1) }
    var scaleDialog by remember(rack) { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        PlayStrip(
            song, track, rack, editor, maxHeight,
            selectedPad, onSelectPad,
            onOpenModifier = { modifierSlot = it },
            onOpenScale = { scaleDialog = true },
            foldable = false,
            roomy = true,
        )
    }
    if (modifierSlot >= 0) {
        SlotDialog(
            SlotKind.Modifiers, track, rack, modifierSlot, editor,
            fixedType = if (modifierSlot == EV_CHORD) "Chord" else "Arp",
        ) { modifierSlot = -1 }
    }
    if (scaleDialog) {
        ScaleDialog(
            current = scaleSettingOf(track),
            onDismiss = { scaleDialog = false },
            onApply = { applyScaleTo(editor, rack, it); scaleDialog = false },
        )
    }
}

/**
 * The fx page's chips: the sends, the master, and a track by name. With [slots]
 * above 0, the slot numbers follow on the right to pick the one slot shown.
 */
@Composable
private fun FxChips(
    chip: Int, trackName: String, onChip: (Int) -> Unit, onTrack: () -> Unit,
    slots: Int, slot: Int, onSlot: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(28.dp).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PageTab(stringResource(Res.string.second_sends), chip == 0) { onChip(0) }
        PageTab(stringResource(Res.string.mixer_master), chip == 1) { onChip(1) }
        Box(Modifier.weight(1f, fill = false)) {
            PageTab(trackName + if (chip == 2) " \u25B8" else "", chip == 2, onTrack)
        }
        if (slots > 0) {
            Box(Modifier.weight(1f))
            for (i in 0 until slots) PageTab("${i + 1}", i == slot) { onSlot(i) }
        }
    }
}

/** One of the header's pages. */
@Composable
private fun PageTab(label: String, on: Boolean, onClick: () -> Unit) {
    val c = Acid.colors
    Box(
        Modifier.fillMaxHeight().clip(RoundedCornerShape(4.dp))
            .background(if (on) c.accent.copy(alpha = 0.25f) else c.raised)
            .clickable(onClick = onClick)
            .choice(label, on, tab = true)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) c.accent else c.textMid, fontSize = 13.sp, maxLines = 1) }
}

/** The second screen's page under the song screen with song B's grid. */
private const val DECK_B_PAGE = 5
