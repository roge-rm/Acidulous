package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import com.rm.acidulous.util.format

import androidx.compose.ui.layout.onSizeChanged
import com.rm.acidulous.model.VenueRooms
import com.rm.acidulous.model.withSlotSetting
import com.rm.acidulous.model.withGroupInsertBypass
import com.rm.acidulous.model.withGroupInsertParam
import com.rm.acidulous.model.withGroupInsert
import com.rm.acidulous.model.withGroupSolo
import com.rm.acidulous.model.withGroupPan
import com.rm.acidulous.model.withGroupMute
import com.rm.acidulous.model.withGroupVolume
import com.rm.acidulous.model.deleteGroup
import com.rm.acidulous.model.renameGroup
import com.rm.acidulous.model.addGroup
import com.rm.acidulous.model.groupInsertUnit
import com.rm.acidulous.model.MixGroup
import com.rm.acidulous.model.Master
import com.rm.acidulous.model.GROUP_INSERT_SLOTS
import com.rm.acidulous.model.MAX_GROUPS
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.rm.acidulous.model.MASTER_INSERT_SLOTS
import com.rm.acidulous.model.SEND_SLOTS
import com.rm.acidulous.model.masterInsertUnit
import com.rm.acidulous.model.withMasterInsert
import com.rm.acidulous.model.withMasterInsertBypass
import com.rm.acidulous.model.withMasterInsertParam
import com.rm.acidulous.model.INPUT_SLOTS
import com.rm.acidulous.model.UnitSlot
import com.rm.acidulous.model.withInputFxBypass
import com.rm.acidulous.model.inputUnit
import com.rm.acidulous.model.sendUnit
import com.rm.acidulous.model.withInputFx
import com.rm.acidulous.model.withInputFxParam
import com.rm.acidulous.model.withSend
import com.rm.acidulous.model.withSendBypass
import com.rm.acidulous.model.withSendParam
import com.rm.acidulous.engine.NativeEngine
import androidx.compose.runtime.Composable
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.model.EngineParams
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.rm.acidulous.model.laneUnit
import com.rm.acidulous.model.laneParam
import com.rm.acidulous.model.Mixer
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.Track
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.ui.theme.AcidColors
import com.rm.acidulous.res.*

/**
 * The mixer as a slide-up panel: a strip per track, then the master. A fader
 * drag is one undo step (per track, or song-level for the master) and also goes
 * straight to the engine.
 */
@Composable
fun MixerPanel(
    song: Song,
    editor: SongEditor,
    /** Read by each strip's meter, not here, so a level changing redraws the meter and nothing else. */
    rackPeaks: () -> FloatArray,
    masterPeak: () -> Float,
    clickOn: Boolean,
    onClick: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Whether the strips may wrap into rows. Yes in the editor's column. Not
     * under the song grid, where the mixer is a bar along the bottom and two
     * rows would push the grid off the screen.
     */
    rows: Boolean = true,
    /**
     * When the mixer is rows, the strip whose name was tapped and where it's
     * shown (see [MixerStripPanel]). Without this it opens in a window.
     */
    openStrip: OpenStrip? = null,
    onOpenStrip: ((OpenStrip?) -> Unit)? = null,
    /**
     * The second screen's mixer: strips share the width and the height, pan
     * and both sends are knobs, and the master shows its two send returns.
     */
    fill: Boolean = false,
    /** The strips fill the height given and their faders take the extra, for a panel with the screen to itself. */
    tall: Boolean = false,
    /** The song strips, crossfader and set record button first while two songs are loaded (see [showsSetStrips]). */
    setStrips: Boolean = false,
) {
    val deck = songDeck()
    val c = Acid.colors
    // The fader height comes from the room available, floored at a height you
    // can still drag and capped at FADER_H. In the editor's panel column turned
    // sideways there's only about 200 dp for the whole strip. This goes by the
    // measured size, not by orientation.
    BoxWithConstraints(modifier) {
    // The height is worked out instead of using weight(1f), which left about 15
    // dp in the editor's column, and capped instead of fillMaxHeight, which
    // stretched the strips down the whole screen. The strip only scrolls when
    // even the floor doesn't fit.
    val room = if (constraints.hasBoundedHeight) maxHeight else Dp.Infinity
    // The output row only appears when the song has a group to route to.
    val groups = song.master.groups.map { it.name }
    if (fill) {
        val high = if (constraints.hasBoundedHeight) maxHeight else 300.dp
        // When the strips won't fit across at this scale, the mixer is drawn
        // at normal size instead, so the row doesn't scroll. With two songs
        // loaded both go by whichever has more strips, so showing the other
        // song doesn't change the size.
        val scale = LocalUiScale.current
        val base = LocalBaseDensity.current
        val queue = com.rm.acidulous.AppState.queue
        val sized = if (setStrips) listOfNotNull(song, com.rm.acidulous.AppState.song.value, queue.otherSong) else listOf(song)
        if (sized.any { fillStripW(it, maxWidth) < KNOB_STRIP_MIN } && scale > 1f && base != null) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(base.density * 1f, base.fontScale),
                LocalUiScale provides 1f,
            ) {
                FillMixer(song, editor, rackPeaks, masterPeak, clickOn, onClick, groups, maxWidth * scale, high * scale, setStrips)
            }
        } else {
            FillMixer(song, editor, rackPeaks, masterPeak, clickOn, onClick, groups, maxWidth, high, setStrips)
        }
        return@BoxWithConstraints
    }
    val chrome = STRIP_CHROME + if (groups.isEmpty()) 0.dp else OUTPUT_ROW
    // Wrap into rows where there's height for them, like the editor's column on
    // a tablet or desktop. When two rows fit at the shortest fader the strips
    // wrap (right-aligned), the height is shared between two rows and the
    // column scrolls for the rest. Strips that fit in one line lay out as
    // usual.
    val queue = com.rm.acidulous.AppState.queue
    val songStrips = setStrips && showsSetStrips(queue)
    val count = song.tracks.size + song.master.groups.size + (if (song.master.groups.size < MAX_GROUPS) 1 else 0) + 1 +
        (if (songStrips) 2 else 0)
    val across = (STRIP_W + 6.dp) * count + 6.dp
    val wrap = rows && room != Dp.Infinity && across > maxWidth && room >= (chrome + FADER_MIN) * 2 + 6.dp
    // Beside the song strips, the focused song's strips have its name over them.
    val named = songStrips && !wrap
    val trackRoom = if (room == Dp.Infinity || !named) room else room - SET_HEAD_H
    val faderH = if (trackRoom == Dp.Infinity) {
        FADER_H
    } else if (wrap) {
        ((trackRoom - 6.dp) / 2 - chrome).coerceIn(FADER_MIN, FADER_H)
    } else {
        (trackRoom - chrome).coerceIn(FADER_MIN, FADER_H)
    }
    // Too short for a full strip at the shortest fader, like a phone sideways:
    // compact strips with their knobs beside the fader, if they fit, or else
    // full strips that scroll.
    val short = trackRoom != Dp.Infinity && trackRoom < chrome + FADER_MIN
    val dial = if (short && !wrap) compactKnobDial(trackRoom - 12.dp) else null
    val compact = dial != null
    val tight = short && !compact
    // Tall, the channel faders take the extra height. A strip that scrolls
    // has none to give, so its fader stays at faderH, which is FADER_MIN then.
    val grow = tall && !tight
    // Aligned to the right edge, since the master is the last strip and the one
    // you reach for. The row gets a minimum width of the viewport so
    // Alignment.End has room to push. Once the strips are wider it scrolls as
    // usual.
    val strips: @Composable (songs: Boolean, tracks: Boolean) -> Unit = { songs, tracks ->
        // The send sliders are labelled with whatever effect is on each send.
        val density = androidx.compose.ui.platform.LocalDensity.current
        var stripH by remember { mutableStateOf(Dp.Unspecified) }
        // The first channel's fader as it grew, which the groups and master take so their faders match.
        var grownH by remember { mutableStateOf(Dp.Unspecified) }
        val sendNames = List(SEND_SLOTS) { slot ->
            song.master.sendAt(slot).type.lowercase().ifEmpty { stringResource(Res.string.mixer_send, slot + 1) }
        }
        // Tall or compact, every strip is the room less the row's padding, known before anything is measured.
        val fullH = if ((tall || compact) && trackRoom != Dp.Infinity) trackRoom - 12.dp
            else if (song.tracks.isEmpty() || tight) Dp.Unspecified else stripH
        if (songs) SongStrips(queue, faderH, room, tight, if (fullH == Dp.Unspecified || !named) fullH else fullH + SET_HEAD_H)
        if (tracks) song.tracks.forEachIndexed { index, track ->
            val automated = remember(track) { automatedOf(track) }
            // The first strip is measured and the groups and master are given
            // its height, so the whole row ends level.
            Box(if (index == 0) Modifier.onSizeChanged { stripH = with(density) { it.height.toDp() } } else Modifier) {
                if (compact) {
                    ChannelStrip(track, index, { rackPeaks().getOrElse(deck.rack(index)) { 0f } }, editor, trackColour(index, track.colour), automated,
                        sendNames = sendNames, groups = groups, stripW = COMPACT_STRIP_W, knobDial = dial ?: Dp.Unspecified, compact = true)
                } else {
                    ChannelStrip(track, index, { rackPeaks().getOrElse(deck.rack(index)) { 0f } }, editor, trackColour(index, track.colour), automated, faderH, trackRoom, tight, sendNames, groups, grow = grow,
                        onGrown = if (index == 0) { h -> grownH = h } else null)
                }
            }
        }
        // The groups get their own strips between the tracks and the master,
        // plus a button to add one while there's room.
        if (tracks) {
            if (compact) {
                song.master.groups.forEachIndexed { g, group -> GroupStrip(g, group, song, editor, FADER_H, Dp.Infinity, false, fullH, stripW = COMPACT_STRIP_W + GROUP_EXTRA, knobDial = dial ?: Dp.Unspecified, compact = true) }
                if (song.master.groups.size < MAX_GROUPS) AddGroupStrip(editor, Dp.Infinity, fullH, thin = true)
                MasterStrip(song, editor, masterPeak, clickOn, onClick, fullH = fullH, stripW = COMPACT_MASTER_W, knobDial = dial ?: Dp.Unspecified, compact = true)
            } else {
                val outH = if (grow && song.tracks.isNotEmpty() && grownH != Dp.Unspecified) grownH else faderH
                song.master.groups.forEachIndexed { g, group -> GroupStrip(g, group, song, editor, outH, trackRoom, tight, fullH) }
                if (song.master.groups.size < MAX_GROUPS) AddGroupStrip(editor, trackRoom, fullH)
                MasterStrip(song, editor, masterPeak, clickOn, onClick, outH, trackRoom, tight, fullH)
            }
        }
    }
    // A side column taller than it's wide with room for fewer than three
    // strips, like the editor's panel sideways on a phone or a Steam Deck: a
    // row per track instead, scrolling down.
    if (rows && room != Dp.Infinity && maxHeight > maxWidth && maxWidth < (STRIP_W + 6.dp) * 3) {
        MixerRows(song, editor, rackPeaks, masterPeak, clickOn, onClick, openStrip, onOpenStrip, songStrips)
        return@BoxWithConstraints
    }
    if (wrap) {
        FlowRow(
            Modifier.fillMaxWidth().background(c.panelAlt).verticalScrollWithBar(rememberScrollState()).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { strips(songStrips, true) }
    } else {
        // With the song strips they come first, then the focused song's own
        // strips under its name, master included, and any spare width after.
        // On its own the song's strips keep to the right edge.
        Row(
            Modifier.then(if (tall) Modifier.fillMaxHeight() else Modifier)
                .background(c.panelAlt).horizontalScrollWithBar(rememberScrollState()).padding(6.dp)
                .then(if (room == Dp.Infinity) Modifier else Modifier.widthIn(min = maxWidth - 12.dp)),
            horizontalArrangement = if (songStrips) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(6.dp, Alignment.End),
        ) {
            if (songStrips) {
                strips(true, false)
                SongNamed(song.name.ifEmpty { stringResource(Res.string.main_untitled) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { strips(false, true) }
                }
            } else {
                strips(false, true)
            }
        }
    }
    }
}

/**
 * [content] with the song's [name] over it, as wide as the content and in
 * the colour the grid marks the focused song with.
 */
@Composable
private fun SongNamed(
    name: String, modifier: Modifier = Modifier, scroll: androidx.compose.foundation.ScrollState? = null,
    content: @Composable () -> Unit,
) {
    val head = SET_HEAD_H
    androidx.compose.ui.layout.Layout(
        modifier = modifier,
        content = {
            // With [scroll], a drag along the name row scrolls the strips under it,
            // which is easier than finding a gap between their controls.
            Box(
                Modifier.fillMaxSize().then(
                    if (scroll == null) Modifier
                    else Modifier.scrollable(scroll, androidx.compose.foundation.gestures.Orientation.Horizontal, reverseDirection = true),
                ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(name, color = Acid.colors.accent, fontSize = AcidText.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp))
            }
            content()
        },
    ) { measurables, constraints ->
        val headPx = head.roundToPx()
        val body = measurables[1].measure(
            constraints.copy(
                minHeight = (constraints.minHeight - headPx).coerceAtLeast(0),
                maxHeight = if (constraints.hasBoundedHeight) (constraints.maxHeight - headPx).coerceAtLeast(0) else constraints.maxHeight,
            ),
        )
        val title = measurables[0].measure(androidx.compose.ui.unit.Constraints.fixed(body.width, headPx))
        layout(body.width, headPx + body.height) {
            title.place(0, 0)
            body.place(0, headPx)
        }
    }
}

/**
 * The knob dial for compact strips [height] dp tall, or null when even the
 * smallest knobs don't fit and the strips scroll instead. Three knobs stack
 * beside the fader, each its dial and two lines of words. The output, when
 * there's a group, shares the mute and solo row.
 */
internal fun compactKnobDial(height: Dp): Dp? {
    val dial = (height - COMPACT_CHROME) / 3 - KNOB_WORDS
    return if (dial < COMPACT_DIAL_MIN) null else dial.coerceAtMost(COMPACT_DIAL_MAX)
}

/** The strips' share of [width] on the second screen, before the floor. */
private fun fillStripW(song: Song, width: Dp): Dp {
    val groups = song.master.groups.size
    val adds = if (groups < MAX_GROUPS) 1 else 0
    val others = song.tracks.size + groups
    val avail = width - 12.dp - MASTER_FILL_W - FILL_GAP * (others + adds) - GROUP_EXTRA * groups - ADD_FILL_W * adds
    return avail / others.coerceAtLeast(1)
}

/**
 * The second screen's mixer: strips share the width and the height, the
 * fader takes the height first and the knobs get smaller before it does.
 * [width] and [height] are the room in this density.
 */
@Composable
private fun FillMixer(
    song: Song, editor: SongEditor, rackPeaks: () -> FloatArray, masterPeak: () -> Float,
    clickOn: Boolean, onClick: (Boolean) -> Unit, groups: List<String>, width: Dp, height: Dp,
    setStrips: Boolean = false,
) {
    val deck = songDeck()
    val c = Acid.colors
    val sendNames = List(SEND_SLOTS) { slot ->
        song.master.sendAt(slot).type.lowercase().ifEmpty { stringResource(Res.string.mixer_send, slot + 1) }
    }
    val queue = com.rm.acidulous.AppState.queue
    val songStrips = setStrips && showsSetStrips(queue)
    val stripW = fillStripW(song, width - if (songStrips) SONG_STRIPS_W + FILL_GAP else 0.dp).coerceAtLeast(KNOB_STRIP_MIN)
    // The strips' height, less the song's name over them beside the song strips.
    val tall = height - 12.dp - if (songStrips) SET_HEAD_H else 0.dp
    // A channel strip less its fader and knobs: padding, name, gaps, mute and
    // solo, and the output chip when there's a group. Each knob is its dial
    // plus about 20 dp of words.
    val fixed = 8.dp + 14.dp + FILL_STRIP_GAP * 6 + 28.dp + (if (groups.isEmpty()) 0.dp else 22.dp)
    val dial = ((tall - fixed - FILL_FADER) / 3 - 20.dp).coerceIn(18.dp, 30.dp).coerceAtMost(stripW - 12.dp)
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxSize().background(c.panelAlt).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(FILL_GAP),
    ) {
        // The songs first, where a set is mixed from, then the focused song's strips.
        if (songStrips) SongStrips(queue, FADER_H, Dp.Infinity, false, tall + SET_HEAD_H)
        // With the song strips, the focused song's strips have its name over them.
        val ownStrips: @Composable RowScope.(Dp) -> Unit = { h ->
            // The master stays at the right edge and the rest scroll. The bar gets
            // its own room under the strips when they do. A new ScrollState reports
            // Int.MAX_VALUE until it has been measured, so that counts as no scroll.
            Row(
                Modifier.weight(1f).fillMaxHeight().horizontalScrollWithBar(scroll)
                    .then(if (scroll.maxValue in 1 until Int.MAX_VALUE) Modifier.padding(bottom = 6.dp) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(FILL_GAP),
            ) {
                song.tracks.forEachIndexed { index, track ->
                    val automated = remember(track) { automatedOf(track) }
                    ChannelStrip(
                        track, index, { rackPeaks().getOrElse(deck.rack(index)) { 0f } }, editor, trackColour(index, track.colour), automated,
                        sendNames = sendNames, groups = groups, stripW = stripW, knobDial = dial,
                    )
                }
                song.master.groups.forEachIndexed { g, group ->
                    GroupStrip(g, group, song, editor, FADER_H, Dp.Infinity, false, h, stripW = stripW + GROUP_EXTRA, knobDial = dial)
                }
                if (song.master.groups.size < MAX_GROUPS) AddGroupStrip(editor, Dp.Infinity, h, thin = true)
            }
            MasterStrip(song, editor, masterPeak, clickOn, onClick, fullH = h, stripW = MASTER_FILL_W, knobDial = dial)
        }
        if (songStrips) {
            SongNamed(song.name.ifEmpty { stringResource(Res.string.main_untitled) }, Modifier.weight(1f), scroll) {
                Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(FILL_GAP)) { ownStrips(tall) }
            }
        } else {
            ownStrips(tall)
        }
    }
}

/** A fader as wide as a knob-mode strip allows, next to its 8 dp meter. */
private fun fillFaderW(stripW: Dp): Dp = (stripW - 8.dp - 8.dp - 3.dp).coerceIn(22.dp, 36.dp)

/**
 * Which of a track's channel controls a clip is automating. A lane overrides
 * the fader on every pass, so the fader would seem not to work without this.
 */
private fun automatedOf(track: Track): List<String> =
    track.clips.values
        .flatMap { it.automation.keys }
        .filter { laneUnit(it) == "channel" }
        .map { laneParam(it) }
        .distinct()
        .sorted()

/** Which strip a row of [MixerRows] has open. */
sealed interface OpenStrip {
    data class Track(val index: Int) : OpenStrip
    data class Group(val index: Int) : OpenStrip
    data object Master : OpenStrip
}

/**
 * The mixer as rows, for a narrow column: a track a row with mute and solo,
 * and its level across, then the groups and the master. A row's name opens
 * its whole strip in a window, for pan, the sends, MIDI, routing and inserts.
 */
@Composable
private fun MixerRows(
    song: Song, editor: SongEditor, rackPeaks: () -> FloatArray, masterPeak: () -> Float,
    clickOn: Boolean, onClick: (Boolean) -> Unit,
    shown: OpenStrip?, onShow: ((OpenStrip?) -> Unit)?,
    songStrips: Boolean = false,
) {
    val holds = rememberGestureHolds()
    val deck = songDeck()
    val c = Acid.colors
    // In a window, unless the screen shows it beside the mixer.
    var inWindow by remember { mutableStateOf<OpenStrip?>(null) }
    val open = if (onShow != null) shown else inWindow
    // A name opens its strip, and again closes it.
    fun toggle(which: OpenStrip) {
        val next = if (open == which) null else which
        if (onShow != null) onShow(next) else inWindow = next
    }
    if (onShow == null) inWindow?.let { which ->
        val title = when (which) {
            is OpenStrip.Track -> song.tracks.getOrNull(which.index)?.name
            is OpenStrip.Group -> song.master.groups.getOrNull(which.index)?.name
            OpenStrip.Master -> stringResource(Res.string.mixer_master)
        }
        if (title == null) {
            inWindow = null
        } else {
            PlainDialog(title = title, onDismiss = { inWindow = null }, dismissLabel = stringResource(Res.string.done)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    OneStrip(song, editor, which, rackPeaks, masterPeak, clickOn, onClick)
                }
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().background(c.panelAlt).verticalScrollWithBar(rememberScrollState()).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (songStrips) SongRows(com.rm.acidulous.AppState.queue)
        song.tracks.forEachIndexed { index, track ->
            val m = track.mixer
            val trackHolds = rememberGestureHolds()
            fun gesture(name: String, v01: Float, update: (Mixer) -> Mixer) {
                NativeEngine.setParam(deck.rack(index), "channel", name, v01)
                trackHolds[name].update { t -> t.copy(mixer = update(t.mixer)) }
            }
            fun tap(update: (Mixer) -> Mixer) = editor.edit(index) { t -> t.copy(mixer = update(t.mixer)) }
            fun map(name: String) = MapTargets.param(index, "channel", name)
            MixerRow(
                track.name, trackColour(index, track.colour), open == OpenStrip.Track(index), { toggle(OpenStrip.Track(index)) },
                chips = {
                    ToggleChip(stringResource(Res.string.mixer_mute_short), m.mute, c.red, Modifier.width(ROW_CHIP_W).mappable(map("mute")), height = ROW_CHIP_H, said = stringResource(Res.string.a11y_mute, track.name)) { tap { it.copy(mute = !it.mute) } }
                    ToggleChip(stringResource(Res.string.mixer_solo_short), m.solo, c.accent, Modifier.width(ROW_CHIP_W).mappable(map("solo")), height = ROW_CHIP_H, said = stringResource(Res.string.a11y_solo, track.name)) { tap { it.copy(solo = !it.solo) } }
                },
            ) {
                MiniSlider(
                    value = EngineParams.volume01(m.volume), accent = trackColour(index, track.colour),
                    modifier = Modifier.fillMaxWidth().height(ROW_SLIDER_H).mappable(map("gain")),
                    onStart = { trackHolds["gain"].begin(editor, index) },
                    onChange = { v -> gesture("gain", v) { it.copy(volume = EngineParams.volumeFrom01(v)) } },
                    onEnd = { trackHolds["gain"].end() },
                    onReset = { NativeEngine.setParam(deck.rack(index), "channel", "gain", EngineParams.volume01(MIXER_DEFAULT.volume)); tap { it.copy(volume = MIXER_DEFAULT.volume) } },
                    name = stringResource(Res.string.a11y_volume, track.name),
                    readout = EngineParams::volumeDbText,
                )
            }
        }
        song.master.groups.forEachIndexed { g, group ->
            val n = g + 1
            MixerRow(group.name, c.accent, open == OpenStrip.Group(g), { toggle(OpenStrip.Group(g)) }) {
                MiniSlider(
                    value = EngineParams.volume01(group.volume), accent = c.accent,
                    modifier = Modifier.fillMaxWidth().height(ROW_SLIDER_H).mappable(MapTargets.param(0, "master", "g${n}gain")),
                    onStart = { holds["g${n}gain"].beginSong(editor) },
                    onChange = { v ->
                        NativeEngine.setParam(deck.base, "master", "g${n}gain", v)
                        holds["g${n}gain"].updateSong { s -> s.withGroupVolume(g, EngineParams.volumeFrom01(v)) }
                    },
                    onEnd = { holds["g${n}gain"].end() },
                    onReset = { backMaster(editor, deck.base, "g${n}gain", EngineParams.volume01(GROUP_DEFAULT.volume)) { it.withGroupVolume(g, GROUP_DEFAULT.volume) } },
                    name = stringResource(Res.string.a11y_volume, group.name),
                    readout = EngineParams::volumeDbText,
                )
            }
        }
        MixerRow(stringResource(Res.string.mixer_master), c.knobPointer, open == OpenStrip.Master, { toggle(OpenStrip.Master) }) {
            MiniSlider(
                value = EngineParams.volume01(song.master.volume), accent = c.knobPointer,
                modifier = Modifier.fillMaxWidth().height(ROW_SLIDER_H).mappable(MapTargets.param(0, "master", "volume")),
                onStart = { holds["volume"].beginSong(editor) },
                onChange = { v ->
                    NativeEngine.setParam(deck.base, "master", "volume", v)
                    holds["volume"].updateSong { s -> s.copy(master = s.master.copy(volume = EngineParams.volumeFrom01(v))) }
                },
                onEnd = { holds["volume"].end() },
                onReset = { backMaster(editor, deck.base, "volume", EngineParams.volume01(MASTER_DEFAULT.volume)) { it.copy(master = it.master.copy(volume = MASTER_DEFAULT.volume)) } },
                name = stringResource(Res.string.a11y_volume, stringResource(Res.string.a11y_master)),
                readout = EngineParams::volumeDbText,
            )
        }
    }
}

/** The whole strip for one row of [MixerRows]: sends, MIDI, routing and inserts. */
@Composable
private fun OneStrip(
    song: Song, editor: SongEditor, which: OpenStrip, rackPeaks: () -> FloatArray, masterPeak: () -> Float,
    clickOn: Boolean, onClick: (Boolean) -> Unit,
) {
    val deck = songDeck()
    when (which) {
        is OpenStrip.Track -> {
            val track = song.tracks[which.index]
            val sendNames = List(SEND_SLOTS) { slot ->
                song.master.sendAt(slot).type.lowercase().ifEmpty { stringResource(Res.string.mixer_send, slot + 1) }
            }
            ChannelStrip(track, which.index, { rackPeaks().getOrElse(deck.rack(which.index)) { 0f } }, editor,
                trackColour(which.index, track.colour), automatedOf(track), sendNames = sendNames, groups = song.master.groups.map { it.name })
        }
        is OpenStrip.Group -> GroupStrip(which.index, song.master.groups[which.index], song, editor, FADER_H, Dp.Infinity, false, Dp.Unspecified)
        OpenStrip.Master -> MasterStrip(song, editor, masterPeak, clickOn, onClick)
    }
}

/**
 * A row's whole strip beside the mixer, over the editor's roll. Gone when the
 * strip is (a track or group deleted), so [onGone] is called then.
 */
@Composable
fun MixerStripPanel(
    song: Song, editor: SongEditor, which: OpenStrip, rackPeaks: () -> FloatArray, masterPeak: () -> Float,
    clickOn: Boolean, onClick: (Boolean) -> Unit, onGone: () -> Unit, modifier: Modifier = Modifier,
) {
    val exists = when (which) {
        is OpenStrip.Track -> which.index in song.tracks.indices
        is OpenStrip.Group -> which.index in song.master.groups.indices
        OpenStrip.Master -> true
    }
    if (!exists) {
        LaunchedEffect(which) { onGone() }
        return
    }
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(Acid.colors.panelAlt)
            .verticalScrollWithBar(rememberScrollState()).padding(6.dp),
    ) { OneStrip(song, editor, which, rackPeaks, masterPeak, clickOn, onClick) }
}

/**
 * One row of [MixerRows]: a colour edge, the name that opens the whole strip
 * and [chips] on a line, and its level under them across the whole row.
 */
@Composable
private fun MixerRow(
    name: String, colour: Color, open: Boolean, onOpen: () -> Unit,
    chips: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    level: @Composable () -> Unit,
) {
    val c = Acid.colors
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).clip(RoundedCornerShape(6.dp)).background(c.cardAlt).together()) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(colour))
        Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    name, color = if (open) c.accent else c.text, fontSize = AcidText.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).heightIn(min = ROW_CHIP_H).wrapContentHeight(Alignment.CenterVertically)
                        .clickable(onClick = onOpen).button(name, stringResource(if (open) Res.string.a11y_open else Res.string.a11y_closed), onClick = onOpen, keyFocus = false),
                )
                chips()
            }
            level()
        }
    }
}

/**
 * One of the mixer's groups: a name, a meter and fader, mute and solo, and two
 * inserts. Tracks are routed here from the output row under their own fader.
 * Tap the name to rename it, hold it to delete the group.
 */
@Composable
private fun GroupStrip(
    g: Int, group: MixGroup, song: Song, editor: SongEditor, faderH: Dp, room: Dp, tight: Boolean, fullH: Dp,
    stripW: Dp = STRIP_W, knobDial: Dp = Dp.Unspecified,
    /** Pan and what's routed here beside the fader, and the inserts side by side, as a compact channel strip. Needs [knobDial]. */
    compact: Boolean = false,
) {
    val holds = rememberGestureHolds()
    val deck = songDeck()
    val c = Acid.colors
    val knobs = knobDial != Dp.Unspecified
    val n = g + 1
    var peak by remember { mutableStateOf(0f) }
    LaunchedEffect(g) {
        while (true) {
            peak = if (deck.queued) NativeEngine.deckGroupPeak(1, g) else NativeEngine.groupPeak(g)
            kotlinx.coroutines.delay(80)
        }
    }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editingInsert by remember { mutableStateOf<Int?>(null) }
    if (renaming) {
        TextInputDialog(stringResource(Res.string.mixer_group_name_title), group.name, onDismiss = { renaming = false }) { name ->
            renaming = false
            if (name.isNotBlank()) editor.editSong { s -> s.renameGroup(g, name.trim()) }
        }
    }
    if (deleting) {
        PlainDialog(
            title = stringResource(Res.string.mixer_group_delete_title, group.name),
            onDismiss = { deleting = false },
            confirmLabel = stringResource(Res.string.mixer_delete),
            onConfirm = { deleting = false; editor.editSong { s -> s.deleteGroup(g) } },
        ) {
            Text(stringResource(Res.string.mixer_group_delete_note), color = c.textDim, fontSize = AcidText.label)
        }
    }
    editingInsert?.let { slot ->
        SongSlotDialog(
            stringResource(Res.string.mixer_group_insert, group.name, slot + 1), slot, { s -> groupInsertUnit(g, s) },
            { song, s -> song.master.groups.getOrNull(g)?.insertAt(s) ?: UnitSlot() },
            { song, s, t -> song.withGroupInsert(g, s, t) },
            { song, s, name, v -> song.withGroupInsertParam(g, s, name, v) },
            { song, s, b -> song.withGroupInsertBypass(g, s, b) },
            hideMix = false, editor = editor,
        ) { editingInsert = null }
    }
    val groupPan: @Composable () -> Unit = {
        Knob(
            stringResource(Res.string.mixer_pan), EngineParams.pan01(group.pan), panShort(group.pan),
            Modifier.mappable(MapTargets.param(0, "master", "g${n}pan")), size = knobDial, accent = c.accent, compact = true,
            onStart = { holds["g${n}pan"].beginSong(editor) },
            onChange = { v ->
                NativeEngine.setParam(deck.base, "master", "g${n}pan", v)
                holds["g${n}pan"].updateSong { s -> s.withGroupPan(g, EngineParams.panFrom01(v)) }
            },
            onEnd = { holds["g${n}pan"].end() },
            onReset = { backMaster(editor, deck.base, "g${n}pan", EngineParams.pan01(GROUP_DEFAULT.pan)) { it.withGroupPan(g, GROUP_DEFAULT.pan) } },
        )
    }
    val groupMembers: @Composable () -> Unit = {
        val members = song.tracks.filter { it.mixer.output == g + 1 }.map { it.name }
        Text(
            if (members.isEmpty()) stringResource(Res.string.mixer_nothing_routed) else members.joinToString("\n"),
            color = c.textDim, fontSize = AcidText.caption, lineHeight = 13.sp,
            maxLines = if (compact) 3 else 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        )
    }
    Column(
        Modifier.width(stripW).then(
            if (fullH != Dp.Unspecified) Modifier.height(fullH)
            else if (room == Dp.Infinity) Modifier else Modifier.heightIn(max = room),
        )
            .clip(RoundedCornerShape(6.dp)).background(c.cardHi)
            .then(if (tight) Modifier.verticalScrollWithBar(rememberScrollState()) else Modifier)
            .padding(4.dp).together(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (knobs) FILL_STRIP_GAP else 4.dp),
    ) {
        // Tap the name to rename, the cross beside it removes the group.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.name, color = c.accent, fontSize = AcidText.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                lineHeight = if (knobs) 14.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                // The end padding keeps the name clear of the hold mark, which sits in its last 9 dp.
                modifier = Modifier.weight(1f).onLongPress { deleting = true }.holdMark().clickable { renaming = true }.padding(end = 10.dp),
            )
            Text("✕", color = c.textDim, fontSize = AcidText.label, modifier = Modifier.clickable { deleting = true }.padding(horizontal = 3.dp))
        }
        Row(if (knobs) Modifier.weight(1f).heightIn(min = FADER_MIN) else Modifier.height(faderH), horizontalArrangement = Arrangement.spacedBy(if (knobs) 3.dp else 4.dp)) {
            Meter(peak, Modifier.width(8.dp).fillMaxHeight())
            VerticalFader(
                value = EngineParams.volume01(group.volume),
                modifier = Modifier.width(if (knobs) fillFaderW(stripW) else 36.dp).fillMaxHeight().mappable(MapTargets.param(0, "master", "g${n}gain")),
                accent = c.accent,
                onStart = { holds["g${n}gain"].beginSong(editor) },
                onChange = { v ->
                    NativeEngine.setParam(deck.base, "master", "g${n}gain", v)
                    holds["g${n}gain"].updateSong { s -> s.withGroupVolume(g, EngineParams.volumeFrom01(v)) }
                },
                onEnd = { holds["g${n}gain"].end() },
                onReset = { backMaster(editor, deck.base, "g${n}gain", EngineParams.volume01(GROUP_DEFAULT.volume)) { it.withGroupVolume(g, GROUP_DEFAULT.volume) } },
                name = stringResource(Res.string.a11y_volume, group.name),
                readout = EngineParams::volumeDbText,
            )
            if (compact) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                groupPan()
                groupMembers()
            }
        }
        if (knobs && !compact) groupPan()
        if (!knobs) Labeled(stringResource(Res.string.mixer_pan)) {
            MiniSlider(
                value = EngineParams.pan01(group.pan), centered = true,
                name = stringResource(Res.string.a11y_pan, group.name),
                state = panSaid(group.pan),
                readout = PAN_READOUT,
                onReset = { backMaster(editor, deck.base, "g${n}pan", EngineParams.pan01(GROUP_DEFAULT.pan)) { it.withGroupPan(g, GROUP_DEFAULT.pan) } },
                modifier = Modifier.width(STRIP_W - 8.dp).height(36.dp).mappable(MapTargets.param(0, "master", "g${n}pan")),
                onStart = { holds["g${n}pan"].beginSong(editor) },
                onChange = { v ->
                    NativeEngine.setParam(deck.base, "master", "g${n}pan", v)
                    holds["g${n}pan"].updateSong { s -> s.withGroupPan(g, EngineParams.panFrom01(v)) }
                },
                onEnd = { holds["g${n}pan"].end() },
            )
        }
        // What's routed here, in the space a channel uses for its sends.
        if (!compact) groupMembers()
        if (fullH != Dp.Unspecified && !knobs) Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            GridChip(stringResource(Res.string.mixer_mute_short), group.mute, c.red, Modifier.weight(1f), said = stringResource(Res.string.a11y_mute, group.name)) { editor.editSong { s -> s.withGroupMute(g, !group.mute) } }
            GridChip(stringResource(Res.string.mixer_solo_short), group.solo, c.accent, Modifier.weight(1f), said = stringResource(Res.string.a11y_solo, group.name)) { editor.editSong { s -> s.withGroupSolo(g, !group.solo) } }
        }
        // Side by side, or one per row on the narrow knob strips, where half a strip is too narrow for a name.
        val insertRows: @Composable (@Composable (Modifier) -> Unit) -> Unit = { chips ->
            if (knobs && !compact) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { chips(Modifier.fillMaxWidth()) }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { chips(Modifier.weight(1f)) }
        }
        insertRows { each ->
            for (slot in 0 until GROUP_INSERT_SLOTS) {
                val fx = group.insertAt(slot)
                // A tap opens it; a hold switches a filled one on or off.
                val flip: () -> Unit = {
                    val bypass = !fx.bypass
                    editor.editSong { s -> s.withGroupInsertBypass(g, slot, bypass) }
                    NativeEngine.setParam(deck.base, groupInsertUnit(g, slot), "bypass", if (bypass) 1f else 0f, record = false)
                }
                GridChip(if (fx.isEmpty) stringResource(Res.string.mixer_fx_slot, slot + 1) else fx.type.lowercase(), !fx.isEmpty && !fx.bypass, c.accent,
                         if (fx.isEmpty) each else each.onLongPress(flip).holdMark(),
                         short = if (fx.isEmpty) null else shortFx(fx.type),
                         said = stringResource(Res.string.a11y_insert, group.name, slot + 1, fx.type.ifEmpty { stringResource(Res.string.a11y_slot_empty) }),
                         actions = if (fx.isEmpty) emptyList() else listOf(action(stringResource(Res.string.a11y_slot_switch), flip))) { editingInsert = slot }
            }
        }
    }
}

/**
 * The two songs' strips and the crossfader under them, at the start of the
 * mix tab while two songs are loaded: slot 0's song (A) then slot 1's (B), as the grid places them.
 * Each fader scales its song's output before the crossfader. Set state,
 * never in the song file. With one song left, its strip stays while its
 * fader is off unity, so it can be put back.
 */
@Composable
private fun SongStrips(queue: com.rm.acidulous.model.SongQueue, faderH: Dp, room: Dp, tight: Boolean, fullH: Dp) {
    val c = Acid.colors
    val other = queue.otherSong
    val two = other != null
    Column(
        Modifier.then(
            if (fullH != Dp.Unspecified) Modifier.height(fullH)
            else if (room == Dp.Infinity) Modifier else Modifier.heightIn(max = room),
        ).clip(RoundedCornerShape(6.dp)).background(c.cardAlt)
            .then(if (tight) Modifier.verticalScrollWithBar(rememberScrollState()) else Modifier)
            .padding(4.dp).together(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            if (fullH != Dp.Unspecified && !tight) Modifier.weight(1f) else Modifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val openName = com.rm.acidulous.AppState.song.value.name
            for (slot in 0..1) {
                val name = queue.nameIn(slot, openName) ?: continue
                val deck = queue.deckIn(slot)
                androidx.compose.runtime.key(deck) { SongStrip(queue, deck, name, faderH, fullH != Dp.Unspecified && !tight) }
            }
        }
        if (queue.showsCrossfader && !LocalCrossfaderRow.current) CrossfaderBar(queue, Modifier.width(if (two) STRIP_W * 2 + 6.dp else STRIP_W).height(28.dp))
        SetRecordButton(Modifier.width(if (two) STRIP_W * 2 + 6.dp else STRIP_W))
    }
}

/** The song strips show: two songs are loaded, the open song's fader is off unity, or the set is recording. */
internal fun showsSetStrips(queue: com.rm.acidulous.model.SongQueue): Boolean = queue.showsSongStrips || SetRecorder.recording

/** The song strips' width on the second screen: two strips and the gap between. */
private val SONG_STRIPS_W: Dp get() = STRIP_W * 2 + 6.dp + 8.dp

/**
 * The song strips as rows, for [MixerRows]: each song's level and mute, then
 * the crossfader and the set's record button.
 */
@Composable
private fun SongRows(queue: com.rm.acidulous.model.SongQueue) {
    val c = Acid.colors
    @Composable
    fun row(deck: Int, name: String) {
        val fader = queue.faders[deck]
        MixerRow(
            name, c.teal, false, {},
            chips = {
                ToggleChip(stringResource(Res.string.mixer_mute_short), fader.mute, c.red, Modifier.width(ROW_CHIP_W), height = ROW_CHIP_H, said = stringResource(Res.string.a11y_mute, name)) {
                    queue.moveFader(deck, queue.faders[deck].copy(mute = !queue.faders[deck].mute))
                }
            },
        ) {
            MiniSlider(
                value = EngineParams.volume01(fader.volume), accent = c.teal,
                modifier = Modifier.fillMaxWidth().height(ROW_SLIDER_H),
                onChange = { v -> queue.moveFader(deck, queue.faders[deck].copy(volume = EngineParams.volumeFrom01(v))) },
                onReset = { queue.moveFader(deck, queue.faders[deck].copy(volume = 1f)) },
                name = stringResource(Res.string.a11y_volume, name),
                readout = EngineParams::volumeDbText,
            )
        }
    }
    val openName = com.rm.acidulous.AppState.song.value.name
    for (slot in 0..1) queue.nameIn(slot, openName)?.let { row(queue.deckIn(slot), it) }
    if (queue.showsCrossfader) {
        if (!LocalCrossfaderRow.current) CrossfaderBar(queue, Modifier.fillMaxWidth().height(ROW_CHIP_H).clip(RoundedCornerShape(6.dp)).background(c.cardAlt).padding(horizontal = 6.dp))
    }
    SetRecordButton(Modifier.fillMaxWidth())
}

/** One song's strip: its name, meter and fader, and mute. */
@Composable
private fun SongStrip(queue: com.rm.acidulous.model.SongQueue, deck: Int, name: String, faderH: Dp, grow: Boolean) {
    val c = Acid.colors
    val fader = queue.faders[deck]
    var peak by remember { mutableStateOf(0f) }
    LaunchedEffect(deck) {
        while (true) {
            peak = NativeEngine.songFaderPeak(deck)
            kotlinx.coroutines.delay(80)
        }
    }
    Column(
        Modifier.width(STRIP_W).then(if (grow) Modifier.fillMaxHeight() else Modifier)
            .clip(RoundedCornerShape(6.dp)).background(c.cardHi).padding(4.dp).together(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            name, color = c.teal, fontSize = AcidText.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(if (grow) Modifier.weight(1f).heightIn(min = FADER_MIN) else Modifier.height(faderH), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Meter(peak, Modifier.width(8.dp).fillMaxHeight())
            VerticalFader(
                value = EngineParams.volume01(fader.volume),
                modifier = Modifier.width(36.dp).fillMaxHeight(),
                accent = c.teal,
                onChange = { v -> queue.moveFader(deck, queue.faders[deck].copy(volume = EngineParams.volumeFrom01(v))) },
                onReset = { queue.moveFader(deck, queue.faders[deck].copy(volume = 1f)) },
                name = stringResource(Res.string.a11y_volume, name),
                readout = EngineParams::volumeDbText,
            )
        }
        GridChip(stringResource(Res.string.mixer_mute_short), fader.mute, c.red, Modifier.fillMaxWidth(), said = stringResource(Res.string.a11y_mute, name)) {
            queue.moveFader(deck, queue.faders[deck].copy(mute = !queue.faders[deck].mute))
        }
    }
}

/** The button for a new group: a strip no wider than its rotated label, or a thin ＋ when [thin]. */
@Composable
private fun AddGroupStrip(editor: SongEditor, room: Dp, fullH: Dp, thin: Boolean = false) {
    val c = Acid.colors
    val resources = AppStrings
    val label = stringResource(Res.string.mixer_add_group)
    Box(
        Modifier.width(if (thin) ADD_FILL_W else 26.dp).then(
            if (fullH != Dp.Unspecified) Modifier.height(fullH)
            else if (room == Dp.Infinity) Modifier.height(120.dp) else Modifier.heightIn(max = room),
        )
            .clip(RoundedCornerShape(6.dp)).background(c.cardAlt)
            .clickable { editor.editSong { s -> s.addGroup(resources.getString(Res.string.mixer_group_default, s.master.groups.size + 1)) } }
            .then(if (thin) Modifier.button(label) else Modifier),
        contentAlignment = Alignment.Center,
    ) { if (thin) Text("＋", color = c.textMid, fontSize = 13.sp) else SideText(label, c.textMid, 11.sp) }
}

@Composable
private fun ChannelStrip(
    track: Track, index: Int, peak: () -> Float, editor: SongEditor, colour: Color,
    /** Channel controls that some clip of this track has a lane for. */
    automated: List<String> = emptyList(),
    /** The fader height the panel worked out for this strip. */
    faderH: Dp = FADER_H,
    /**
     * The most height the strip can use, or Infinity when it's not constrained.
     */
    room: Dp = Dp.Infinity,
    /** Even the shortest usable strip won't fit, so this one scrolls. */
    tight: Boolean = false,
    /** The send sliders' labels, the effects on the sends. */
    sendNames: List<String> = List(2) { stringResource(Res.string.mixer_send, it + 1) },
    /** The mixer's groups, which this track can be routed into. */
    groups: List<String> = emptyList(),
    /** The strip's width, and the dial of its knobs when pan and the sends are knobs (the second screen's). */
    stripW: Dp = STRIP_W,
    knobDial: Dp = Dp.Unspecified,
    /** The strip fills the height and the fader takes what's left, as with knobs. */
    grow: Boolean = false,
    /** Told the fader's height when it grows. */
    onGrown: ((Dp) -> Unit)? = null,
    /** Knobs in a column beside the fader and the MIDI tag on the name line, for a short mixer like a phone's sideways. Needs [knobDial]. */
    compact: Boolean = false,
) {
    val holds = rememberGestureHolds()
    val deck = songDeck()
    val c = Acid.colors
    val knobs = knobDial != Dp.Unspecified
    var askClear by remember { mutableStateOf(false) }
    val m = track.mixer
    fun live(name: String, v01: Float) = NativeEngine.setParam(deck.rack(index), "channel", name, v01)
    fun gesture(name: String, v01: Float, update: (Mixer) -> Mixer) {
        live(name, v01)
        holds[name].update { t -> t.copy(mixer = update(t.mixer)) }
    }
    fun tap(update: (Mixer) -> Mixer) = editor.edit(index) { t -> t.copy(mixer = update(t.mixer)) }
    fun map(name: String) = MapTargets.param(index, "channel", name)

    /** Put one value back to its default, in the document and in the engine. */
    fun back(name: String, v01: Float, update: (Mixer) -> Mixer) {
        live(name, v01)
        tap(update)
    }

    if (askClear) {
        PlainDialog(
            title = stringResource(Res.string.mixer_clear_title, track.name),
            onDismiss = { askClear = false },
            confirmLabel = stringResource(Res.string.mixer_clear),
            onConfirm = {
                askClear = false
                // Every clip on this track, since a lane in another scene will
                // kick in when that scene plays.
                editor.edit(index) { t ->
                    t.copy(clips = t.clips.mapValues { (_, clip) ->
                        val kept = clip.automation.filterKeys { laneUnit(it) != "channel" }
                        if (kept.size == clip.automation.size) clip else clip.copy(automation = kept)
                    })
                }
            },
        ) {
            Text(
                pluralStringResource(
                    Res.plurals.mixer_clear_note, automated.size,
                    automated.joinToString(stringResource(Res.string.list_separator)),
                ),
                color = c.textDim, fontSize = AcidText.label, lineHeight = 14.sp,
            )
        }
    }

    // Pan and the two sends as knobs: under the fader, or beside it when compact.
    val knobColumn: @Composable () -> Unit = {
        val sendA = sendNames.getOrElse(0) { stringResource(Res.string.mixer_send, 1) }
        val sendB = sendNames.getOrElse(1) { stringResource(Res.string.mixer_send, 2) }
        Knob(
            stringResource(Res.string.mixer_pan), EngineParams.pan01(m.pan), panShort(m.pan), Modifier.mappable(map("pan")), size = knobDial, compact = true,
            accent = c.accent,
            onStart = { holds["pan"].begin(editor, index) },
            onChange = { v -> gesture("pan", v) { it.copy(pan = EngineParams.panFrom01(v)) } },
            onEnd = { holds["pan"].end() },
            onReset = { back("pan", EngineParams.pan01(MIXER_DEFAULT.pan)) { it.copy(pan = MIXER_DEFAULT.pan) } },
        )
        Knob(
            sendA, m.sendReverb, "${(m.sendReverb * 100).roundToInt()}", Modifier.mappable(map("sendreverb")), size = knobDial, compact = true,
            onStart = { holds["sendreverb"].begin(editor, index) },
            onChange = { v -> gesture("sendreverb", v) { it.copy(sendReverb = v) } },
            onEnd = { holds["sendreverb"].end() },
            onReset = { back("sendreverb", MIXER_DEFAULT.sendReverb) { it.copy(sendReverb = MIXER_DEFAULT.sendReverb) } },
        )
        Knob(
            sendB, m.sendDelay, "${(m.sendDelay * 100).roundToInt()}", Modifier.mappable(map("senddelay")), size = knobDial, compact = true,
            onStart = { holds["senddelay"].begin(editor, index) },
            onChange = { v -> gesture("senddelay", v) { it.copy(sendDelay = v) } },
            onEnd = { holds["senddelay"].end() },
            onReset = { back("senddelay", MIXER_DEFAULT.sendDelay) { it.copy(sendDelay = MIXER_DEFAULT.sendDelay) } },
        )
    }
    val midiSaid = stringResource(Res.string.a11y_midi_channel, track.name)
    Column(
        Modifier.width(stripW).then(if (knobs || grow) Modifier.fillMaxHeight() else if (room == Dp.Infinity) Modifier else Modifier.heightIn(max = room))
            .clip(RoundedCornerShape(6.dp)).background(c.cardAlt)
            .then(if (tight) Modifier.verticalScrollWithBar(rememberScrollState()) else Modifier)
            .padding(4.dp).together(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (knobs) FILL_STRIP_GAP else 4.dp),
    ) {
        // Mark automated channels next to the name, otherwise a fader that's
        // being overwritten every pass just looks broken. It's on the name line
        // so it costs no height and the faders still line up. Tapping it opens
        // a window listing the lanes.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(track.name, color = c.text, fontSize = AcidText.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                lineHeight = if (knobs) 14.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                modifier = if (compact) Modifier.weight(1f, fill = false) else Modifier)
            if (compact && m.midiMode != 0) Text(
                stringResource(Res.string.mixer_midi_tag, m.midiChannel + 1),
                color = c.teal, fontSize = AcidText.caption, maxLines = 1, lineHeight = 12.sp,
                modifier = Modifier.padding(start = 3.dp).semantics {
                    contentDescription = midiSaid; stateDescription = "${m.midiChannel + 1}"
                },
            )
            if (automated.isNotEmpty()) {
                // The glyph is small, so the touch area is padded out to 32 dp
                // without making the name line taller.
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 32.dp,
                ) {
                    Text(
                        "\u223F",
                        color = c.accent,
                        fontSize = AcidText.label,
                        modifier = Modifier.padding(start = 3.dp)
                            .minimumInteractiveComponentSize()
                            .clickable { askClear = true },
                    )
                }
            }
        }
        // A steady "midi N" tag when the track sends MIDI. The line is always
        // there so nothing moves when the mode changes; the settings are in the track's window.
        // Compact, it's on the name line instead.
        if (!compact) run {
            val on = m.midiMode != 0
            val said = stringResource(Res.string.a11y_midi_channel, track.name)
            Text(
                if (on) stringResource(Res.string.mixer_midi_tag, m.midiChannel + 1) else "",
                color = c.teal, fontSize = AcidText.caption, maxLines = 1, lineHeight = 12.sp,
                modifier = Modifier.height(12.dp).then(
                    if (on) Modifier.semantics { contentDescription = said; stateDescription = "${m.midiChannel + 1}" } else Modifier.silent()
                ),
            )
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        Row(
            (if (knobs || grow) Modifier.weight(1f).heightIn(min = FADER_MIN) else Modifier.height(faderH))
                .then(if (grow && onGrown != null) Modifier.onSizeChanged { onGrown(with(density) { it.height.toDp() }) } else Modifier),
            horizontalArrangement = Arrangement.spacedBy(if (knobs) 3.dp else 4.dp),
        ) {
            LiveMeter(peak, Modifier.width(8.dp).fillMaxHeight())
            VerticalFader(
                value = EngineParams.volume01(m.volume),
                modifier = Modifier.width(if (compact) COMPACT_FADER_W else if (knobs) fillFaderW(stripW) else 36.dp).fillMaxHeight().mappable(map("gain")),
                accent = colour,
                onStart = { holds["gain"].begin(editor, index) },
                onChange = { v -> gesture("gain", v) { it.copy(volume = EngineParams.volumeFrom01(v)) } },
                onEnd = { holds["gain"].end() },
                onReset = { back("gain", EngineParams.volume01(MIXER_DEFAULT.volume)) { it.copy(volume = MIXER_DEFAULT.volume) } },
                name = stringResource(Res.string.a11y_volume, track.name),
                readout = EngineParams::volumeDbText,
            )
            if (compact) Column(
                Modifier.weight(1f).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) { knobColumn() }
        }
        if (knobs && !compact) knobColumn()
        if (!knobs) Labeled(stringResource(Res.string.mixer_pan)) {
            MiniSlider(
                value = EngineParams.pan01(m.pan), centered = true,
                modifier = Modifier.width(STRIP_W - 8.dp).height(36.dp).mappable(map("pan")),
                onStart = { holds["pan"].begin(editor, index) },
                onChange = { v -> gesture("pan", v) { it.copy(pan = EngineParams.panFrom01(v)) } },
                onEnd = { holds["pan"].end() },
                onReset = { back("pan", EngineParams.pan01(MIXER_DEFAULT.pan)) { it.copy(pan = MIXER_DEFAULT.pan) } },
                name = stringResource(Res.string.a11y_pan, track.name),
                state = panSaid(m.pan),
                readout = PAN_READOUT,
            )
        }
        if (!knobs) Labeled(sendNames.getOrElse(0) { stringResource(Res.string.mixer_send, 1) }) {
            MiniSlider(
                value = m.sendReverb,
                modifier = Modifier.width(STRIP_W - 8.dp).height(36.dp).mappable(map("sendreverb")),
                onStart = { holds["sendreverb"].begin(editor, index) },
                onChange = { v -> gesture("sendreverb", v) { it.copy(sendReverb = v) } },
                onEnd = { holds["sendreverb"].end() },
                onReset = { back("sendreverb", MIXER_DEFAULT.sendReverb) { it.copy(sendReverb = MIXER_DEFAULT.sendReverb) } },
                name = stringResource(Res.string.a11y_send, track.name, sendNames.getOrElse(0) { stringResource(Res.string.mixer_send, 1) }),
                readout = EngineParams::percentText,
            )
        }
        if (!knobs) Labeled(sendNames.getOrElse(1) { stringResource(Res.string.mixer_send, 2) }) {
            MiniSlider(
                value = m.sendDelay,
                modifier = Modifier.width(STRIP_W - 8.dp).height(36.dp).mappable(map("senddelay")),
                onStart = { holds["senddelay"].begin(editor, index) },
                onChange = { v -> gesture("senddelay", v) { it.copy(sendDelay = v) } },
                onEnd = { holds["senddelay"].end() },
                onReset = { back("senddelay", MIXER_DEFAULT.sendDelay) { it.copy(sendDelay = MIXER_DEFAULT.sendDelay) } },
                name = stringResource(Res.string.a11y_send, track.name, sendNames.getOrElse(1) { stringResource(Res.string.mixer_send, 2) }),
                readout = EngineParams::percentText,
            )
        }
        // Where the sound goes: the master, or one of the mixer's groups, from a menu.
        // Compact, it's a chip on the mute and solo row with just the name.
        val routes = groups.isNotEmpty()
        val route: @Composable (Modifier) -> Unit = { modifier ->
            val to = groups.getOrNull(m.output - 1)
            val master = stringResource(Res.string.mixer_master)
            var menu by remember { mutableStateOf(false) }
            Box(modifier) {
                if (compact) {
                    GridChip(to ?: master, false, c.teal, Modifier.fillMaxWidth().mappable(map("output")),
                        said = stringResource(Res.string.a11y_output, track.name), state = to ?: master,
                        short = (to ?: master).take(3), fontSize = AcidText.label) { menu = true }
                } else {
                    ToggleChip(stringResource(Res.string.mixer_to, to ?: master), false, c.teal, Modifier.width(stripW - 8.dp).mappable(map("output")), padding = 3.dp,
                        said = stringResource(Res.string.a11y_output, track.name), state = to ?: master) { menu = true }
                }
                val menuScroll = rememberScrollState()
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ScaledMenu(menuScroll) {
                        for ((i, name) in (listOf(master) + groups).withIndex()) {
                            DropdownMenuItem(
                                text = { Text(name, fontSize = AcidText.body, color = if (i == m.output) c.accent else c.text) },
                                onClick = { menu = false; tap { it.copy(output = i) } },
                            )
                        }
                    }
                }
            }
        }
        if (compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            GridChip(stringResource(Res.string.mixer_mute_short), m.mute, c.red, Modifier.width(COMPACT_CHIP_W).mappable(map("mute")), said = stringResource(Res.string.a11y_mute, track.name)) { tap { it.copy(mute = !it.mute) } }
            GridChip(stringResource(Res.string.mixer_solo_short), m.solo, c.accent, Modifier.width(COMPACT_CHIP_W).mappable(map("solo")), said = stringResource(Res.string.a11y_solo, track.name)) { tap { it.copy(solo = !it.solo) } }
            if (routes) route(Modifier.weight(1f))
        } else if (knobs) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            GridChip(stringResource(Res.string.mixer_mute_short), m.mute, c.red, Modifier.weight(1f).mappable(map("mute")), said = stringResource(Res.string.a11y_mute, track.name)) { tap { it.copy(mute = !it.mute) } }
            GridChip(stringResource(Res.string.mixer_solo_short), m.solo, c.accent, Modifier.weight(1f).mappable(map("solo")), said = stringResource(Res.string.a11y_solo, track.name)) { tap { it.copy(solo = !it.solo) } }
        } else Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip(stringResource(Res.string.mixer_mute_short), m.mute, c.red, Modifier.mappable(map("mute")), said = stringResource(Res.string.a11y_mute, track.name)) { tap { it.copy(mute = !it.mute) } }
            ToggleChip(stringResource(Res.string.mixer_solo_short), m.solo, c.accent, Modifier.mappable(map("solo")), said = stringResource(Res.string.a11y_solo, track.name)) { tap { it.copy(solo = !it.solo) } }
        }
        if (routes && !compact) route(Modifier)
    }
}

@Composable
private fun LoudnessFigure(label: String, value: String, colour: Color, big: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Acid.colors.textMid, fontSize = if (big) 10.sp else 8.sp, lineHeight = if (big) 11.sp else 9.sp, maxLines = 1, softWrap = false)
        Text(value, color = colour, fontSize = if (big) 13.sp else 10.sp, lineHeight = if (big) 14.sp else 11.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MasterStrip(
    song: Song, editor: SongEditor, peak: () -> Float, clickOn: Boolean, onClick: (Boolean) -> Unit,
    faderH: Dp = FADER_H,
    room: Dp = Dp.Infinity,
    tight: Boolean = false,
    /** A channel strip's height to match, unspecified when there's none. */
    fullH: Dp = Dp.Unspecified,
    stripW: Dp = MASTER_W,
    knobDial: Dp = Dp.Unspecified,
    /** The knob layout with lower send chips and only the integrated loudness, for a short mixer. Needs [knobDial]. */
    compact: Boolean = false,
) {
    val holds = rememberGestureHolds()
    val deck = songDeck()
    val c = Acid.colors
    val knobs = knobDial != Dp.Unspecified
    val master = song.master
    fun live(name: String, v01: Float) = NativeEngine.setParam(deck.base, "master", name, v01)
    fun gesture(name: String, v01: Float, update: (Song) -> Song) {
        live(name, v01)
        holds[name].updateSong(update)
    }
    // The master is rack 0 by convention. It has no rack of its own, and a
    // mapping to it never follows the routing.
    fun map(name: String) = MapTargets.param(0, "master", name)

    // Which send's editor is open, if any.
    var editing by remember { mutableStateOf<Int?>(null) }
    editing?.let { slot -> SendDialog(slot, editor) { editing = null } }
    var editingInsert by remember { mutableStateOf<Int?>(null) }
    editingInsert?.let { slot ->
        SongSlotDialog(stringResource(Res.string.mixer_master_insert, slot + 1), slot, ::masterInsertUnit, { s, i -> s.master.insertAt(i) },
                       Song::withMasterInsert, Song::withMasterInsertParam, Song::withMasterInsertBypass,
                       // In series with the mix like a track insert, so a dry
                       // blend makes sense.
                       hideMix = false, editor = editor) { editingInsert = null }
    }

    Column(
        Modifier.width(stripW).then(
            if (fullH != Dp.Unspecified) Modifier.height(fullH)
            else if (room == Dp.Infinity) Modifier else Modifier.heightIn(max = room),
        )
            .clip(RoundedCornerShape(6.dp)).background(c.cardHi)
            .then(if (tight) Modifier.verticalScrollWithBar(rememberScrollState()) else Modifier)
            .padding(4.dp).together(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(Res.string.mixer_master), color = c.text, fontSize = AcidText.label,
            lineHeight = if (knobs) 14.sp else androidx.compose.ui.unit.TextUnit.Unspecified)
        // Loudness: integrated since play started, with short-term and true
        // peak under it. Polled while the mixer is open, which also keeps the
        // engine measuring. A tap resets the integrated figure.
        var lufs by remember { mutableStateOf(floatArrayOf(-120f, -120f, -120f, -120f)) }
        LaunchedEffect(Unit) {
            while (true) {
                lufs = if (deck.queued) NativeEngine.deckLoudness(1) else NativeEngine.loudness()
                kotlinx.coroutines.delay(250)
            }
        }
        fun fmt(v: Float) = if (v <= -70f) "-" else "%.1f".format(v)
        if (knobs) {
            // The second screen's: the fader runs from the title to the chips,
            // lined up with the channels', and the limiter and loudness sit
            // beside it.
            Row(Modifier.weight(1f).heightIn(min = FADER_MIN), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                LiveMeter(peak, Modifier.width(8.dp).fillMaxHeight())
                VerticalFader(
                    value = EngineParams.volume01(master.volume),
                    modifier = Modifier.width(28.dp).fillMaxHeight().mappable(map("volume")),
                    accent = Acid.colors.knobPointer,
                    onStart = { holds["volume"].beginSong(editor) },
                    onChange = { v -> gesture("volume", v) { s -> s.copy(master = s.master.copy(volume = EngineParams.volumeFrom01(v))) } },
                    onEnd = { holds["volume"].end() },
                    onReset = { backMaster(editor, deck.base, "volume", EngineParams.volume01(MASTER_DEFAULT.volume)) { it.copy(master = it.master.copy(volume = MASTER_DEFAULT.volume)) } },
                    name = stringResource(Res.string.a11y_volume, stringResource(Res.string.a11y_master)),
                    readout = EngineParams::volumeDbText,
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Knob(
                        stringResource(Res.string.mixer_drive), master.limiter.drive, "${(master.limiter.drive * 100).roundToInt()}",
                        Modifier.mappable(map("limiterdrive")), size = knobDial, compact = true,
                        onStart = { holds["limiterdrive"].beginSong(editor) },
                        onChange = { v -> gesture("limiterdrive", v) { s -> s.copy(master = s.master.copy(limiter = s.master.limiter.copy(drive = v))) } },
                        onEnd = { holds["limiterdrive"].end() },
                        onReset = { backMaster(editor, deck.base, "limiterdrive", MASTER_DEFAULT.limiter.drive) { it.copy(master = it.master.copy(limiter = it.master.limiter.copy(drive = MASTER_DEFAULT.limiter.drive))) } },
                        said = stringResource(Res.string.a11y_limit_drive),
                    )
                    // Integrated over the unit, then short-term and true peak. A tap resets.
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable { if (deck.queued) NativeEngine.deckResetLoudness(1) else NativeEngine.resetLoudness() }.padding(vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(fmt(lufs[2]), color = c.textHi, fontSize = 16.sp, lineHeight = 17.sp, maxLines = 1, softWrap = false)
                        Text("LUFS", color = c.textMid, fontSize = AcidText.caption, lineHeight = 11.sp, maxLines = 1, softWrap = false)
                        if (!compact) {
                            LoudnessFigure(stringResource(Res.string.mixer_lufs_short), fmt(lufs[1]), c.textMid, big = true)
                            LoudnessFigure(stringResource(Res.string.mixer_true_peak), fmt(lufs[3]), if (lufs[3] > -1f) c.red else c.textMid, big = true)
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier.height(faderH),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LiveMeter(peak, Modifier.width(8.dp).fillMaxHeight())
                VerticalFader(
                    value = EngineParams.volume01(master.volume),
                    modifier = Modifier.width(36.dp).fillMaxHeight().mappable(map("volume")),
                    accent = Acid.colors.knobPointer,
                    onStart = { holds["volume"].beginSong(editor) },
                    onChange = { v -> gesture("volume", v) { s -> s.copy(master = s.master.copy(volume = EngineParams.volumeFrom01(v))) } },
                    onEnd = { holds["volume"].end() },
                    onReset = { backMaster(editor, deck.base, "volume", EngineParams.volume01(MASTER_DEFAULT.volume)) { it.copy(master = it.master.copy(volume = MASTER_DEFAULT.volume)) } },
                    name = stringResource(Res.string.a11y_volume, stringResource(Res.string.a11y_master)),
                    readout = EngineParams::volumeDbText,
                )
            }
            Labeled(stringResource(Res.string.mixer_limit_drive)) {
                MiniSlider(master.limiter.drive, Modifier.width(STRIP_W - 8.dp).height(20.dp).mappable(map("limiterdrive")),
                    onStart = { holds["limiterdrive"].beginSong(editor) },
                    onChange = { v -> gesture("limiterdrive", v) { s -> s.copy(master = s.master.copy(limiter = s.master.limiter.copy(drive = v))) } },
                    onEnd = { holds["limiterdrive"].end() },
                    onReset = { backMaster(editor, deck.base, "limiterdrive", MASTER_DEFAULT.limiter.drive) { it.copy(master = it.master.copy(limiter = it.master.limiter.copy(drive = MASTER_DEFAULT.limiter.drive))) } },
                    readout = EngineParams::percentText,
                    name = stringResource(Res.string.a11y_limit_drive))
            }
            // Under the limiter rather than above the fader, so the master's fader
            // lines up with every channel's. It takes the height left between the
            // limiter and the buttons, so the buttons always fit.
            Column(
                Modifier.fillMaxWidth().then(if (fullH != Dp.Unspecified) Modifier.weight(1f) else Modifier)
                    .clip(RoundedCornerShape(4.dp)).background(c.cardAlt)
                    .clickable { if (deck.queued) NativeEngine.deckResetLoudness(1) else NativeEngine.resetLoudness() }.padding(horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // The unit is small next to the number, and the two small readings
                // sit side by side under it, since "-14.8 LUFS" at one size is
                // wider than the strip.
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(fmt(lufs[2]), color = c.textHi, fontSize = 15.sp, lineHeight = 17.sp, maxLines = 1, softWrap = false,
                        modifier = Modifier.alignByBaseline())
                    Text("LUFS", color = c.textMid, fontSize = 8.sp, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(start = 2.dp).alignByBaseline())
                }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    LoudnessFigure(stringResource(Res.string.mixer_lufs_short), fmt(lufs[1]), c.textMid)
                    LoudnessFigure(stringResource(Res.string.mixer_true_peak), fmt(lufs[3]), if (lufs[3] > -1f) c.red else c.textMid)
                }
            }
        }
        // Six buttons in three rows so the strip is no taller than a channel's:
        // the two sends, the two master inserts, then the limiter and the
        // click. Tap toggles, hold opens a send or insert to choose and set up
        // the effect.
        fun sendFlip(slot: Int) {
            val send = master.sendAt(slot)
            val bypass = !send.bypass
            editor.editSong { s -> s.withSendBypass(slot, bypass) }
            NativeEngine.setParam(deck.base, sendUnit(slot), "bypass", if (bypass) 1f else 0f, record = false)
        }
        fun insertFlip(slot: Int) {
            val fx = master.insertAt(slot)
            val bypass = !fx.bypass
            editor.editSong { s -> s.withMasterInsertBypass(slot, bypass) }
            NativeEngine.setParam(deck.base, masterInsertUnit(slot), "bypass", if (bypass) 1f else 0f, record = false)
        }
        val chipH = if (knobs && !compact) 40.dp else 26.dp
        val sendChip: @Composable (Int, Modifier) -> Unit = { slot, modifier ->
            val send = master.sendAt(slot)
            GridChip(if (send.isEmpty) stringResource(Res.string.mixer_send, slot + 1) else send.type.lowercase(), !send.isEmpty && !send.bypass, c.teal,
                     modifier.let { if (send.isEmpty) it else it.onLongPress { sendFlip(slot) }.holdMark() },
                     height = chipH, fontSize = if (compact) AcidText.caption else AcidText.body,
                     short = if (send.isEmpty) stringResource(Res.string.mixer_send_short, slot + 1) else shortFx(send.type),
                     said = stringResource(Res.string.a11y_send_slot, slot + 1, send.type.ifEmpty { stringResource(Res.string.a11y_slot_empty) }),
                     actions = if (send.isEmpty) emptyList() else listOf(action(stringResource(Res.string.a11y_slot_switch)) { sendFlip(slot) })) { editing = slot }
        }
        val insertChip: @Composable (Int, Modifier) -> Unit = { slot, modifier ->
            val fx = master.insertAt(slot)
            GridChip(if (fx.isEmpty) stringResource(Res.string.mixer_fx_slot, slot + 1) else fx.type.lowercase(), !fx.isEmpty && !fx.bypass, c.accent,
                     modifier.let { if (fx.isEmpty) it else it.onLongPress { insertFlip(slot) }.holdMark() }, height = 26.dp,
                     fontSize = if (compact) AcidText.caption else AcidText.body,
                     short = if (fx.isEmpty) null else shortFx(fx.type),
                     said = stringResource(Res.string.a11y_insert, stringResource(Res.string.a11y_master), slot + 1, fx.type.ifEmpty { stringResource(Res.string.a11y_slot_empty) }),
                     actions = if (fx.isEmpty) emptyList() else listOf(action(stringResource(Res.string.a11y_slot_switch)) { insertFlip(slot) })) { editingInsert = slot }
        }
        val limiterChip: @Composable (Modifier) -> Unit = { modifier ->
            GridChip(stringResource(Res.string.mixer_limiter), master.limiter.on, c.teal, modifier.mappable(map("limiteron")), height = 26.dp, said = stringResource(Res.string.a11y_limiter)) {
                editor.editSong { s -> s.copy(master = s.master.copy(limiter = s.master.limiter.copy(on = !s.master.limiter.on))) }
            }
        }
        val clickChip: @Composable (Modifier) -> Unit = { modifier ->
            GridChip("♩", clickOn, c.accent, modifier, height = 26.dp, said = stringResource(Res.string.a11y_click)) { onClick(!clickOn) }
        }
        val grid = Modifier.fillMaxWidth()
        if (compact) {
            // Two rows of three, so the fader keeps more of a short strip.
            Row(grid, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (slot in 0 until SEND_SLOTS) sendChip(slot, Modifier.weight(1f))
                limiterChip(Modifier.weight(1f))
            }
            Row(grid, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (slot in 0 until MASTER_INSERT_SLOTS) insertChip(slot, Modifier.weight(1f))
                clickChip(Modifier.weight(1f))
            }
        } else {
            Row(grid, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (slot in 0 until SEND_SLOTS) sendChip(slot, Modifier.weight(1f))
            }
            Row(grid, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (slot in 0 until MASTER_INSERT_SLOTS) insertChip(slot, Modifier.weight(1f))
            }
            Row(grid, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                limiterChip(Modifier.weight(1f))
                clickChip(Modifier.weight(1f))
            }
        }
    }
}

/** An effect's name shortened to fit half a strip. */
private fun shortFx(type: String): String = when (type) {
    "Reverb" -> "verb"
    "Delay" -> "dly"
    "Compressor" -> "comp"
    "Distortion" -> "dist"
    "Bitcrusher" -> "crsh"
    "Chorus" -> "chor"
    "Flanger" -> "flng"
    "Phaser" -> "phas"
    "Tremolo" -> "trem"
    "Filter" -> "filt"
    "Width" -> "wide"
    "Shifter" -> "shft"
    "Harmonizer" -> "harm"
    "Rotary" -> "rot"
    "Grain" -> "grn"
    "Resonator" -> "reso"
    "Smash" -> "smsh"
    "Mouth" -> "mth"
    "Slicer" -> "slce"
    "Transient" -> "trns"
    "Midside" -> "m/s"
    "Deesser" -> "dess"
    "Magneto" -> "mgnt"
    "Horn" -> "horn"
    "Spectral" -> "spec"
    "Formula" -> "frml"
    "Venue" -> "venu"
    "Vessel" -> "vesl"
    else -> type.lowercase().take(4)
}

/** A half-width chip for the master strip's grid. */
@Composable
private fun GridChip(
    label: String, on: Boolean, colour: Color, modifier: Modifier = Modifier, height: Dp = 28.dp,
    /** What TalkBack says when [label] is short, and what a hold does. */
    said: String? = null,
    actions: List<androidx.compose.ui.semantics.CustomAccessibilityAction> = emptyList(),
    /** Shown instead of [label] when the label doesn't fit the chip's width. */
    short: String? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = AcidText.body,
    /** Read as a value, like an output's destination. Null for an on/off chip. */
    state: String? = null,
    onClick: () -> Unit,
) {
    val c = Acid.colors
    var tooLong by remember(label) { mutableStateOf(false) }
    Box(
        modifier
            .clickable(onClick = onClick)
            .then(if (said != null) Modifier.button(said, state ?: stringResource(if (on) Res.string.a11y_on else Res.string.a11y_off), actions) else Modifier)
            .reach(),
        propagateMinConstraints = true,
    ) {
        Box(Modifier.height(height).clip(RoundedCornerShape(4.dp)).background(toggleFill(on, colour)), contentAlignment = Alignment.Center) {
            Text(
                if (short != null && tooLong) short else label, color = toggleInk(on, colour), fontSize = fontSize,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                onTextLayout = { if (short != null && it.didOverflowWidth) tooLong = true },
            )
        }
    }
}

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) {
    Column {
        // The control under it announces its own name.
        Text(label, color = Acid.colors.textDim, fontSize = 9.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.silent())
        content()
    }
}

// Material buttons have a 40 dp minimum height, and these stack four high next
// to a fader, so they're plain boxes.
@Composable
private fun ToggleChip(
    label: String,
    on: Boolean,
    colour: Color,
    modifier: Modifier = Modifier,
    padding: Dp = 8.dp,
    height: Dp = 22.dp,
    /** What TalkBack says, and the state, where [label] is a letter. */
    said: String? = null,
    state: String? = null,
    onClick: () -> Unit,
) {
    val c = Acid.colors
    Box(
        modifier
            .clickable(onClick = onClick)
            .then(if (said != null) Modifier.button(said, state ?: stringResource(if (on) Res.string.a11y_on else Res.string.a11y_off)) else Modifier)
            .reach(),
        propagateMinConstraints = true,
    ) {
        Box(Modifier.height(height).clip(RoundedCornerShape(4.dp)).background(toggleFill(on, colour)).padding(horizontal = padding), contentAlignment = Alignment.Center) {
            // Never wrapped. A label that wraps at a space and is then cut to one
            // line only shows its first word.
            Text(label, color = toggleInk(on, colour), fontSize = AcidText.label, maxLines = 1,
                 softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A track's colour: the one it was given, or its position's. */
fun trackColour(index: Int, chosen: Int? = null): Color = PALETTE[(chosen ?: index).mod(PALETTE.size)]
internal val TRACK_COLOURS: Int get() = PALETTE.size

// A track's stripe is the same colour in both themes, since it belongs to the
// track. Mid-saturation hues that work on white and on black.
private val PALETTE = listOf(
    Color(0xFF3FA98D), Color(0xFFE09A3C), Color(0xFFD4688A), Color(0xFF5B8FE0),
    Color(0xFF8CC04E), Color(0xFFE0714A), Color(0xFF9B7BD4), Color(0xFF3FAFC0),
)

private val STRIP_W = 76.dp

/**
 * A compact strip: meter, a narrow fader and a column of knobs whose words
 * fit "reverb", with room on the mute and solo row for the output's name.
 */
private val COMPACT_STRIP_W = 96.dp
private val COMPACT_FADER_W = 22.dp
private val COMPACT_CHIP_W = 22.dp
/** The compact master, wide enough for its chips three across. */
private val COMPACT_MASTER_W = 112.dp
/** A compact strip less its knob column: padding, name, two gaps and the mute and solo row. */
private val COMPACT_CHROME = 8.dp + 16.dp + 3.dp * 2 + 28.dp
/** A knob's label and value lines, compact. */
private val KNOB_WORDS = 22.dp
private val COMPACT_DIAL_MIN = 14.dp
private val COMPACT_DIAL_MAX = 26.dp
/** The focused song's name over its strips, beside the set's song strips. */
private val SET_HEAD_H = 18.dp

/** The narrowest a strip gets on the second screen before the row scrolls. */
private val KNOB_STRIP_MIN = 44.dp
/** The second screen's master: meter, fader and a column for the limiter and loudness. */
private val MASTER_FILL_W = 90.dp
/** The second screen's add-group button, the gap between strips and inside one, and what a group adds for its insert chips. */
private val ADD_FILL_W = 20.dp
private val FILL_GAP = 4.dp
private val FILL_STRIP_GAP = 3.dp
private val GROUP_EXTRA = 14.dp
/** The fader height the second screen's strips keep before the knobs shrink. */
private val FILL_FADER = 100.dp
/** Mute and solo, and the level under them, when the mixer is rows: big enough for a thumb. */
private val ROW_CHIP_W = 32.dp
private val ROW_CHIP_H = 30.dp
private val ROW_SLIDER_H = 32.dp
/**
 * The master strip is the same width as a channel strip, with everything
 * stacked the way a channel stacks its controls.
 */
private val MASTER_W = STRIP_W
/** The fader height when there's room, and the maximum anywhere. */
private val FADER_H = 110.dp

/** How tall the mixer is as a bar under the song grid, with room to spare. */
internal fun mixerBarHeight(song: Song): Dp =
    STRIP_CHROME + FADER_H + (if (song.master.groups.isEmpty()) 0.dp else OUTPUT_ROW) + 12.dp

/** Below this a fader is too short to drag. */
private val FADER_MIN = 56.dp

/**
 * Height a channel strip uses for everything except the fader: the name, three
 * labelled sliders, the mute/solo row, the MIDI tag line, padding and gaps. None of
 * that can shrink, so the fader does. Counted from the strip below. If you add
 * a row or make one taller, raise this.
 *
 * The sliders are 36 dp and the chips reach 36 dp (see [reach]), so each
 * slider adds 16 dp and each chip row 14 dp over the 22 dp chips.
 *
 * It's for a channel strip, which decides the fader height. The master has a
 * few more chips and scrolls if it must.
 */
private val STRIP_CHROME = 256.dp

/** The output row a strip grows when the song has a group to route to: a 36 dp chip and its gap. */
private val OUTPUT_ROW = 40.dp

/** The shortest the mixer gets as one row before its strips scroll: the chrome, the shortest fader and the row's padding. */
internal fun mixerMinHeight(song: Song): Dp =
    STRIP_CHROME + FADER_MIN + (if (song.master.groups.isEmpty()) 0.dp else OUTPUT_ROW) + 12.dp

/**
 * The most the track editor's mixer takes upright: the band the fx panel gets
 * ([band]), or one row of strips at the shortest fader if that's taller. The
 * roll and the keys keep the rest.
 */
internal fun editorMixerMax(song: Song, band: Dp): Dp = maxOf(band, mixerMinHeight(song))

/**
 * The effect on a send bus and all its settings.
 *
 * The same window an insert slot opens. Sends are song-wide, so it's opened
 * from the master strip by holding the chip that names the send.
 *
 * mix isn't offered. The engine pins it fully wet on a send, since a dry path
 * would play the track twice.
 */
@Composable
private fun SendDialog(slot: Int, editor: SongEditor, onDismiss: () -> Unit) =
    SongSlotDialog(stringResource(Res.string.mixer_send, slot + 1), slot, ::sendUnit, { s, i -> s.master.sendAt(i) },
                   Song::withSend, Song::withSendParam, Song::withSendBypass,
                   // A send's dry path would play the track twice, so mix is
                   // pinned and hidden.
                   hideMix = true, editor = editor, onDismiss = onDismiss)

/**
 * The two input effects, as chips that open them.
 *
 * Shown on the machine that records so they're at hand when recording, even
 * though the slots belong to the song and not the track.
 */
@Composable
fun InputChainChips(editor: SongEditor) {
    val c = Acid.colors
    var editing by remember { mutableStateOf<Int?>(null) }
    editing?.let { slot ->
        SongSlotDialog(stringResource(Res.string.mixer_input, slot + 1), slot, ::inputUnit, { s, i -> s.inputAt(i) },
                       Song::withInputFx, Song::withInputFxParam, Song::withInputFxBypass,
                       // An input effect is in series with the signal, so a dry
                       // blend makes sense.
                       hideMix = false, editor = editor) { editing = null }
    }
    for (slot in 0 until INPUT_SLOTS) {
        val fx = editor.song.inputAt(slot)
        ToggleChip(
            if (fx.isEmpty) stringResource(Res.string.mixer_input_short, slot + 1) else fx.type.lowercase(),
            !fx.isEmpty && !fx.bypass,
            c.pink,
            if (fx.isEmpty) Modifier else Modifier.onLongPress {
                val bypass = !fx.bypass
                editor.editSong { s -> s.withInputFxBypass(slot, bypass) }
                NativeEngine.setParam(0, inputUnit(slot), "bypass", if (bypass) 1f else 0f, record = false)
            }.holdMark(),
        ) { editing = slot }
    }
}

/**
 * One song-level effect slot: pick the type, turn its knobs.
 *
 * Shared by the two sends and the two input effects. They're all song slots
 * addressed by a unit name and edited as one song gesture. Only where the
 * engine runs them differs.
 */
@Composable
fun SongSlotDialog(
    title: String,
    slot: Int,
    unitOf: (Int) -> String,
    at: (Song, Int) -> UnitSlot,
    withType: (Song, Int, String) -> Song,
    withParam: (Song, Int, String, Float) -> Song,
    withBypass: (Song, Int, Boolean) -> Song,
    hideMix: Boolean,
    editor: SongEditor,
    onDismiss: () -> Unit,
) {
    val holds = rememberGestureHolds()
    val deck = songDeck()
    val c = Acid.colors
    // The editor's song isn't state this window observes (it's in its own
    // Dialog window), so every edit bumps this and reading it redraws the
    // knobs.
    var edits by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val send = edits.let { at(editor.song, slot) }
    val types = remember { NativeEngine.effectTypes }
    var menu by remember { mutableStateOf(false) }
    val info = remember(send.type, hideMix) {
        if (send.isEmpty) emptyList()
        else NativeEngine.effectParamInfo(send.type).filter { !hideMix || it.name != "mix" }
    }
    // Cancel restores the type and every value as the window found them, in one
    // song edit, like the track's effect window.
    val opened = remember { at(editor.song, slot) }
    fun revert() {
        val now = at(editor.song, slot)
        if (now == opened) return
        editor.editSong { s ->
            var out = if (now.type != opened.type) withType(s, slot, opened.type) else s
            for ((n, v) in opened.params) out = withParam(out, slot, n, v)
            if (now.settings != opened.settings) {
                out = out.withSlotSetting(-1, unitOf(slot), "formula", opened.settings["formula"])
                out = out.withSlotSetting(-1, unitOf(slot), VenueRooms.SETTING, opened.settings[VenueRooms.SETTING])
            }
            // The mod too, including settings it didn't have when the window opened.
            if (now.type == opened.type) {
                for (p in modInfo) if (p.name !in opened.params && now.params[p.name] != null) out = withParam(out, slot, p.name, p.defaultNormalized)
            }
            out
        }
        if (now.bypass != opened.bypass) {
            editor.editSong { s -> withBypass(s, slot, opened.bypass) }
            NativeEngine.setParam(deck.base, unitOf(slot), "bypass", if (opened.bypass) 1f else 0f, record = false)
        }
        edits++
        if (now.type == opened.type) {
            for (p in info) NativeEngine.setParam(deck.base, unitOf(slot), p.name, opened.params[p.name] ?: p.defaultNormalized, record = false)
            for (p in modInfo) NativeEngine.setParam(deck.base, unitOf(slot), p.name, opened.params[p.name] ?: p.defaultNormalized, record = false)
        }
    }
    // What the slot holds, as a menu. Turned or on a square phone it sits in
    // the header beside the title, so the cards get its line.
    val typeMenu: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { menu = true }) {
                    Text(stringResource(Res.string.mixer_menu, if (send.isEmpty) stringResource(Res.string.mixer_none) else send.type), color = c.accent, fontSize = 13.sp)
                }
                val menuScroll = rememberScrollState()
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ScaledMenu(menuScroll) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.mixer_none), fontSize = AcidText.body) }, onClick = {
                            menu = false
                            editor.editSong { s -> withType(s, slot, "") }
                            edits++
                        })
                        for (t in types) DropdownMenuItem(text = { Text(t, fontSize = AcidText.body) }, onClick = {
                            menu = false
                            if (t != send.type) editor.editSong { s -> withType(s, slot, t) }
                            edits++
                        })
                    }
                }
        }
    }
    fun setBypass(bypass: Boolean) {
        editor.editSong { s -> withBypass(s, slot, bypass) }
        NativeEngine.setParam(deck.base, unitOf(slot), "bypass", if (bypass) 1f else 0f, record = false)
        edits++
    }
    // In the header the on/bypass switch goes beside the menu, like a track
    // slot's, so it doesn't take a line of its own above the cards.
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            typeMenu()
            if (!send.isEmpty) {
                val on = !send.bypass
                TextButton(
                    onClick = { setBypass(on) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(toggleFill(on, c.green)),
                ) {
                    Text(
                        stringResource(if (on) Res.string.slot_on else Res.string.slot_bypass),
                        color = toggleInk(on, c.green), fontSize = AcidText.caption, maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
    PlainDialog(
        title,
        onDismiss = { revert(); onDismiss() },
        dismissLabel = stringResource(Res.string.cancel),
        confirmLabel = stringResource(Res.string.ok),
        onConfirm = onDismiss,
        wideHeader = header,
        // The reverb with its mod on is taller than the usual cap; the window
        // still stops at the screen.
        maxBodyHeight = if (send.type == "Reverb") 720.dp else 560.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!LocalDialogHeaderRow.current) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { typeMenu() }
            }
            if (send.type == "Formula") {
                val unit = unitOf(slot)
                EffectFormula(
                    send.settings["formula"].orEmpty(),
                    com.rm.acidulous.engine.EngineSync.effectFormulaErrors[com.rm.acidulous.engine.EngineSync.effectFormulaKey(-1, unit)].orEmpty(),
                ) { new ->
                    editor.editSong { s -> s.withSlotSetting(-1, unit, "formula", new.ifEmpty { null }) }
                    edits++
                }
            }
            if (!send.isEmpty) {
                if (!LocalDialogHeaderRow.current) {
                    SwitchGrid(
                        stringResource(Res.string.mixer_slot_state), stringArrayResource(Res.array.off_on).toList(), if (send.bypass) 0 else 1,
                    ) { v -> setBypass(v == 0) }
                }
                // The knobs read the document, not the engine. Nothing else
                // controls this slot, and a parameter the song never set shows
                // the effect's default instead of 0.
                SongSlotFace(
                    send.type, info,
                    value = { n -> send.params[n] ?: (info + modInfo).firstOrNull { it.name == n }?.defaultNormalized ?: 0f },
                    start = { k -> holds[k].beginSong(editor) },
                    change = { k, n, nv ->
                        NativeEngine.setParam(deck.base, unitOf(slot), n, nv, record = false)
                        holds[k].updateSongPart(n) { s -> withParam(s, slot, n, nv) }
                        edits++
                    },
                    end = { k -> holds[k].end() },
                    set = { n, nv ->
                        NativeEngine.setParam(deck.base, unitOf(slot), n, nv, record = false)
                        editor.editSong { s -> withParam(s, slot, n, nv) }
                        edits++
                    },
                    modTracks = modTrackNames(editor),
                    lead = if (send.type != VenueRooms.TYPE) null else { ->
                        VenueImpulseCard(VenueRooms.impulseOf(send)) { new ->
                            editor.editSong { s -> s.withSlotSetting(-1, unitOf(slot), VenueRooms.SETTING, new) }
                            edits++
                        }
                    },
                )
            }
        }
    }
}

/** A pan position in a knob's value line: C, or L or R and the amount. */
private fun panShort(pan: Float): String = EngineParams.panText(pan)

private val PAN_READOUT: (Float) -> String = { EngineParams.panText(EngineParams.panFrom01(it)) }

/** What a hold goes back to: a new track's mixer, a new group, a new song's master. */
private val MIXER_DEFAULT = Mixer()
private val GROUP_DEFAULT = MixGroup()
private val MASTER_DEFAULT = Master()

/** Put a master or group value back to its default, in the song and in the engine. */
/** [base] is the song's first app rack (SongDeck.base), whose deck's master this is. */
private fun backMaster(editor: SongEditor, base: Int, name: String, v01: Float, update: (Song) -> Song) {
    NativeEngine.setParam(base, "master", name, v01)
    editor.editSong(update)
}

/** A pan position as TalkBack says it: centre, or how far left or right. */
@Composable
private fun panSaid(pan: Float): String {
    val amount = kotlin.math.round(kotlin.math.abs(pan) * 100f).toInt()
    return when {
        amount < 2 -> stringResource(Res.string.a11y_centre)
        pan < 0f -> stringResource(Res.string.a11y_left, amount)
        else -> stringResource(Res.string.a11y_right, amount)
    }
}

/** A meter that reads its level itself, so only it redraws as the level moves. */
@Composable
private fun LiveMeter(level: () -> Float, modifier: Modifier) {
    Meter(level(), modifier)
}
