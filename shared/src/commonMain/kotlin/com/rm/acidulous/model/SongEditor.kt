package com.rm.acidulous.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * Every change to the song goes through here.
 *
 * Undo is per track for note edits. Each track has its own undo/redo history
 * of whole Track values, which are immutable, so an entry is just a
 * reference. Structure edits (scenes, tracks, song settings) have a separate
 * song-level history, which the main screen's undo uses.
 *
 * Gestures like dragging a note are merged: [beginGesture] captures the track
 * once, [updateGesture] works from that base so drags are absolute rather
 * than cumulative, and only [endGesture] writes an undo step. [onChange] says
 * whether the caller should push to the engine now (taps, gesture ends) or
 * may throttle (mid-gesture).
 *
 * Several gestures can be open at once, one per finger, each with its own id
 * (or a [GestureHold]). Gestures on the same track, or on the song, compose:
 * the track as it was when the first of them began is kept, and each update
 * applies every open gesture's latest change to it in the order they began.
 * The undo step is written when the last of them ends.
 */
class SongEditor(
    initial: Song,
    private val onChange: (song: Song, pushNow: Boolean) -> Unit,
) {
    var song: Song = initial
        private set

    /**
     * The song as it was last saved or loaded. [dirty] is whether the open
     * song differs from it. A state, so a header showing the mark follows a save.
     */
    private var saved by androidx.compose.runtime.mutableStateOf<Song?>(initial)

    /** Whether the open song has changes that aren't saved. Read [song] on the screen too, so edits are followed. */
    val dirty: Boolean get() = song != saved

    /** The open song, or [now] if given, is what's saved. */
    fun markSaved(now: Song = song) { saved = now }

    /** Nothing is saved for the open song, so it counts as changed. */
    fun markUnsaved() { saved = null }

    private class History {
        val undo = ArrayDeque<Track>()
        val redo = ArrayDeque<Track>()
    }

    private val histories = HashMap<String, History>()

    /**
     * Counts changes to any history, so a button showing [canUndo] or
     * [canUndoSong] updates when it changes. The histories themselves aren't
     * state, and a screen that isn't rebuilt otherwise (the editor, since it
     * stopped rebuilding for every meter reading) showed a greyed undo after
     * an edit, and ignored the tap.
     */
    private var historyChanges by androidx.compose.runtime.mutableIntStateOf(0)
    private val songUndo = ArrayDeque<Song>()
    private val songRedo = ArrayDeque<Song>()
    /** Each track as the current take last left it, by track id; see [recorded]. */
    private val takes = HashMap<String, Track>()

    /** One gesture's latest change; [f] is null until its first update. */
    private class Step<T>(val id: Int) {
        var f: ((T) -> T)? = null
        var done = false
    }

    /**
     * Gestures open together on one track or on the song. [root] is the value
     * before the first of them, [last] the result of their changes when last applied.
     */
    private class Overlap<T>(var root: T) {
        val steps = ArrayList<Step<T>>()
        var last: T? = null
        /** Applied after the steps; see [recordedUnder]. */
        var finish: ((T) -> T)? = null
        fun result(): T {
            var v = root
            for (s in steps) s.f?.let { v = it(v) }
            finish?.let { v = it(v) }
            last = v
            return v
        }
        /** [root] with [finish], for when the gestures close. */
        fun finishedRoot(): T = finish?.invoke(root) ?: root
        val open: Boolean get() = steps.any { !it.done }
    }

    /** Open track gestures by track id, so they follow the track if others move. */
    private val trackOverlaps = HashMap<String, Overlap<Track>>()
    /** Which track each open gesture id is on. */
    private val gestureTracks = HashMap<Int, String>()
    private var songOverlap: Overlap<Song>? = null

    /** Renames the open song without an undo step: the file is renamed with it, which undo can't bring back. */
    fun rename(name: String) {
        if (song.name == name) return
        song = song.copy(name = name)
        // Undo and redo keep the new name, so they can't bring the old file back.
        for (q in listOf(songUndo, songRedo)) for (i in q.indices) q[i] = q[i].copy(name = name)
        onChange(song, true)
    }

    /** Replaces the whole song (load, or a structural edit from elsewhere). Clears histories. */
    fun replace(newSong: Song, push: Boolean = true) {
        song = newSong
        histories.clear()
        songUndo.clear()
        songRedo.clear()
        dropGestures()
        takes.clear()
        historyChanges++
        onChange(song, push)
    }

    /**
     * Changes the song, and what undo and redo can bring back, by [f]
     * without an undo step: for paths that moved under the song.
     */
    fun rewrite(f: (Song) -> Song) {
        // A track on its own goes through [f] inside a song, which only looks at each track.
        fun track(t: Track): Track = f(song.copy(tracks = listOf(t))).tracks[0]
        song = f(song)
        for (q in listOf(songUndo, songRedo)) for (i in q.indices) q[i] = f(q[i])
        for (h in histories.values) for (q in listOf(h.undo, h.redo)) for (i in q.indices) q[i] = track(q[i])
        historyChanges++
        onChange(song, true)
    }

    private fun dropGestures() {
        trackOverlaps.clear()
        gestureTracks.clear()
        songOverlap = null
    }

    /**
     * Takes over [other]'s song with its undo and redo and what it was last
     * saved as, for when the queued song becomes the open one. [other] isn't
     * used after.
     */
    fun adopt(other: SongEditor, push: Boolean = false) {
        song = other.song
        saved = other.saved
        histories.clear()
        histories.putAll(other.histories)
        songUndo.clear()
        songUndo.addAll(other.songUndo)
        songRedo.clear()
        songRedo.addAll(other.songRedo)
        dropGestures()
        takes.clear()
        historyChanges++
        onChange(song, push)
    }

    /**
     * A mapped controller moved a parameter.
     *
     * Does the same three things a knob does: the engine hears it, the lane
     * records it while armed, and the song stores it so the on-screen knob
     * matches and the patch saves.
     *
     * No undo entry, on purpose. One turn of a controller knob is a hundred
     * CC messages, and a controller has no begin and end like an on-screen
     * knob does, so there's no good place to close an undo step.
     */
    fun applyMapped(trackIndex: Int, unit: String, name: String, v01: Float, appRack: Int = trackIndex) {
        // [appRack] is where this song's track sounds: the queued song's are 16 on.
        com.rm.acidulous.engine.NativeEngine.setParam(appRack, unit, name, v01, record = true)
        // The master is shared by all tracks, so it's a song edit, same as
        // the mixer's own faders.
        if (unit == "master") {
            // Under an open song gesture too, so its next update keeps this.
            songOverlap?.let { it.root = it.root.withMasterParam(name, v01) }
            song = song.withMasterParam(name, v01)
            onChange(song, false)
            return
        }
        val slot = effectSlotOf(unit) ?: modifierSlotOf(unit)
        quietly(trackIndex, pushNow = false) { before ->
            when {
                unit == "machine" -> before.withParam(name, v01)
                unit.startsWith("effect") && slot != null -> before.withEffectParam(slot, name, v01)
                unit.startsWith("mod") && slot != null -> before.withModifierParam(slot, name, v01)
                unit == "channel" -> before.withMixerParam(name, v01)
                else -> before
            }
        }
    }

    /**
     * Changes a track without an undo step. Under open gestures on the track
     * the change goes under them, so their next update keeps it.
     */
    private fun quietly(trackIndex: Int, pushNow: Boolean, f: (Track) -> Track) {
        val before = song.tracks.getOrNull(trackIndex) ?: return
        val o = trackOverlaps[before.id]
        if (o == null) {
            val after = f(before)
            if (after !== before) commit(trackIndex, after, pushNow)
            return
        }
        val root = f(o.root)
        if (root === o.root) return
        o.root = root
        commit(trackIndex, o.result(), pushNow)
    }

    // --- Track-scoped edits (undoable) ---------------------------------------------

    /**
     * [f] changes the track as it is. While gestures are open on the track
     * (a tap with one finger, a drag with another) [f] goes under them and
     * the undo step is the track without the drags.
     */
    fun edit(trackIndex: Int, push: Boolean = true, f: (Track) -> Track) {
        val before = song.tracks.getOrNull(trackIndex) ?: return
        val o = trackOverlaps[before.id]
        val was = o?.root ?: before
        val after = f(was)
        if (after === was) return
        pushUndo(before.id, o?.finishedRoot() ?: was)
        historyChanges++
        if (o == null) commit(trackIndex, after, pushNow = push)
        else {
            o.root = after
            commit(trackIndex, o.result(), pushNow = push)
        }
    }

    private fun pushUndo(trackId: String, track: Track) {
        val h = historyFor(trackId)
        h.undo.addLast(track)
        if (h.undo.size > MAX_HISTORY) h.undo.removeFirst()
        h.redo.clear()
    }

    /**
     * A recording put notes on a track. A whole take is one undo step: the
     * first notes write the step and the rest join it, but only while the
     * track is still as the take left it. If anything else touched the track
     * in between (an edit, an undo), a new step starts, so someone else's
     * change never gets folded into the take.
     */
    fun recorded(trackIndex: Int, track: Track, push: Boolean = false) {
        val before = song.tracks.getOrNull(trackIndex) ?: return
        if (track === before) return
        val o = trackOverlaps[before.id]
        if (o == null) {
            if (takes[before.id] === before) quietly(trackIndex, push) { track } else edit(trackIndex, push) { track }
        } else recordedUnder(trackIndex, o, before, track, push)
        // What's there now, which under an open gesture isn't [track] itself.
        song.tracks.getOrNull(trackIndex)?.let { takes[it.id] = it }
    }

    /**
     * The recorder worked on the track as shown, open drags and all, so under
     * a drag only what it added or took out goes in. The roll's drags pick
     * notes by index in the base, so notes taken out stay in the base and are
     * left out after the drags ([Overlap.finish]), and leave the base when
     * the last gesture ends.
     */
    private fun recordedUnder(trackIndex: Int, o: Overlap<Track>, shown: Track, made: Track, push: Boolean) {
        val was = o.root
        val undoTo = o.finishedRoot()
        val gone = HashMap<String, List<Note>>()
        val root = recordedOnto(was, shown, made, gone)
        if (root === was && gone.isEmpty()) return
        if (takes[shown.id] !== shown) {
            pushUndo(shown.id, undoTo)
            historyChanges++
        }
        if (gone.isNotEmpty()) {
            val all = goneUnder.getOrPut(shown.id) { HashMap() }
            for ((sceneId, notes) in gone) all[sceneId] = (all[sceneId] ?: emptyList()) + notes
            o.finish = { t -> withoutNotes(t, all) }
        }
        o.root = root
        commit(trackIndex, o.result(), push)
    }

    /** Notes a recording took out under an open gesture, by track id, then scene id. */
    private val goneUnder = HashMap<String, HashMap<String, List<Note>>>()

    /** [t] without [gone]'s notes (by identity), clip by clip. */
    private fun withoutNotes(t: Track, gone: Map<String, List<Note>>): Track {
        var clips = t.clips
        for ((sceneId, notes) in gone) {
            val clip = clips[sceneId] ?: continue
            val kept = clip.notes.filterNot { n -> notes.any { it === n } }
            if (kept.size != clip.notes.size) clips = clips + (sceneId to clip.copy(notes = kept))
        }
        return if (clips === t.clips) t else t.copy(clips = clips)
    }

    /**
     * [under] with what the recorder did between [shown] and [made], clip by
     * clip: notes added and lanes it wrote. Notes it took out (by identity)
     * go in [gone] by scene id.
     */
    private fun recordedOnto(under: Track, shown: Track, made: Track, gone: MutableMap<String, List<Note>>): Track {
        var clips = under.clips
        for ((sceneId, clip) in made.clips) {
            val was = shown.clips[sceneId]
            if (clip === was) continue
            val base = under.clips[sceneId] ?: if (was == null) { clips = clips + (sceneId to clip); continue } else song.emptyClipFor(sceneId)
            val wasNotes = was?.notes ?: emptyList()
            val added = clip.notes.filter { n -> wasNotes.none { it === n } }
            val taken = wasNotes.filter { n -> clip.notes.none { it === n } }
            if (taken.isNotEmpty()) gone[sceneId] = taken
            val lanes = clip.automation.filter { (k, lane) -> was?.automation?.get(k) !== lane }
            if (added.isEmpty() && lanes.isEmpty()) continue
            val notes = if (added.isEmpty()) base.notes else base.notes + added
            clips = clips + (sceneId to base.copy(notes = notes, automation = base.automation + lanes))
        }
        return if (clips === under.clips) under else under.copy(clips = clips)
    }

    /** The take is over, so the next recorded notes start a new undo step. */
    fun endTake() = takes.clear()

    fun editClip(trackIndex: Int, sceneId: String, push: Boolean = true, f: (Clip) -> Clip) = edit(trackIndex, push) { track ->
        val current = track.clips[sceneId] ?: song.emptyClipFor(sceneId)
        val next = f(current)
        if (next === current) track else track.copy(clips = track.clips + (sceneId to next))
    }

    /** The open song and every song and track its undo and redo can bring back. */
    fun withHistory(): List<Song> =
        listOf(song, song.copy(tracks = histories.values.flatMap { it.undo + it.redo } + takes.values + trackOverlaps.values.map { it.root })) +
            songUndo + songRedo + listOfNotNull(songOverlap?.root)

    /** Changes a clip without an undo step, for work the app does by itself. */
    fun editClipQuietly(trackIndex: Int, sceneId: String, f: (Clip) -> Clip) = quietly(trackIndex, pushNow = true) { before ->
        val current = before.clips[sceneId] ?: song.emptyClipFor(sceneId)
        val next = f(current)
        if (next === current) before else before.copy(clips = before.clips + (sceneId to next))
    }

    // Each reads historyChanges first, which is always true, so a caller in
    // composition is told when a history changes.
    fun canUndo(trackIndex: Int): Boolean = historyChanges >= 0 && song.tracks.getOrNull(trackIndex)?.let { histories[it.id]?.undo?.isNotEmpty() } == true
    fun canRedo(trackIndex: Int): Boolean = historyChanges >= 0 && song.tracks.getOrNull(trackIndex)?.let { histories[it.id]?.redo?.isNotEmpty() } == true

    // Undo and redo wait while a finger is still on the track.
    fun undo(trackIndex: Int) {
        val current = song.tracks.getOrNull(trackIndex) ?: return
        if (current.id in trackOverlaps) return
        val h = histories[current.id] ?: return
        val previous = h.undo.removeLastOrNull() ?: return
        h.redo.addLast(current)
        historyChanges++
        commit(trackIndex, keepFreezes(previous, current), pushNow = true)
    }

    fun redo(trackIndex: Int) {
        val current = song.tracks.getOrNull(trackIndex) ?: return
        if (current.id in trackOverlaps) return
        val h = histories[current.id] ?: return
        val next = h.redo.removeLastOrNull() ?: return
        h.undo.addLast(current)
        historyChanges++
        commit(trackIndex, keepFreezes(next, current), pushNow = true)
    }

    // --- Gestures ---------------------------------------------------------------------

    /** Opens a gesture on a track and returns its id, or 0 if there's no such track. */
    fun beginGesture(trackIndex: Int): Int {
        val track = song.tracks.getOrNull(trackIndex) ?: return 0
        val id = nextId++
        trackOverlaps.getOrPut(track.id) { Overlap(track) }.steps += Step(id)
        gestureTracks[id] = track.id
        return id
    }

    /** [f] is applied to the gesture's base track, so it must describe the total change so far. */
    fun updateGesture(id: Int, pushNow: Boolean = false, f: (Track) -> Track) {
        val trackId = gestureTracks[id] ?: return
        val o = trackOverlaps[trackId] ?: return
        val step = o.steps.firstOrNull { it.id == id } ?: return
        step.f = f
        val i = song.tracks.indexOfFirst { it.id == trackId }
        if (i >= 0) commit(i, o.result(), pushNow)
    }

    /**
     * [pushNow] is for gestures made of separate steps rather than one drag.
     * Otherwise the drag throttle would hold back the last step until the
     * gesture ends, and that's the step being listened to.
     */
    fun updateGestureClip(id: Int, sceneId: String, pushNow: Boolean = false, f: (Clip) -> Clip) = updateGesture(id, pushNow) { track ->
        val current = track.clips[sceneId] ?: song.emptyClipFor(sceneId)
        track.copy(clips = track.clips + (sceneId to f(current)))
    }

    /** Keeps the gesture's change. The undo step is written when the last gesture open on the track ends. */
    fun endGesture(id: Int) {
        val trackId = gestureTracks.remove(id) ?: return
        val o = trackOverlaps[trackId] ?: return
        val step = o.steps.firstOrNull { it.id == id } ?: return
        step.done = true
        if (o.open) {
            if (step.f != null) onChange(song, true)
            return
        }
        closeTrackOverlap(trackId, o)
    }

    /** The last gesture on the track has ended: the undo step is the track without the drags. */
    private fun closeTrackOverlap(trackId: String, o: Overlap<Track>) {
        trackOverlaps.remove(trackId)
        goneUnder.remove(trackId)
        val root = o.finishedRoot()
        val after = song.tracks.firstOrNull { it.id == trackId } ?: return
        if (after === root) return
        pushUndo(trackId, root)
        historyChanges++
        onChange(song, true)
    }

    /** Takes back this gesture's change only; other gestures on the track keep theirs. */
    fun cancelGesture(id: Int) {
        val trackId = gestureTracks.remove(id) ?: return
        val o = trackOverlaps[trackId] ?: return
        o.steps.removeAll { it.id == id }
        val i = song.tracks.indexOfFirst { it.id == trackId }
        if (i >= 0) commit(i, o.result(), pushNow = true)
        if (o.open) return
        closeTrackOverlap(trackId, o)
    }

    // --- Song-scoped edits (structure), with their own history -------------------------

    /**
     * [f] goes under any open drags: a track being dragged takes it on the
     * track as it was before the drag, and an open song gesture takes it on
     * its base too. The undo step is the song without the drags.
     */
    fun editSong(f: (Song) -> Song) {
        val base = withTrackRoots(song)
        val o = songOverlap
        // Under an open song gesture [f] runs once, on the song without the
        // gesture, which then goes back on top.
        val under = if (o == null) base else mergeTracks(o.root, o.last ?: o.root, base)
        val made = f(under)
        if (made === under) return
        songUndo.addLast(under)
        if (songUndo.size > MAX_HISTORY) songUndo.removeFirst()
        songRedo.clear()
        historyChanges++
        song = withTrackDrags(if (o == null) made else { o.root = made; o.result() })
        onChange(song, true)
    }

    /** [s] with each track under an open gesture as it was before the gesture. */
    private fun withTrackRoots(s: Song): Song {
        if (trackOverlaps.isEmpty()) return s
        val tracks = s.tracks.map { trackOverlaps[it.id]?.root ?: it }
        return if (tracks.indices.all { tracks[it] === s.tracks[it] }) s else s.copy(tracks = tracks)
    }

    /** Takes [s]'s tracks as the new roots of their open gestures and puts the gestures back on top. */
    private fun withTrackDrags(s: Song): Song {
        if (trackOverlaps.isEmpty()) return s
        val now = song.tracks.associateBy { it.id }
        val tracks = s.tracks.map { t ->
            val o = trackOverlaps[t.id] ?: return@map t
            // Left alone, it stays as the drag has it now.
            if (t === o.root) return@map now[t.id] ?: o.result()
            o.root = t
            o.result()
        }
        return if (tracks.indices.all { tracks[it] === s.tracks[it] }) s else s.copy(tracks = tracks)
    }

    /** A clip changed as a song-level edit, so the song's undo takes it back. */
    fun editSongClip(trackIndex: Int, sceneId: String, f: (Clip) -> Clip) = editSong { s ->
        val track = s.tracks.getOrNull(trackIndex) ?: return@editSong s
        val current = track.clips[sceneId] ?: s.emptyClipFor(sceneId)
        val next = f(current)
        if (next === current) s
        else s.copy(tracks = s.tracks.toMutableList().also { it[trackIndex] = track.copy(clips = track.clips + (sceneId to next)) })
    }

    // A continuous song-level edit (a master fader drag): one undo step when the last one open ends.

    fun beginSongGesture(): Int {
        val id = nextId++
        (songOverlap ?: Overlap(song).also { songOverlap = it }).steps += Step(id)
        return id
    }

    /**
     * [f] is applied to the gesture's base song, so describe the total change so far.
     * Tracks [f] leaves alone stay as they are now, so track edits made during
     * the drag are kept.
     */
    fun updateSongGesture(id: Int, f: (Song) -> Song) {
        val o = songOverlap ?: return
        val step = o.steps.firstOrNull { it.id == id && !it.done } ?: return
        step.f = f
        song = mergeTracks(o.result(), o.root, song)
        onChange(song, false)
    }

    fun endSongGesture(id: Int) {
        val o = songOverlap ?: return
        val step = o.steps.firstOrNull { it.id == id && !it.done } ?: return
        step.done = true
        if (o.open) {
            if (step.f != null) onChange(song, true)
            return
        }
        songOverlap = null
        val last = o.last ?: return
        if (last === o.root) return
        songUndo.addLast(mergeTracks(o.root, last, song))
        if (songUndo.size > MAX_HISTORY) songUndo.removeFirst()
        songRedo.clear()
        historyChanges++
        onChange(song, true)
    }

    /**
     * [made] with each track [from] left as it was taken from [now] instead.
     * Kept as [made] if the track lists don't line up.
     */
    private fun mergeTracks(made: Song, from: Song, now: Song): Song {
        val n = made.tracks.size
        if (from.tracks.size != n || now.tracks.size != n) return made
        val tracks = List(n) { i -> if (made.tracks[i] === from.tracks[i]) now.tracks[i] else made.tracks[i] }
        return if (tracks.indices.all { tracks[it] === made.tracks[it] }) made else made.copy(tracks = tracks)
    }

    /** [song], read so a composable showing part of it follows edits, undo and redo. */
    val observedSong: Song get() = if (historyChanges >= 0) song else song

    fun canUndoSong(): Boolean = historyChanges >= 0 && songUndo.isNotEmpty()
    fun canRedoSong(): Boolean = historyChanges >= 0 && songRedo.isNotEmpty()

    // Song undo and redo wait while any gesture is open, since they restore every track.
    private val dragging: Boolean get() = songOverlap != null || trackOverlaps.isNotEmpty()

    fun undoSong() {
        if (dragging) return
        val previous = songUndo.removeLastOrNull() ?: return
        songRedo.addLast(song)
        historyChanges++
        song = keepFreezes(previous, song)
        onChange(song, true)
    }

    fun redoSong() {
        if (dragging) return
        val next = songRedo.removeLastOrNull() ?: return
        songUndo.addLast(song)
        historyChanges++
        song = keepFreezes(next, song)
        onChange(song, true)
    }

    private fun commit(trackIndex: Int, track: Track, pushNow: Boolean) {
        song = song.copy(tracks = song.tracks.toMutableList().also { it[trackIndex] = track })
        onChange(song, pushNow)
    }

    /**
     * Freezing and thawing aren't undo steps: a freeze is a cache of the
     * clip. So a restored track keeps each clip's freeze as it is now, the
     * same as editing a frozen clip's notes keeps its freeze. A clip that
     * isn't there now comes back unfrozen.
     */
    private fun keepFreezes(restored: Track, current: Track): Track {
        if (restored.clips.all { (id, c) -> c.frozen === current.clips[id]?.frozen }) return restored
        return restored.copy(clips = restored.clips.mapValues { (id, c) ->
            val now = current.clips[id]?.frozen
            if (c.frozen === now) c else c.copy(frozen = now)
        })
    }

    /** The same over a whole song, by track id. A track that isn't there now keeps its own freezes. */
    private fun keepFreezes(restored: Song, current: Song): Song {
        val byId = current.tracks.associateBy { it.id }
        val tracks = restored.tracks.map { t -> byId[t.id]?.let { keepFreezes(t, it) } ?: t }
        return if (tracks.indices.all { tracks[it] === restored.tracks[it] }) restored else restored.copy(tracks = tracks)
    }

    private fun historyFor(trackId: String) = histories.getOrPut(trackId) { History() }

    private companion object {
        const val MAX_HISTORY = 200
        /** Gesture ids, unique across editors so one ended on the wrong editor does nothing. UI thread only. */
        var nextId = 1
    }
}

/**
 * One control's open gesture, for controls whose start, change and end come
 * as separate calls. Each control that drags keeps its own, so two fingers on
 * two controls never share one. It remembers which editor it began on, and
 * beginning again ends what it still held.
 */
class GestureHold {
    private var editor: SongEditor? = null
    private var id = 0
    private var onSong = false
    // Each part's latest change, for one drag that sets several values (the mod step bars).
    private val parts = LinkedHashMap<String, (Track) -> Track>()
    private val songParts = LinkedHashMap<String, (Song) -> Song>()

    val active: Boolean get() = id != 0

    fun begin(editor: SongEditor, trackIndex: Int) {
        end()
        this.editor = editor
        id = editor.beginGesture(trackIndex)
        onSong = false
    }

    fun beginSong(editor: SongEditor) {
        end()
        this.editor = editor
        id = editor.beginSongGesture()
        onSong = true
    }

    /**
     * Sets [part]'s change in this gesture and keeps the changes made to its
     * other parts, so a drag across several values keeps every one it set.
     * With one part it's [update].
     */
    fun updatePart(part: String, pushNow: Boolean = false, f: (Track) -> Track) {
        if (onSong || editor == null) return
        parts[part] = f
        val all = parts.values.toList()
        update(pushNow) { t -> all.fold(t) { acc, g -> g(acc) } }
    }

    /** [updatePart] for a change to the clip in [sceneId]. */
    fun updateClipPart(part: String, sceneId: String, pushNow: Boolean = false, f: (Clip) -> Clip) {
        val e = editor ?: return
        updatePart(part, pushNow) { track ->
            val current = track.clips[sceneId] ?: e.song.emptyClipFor(sceneId)
            track.copy(clips = track.clips + (sceneId to f(current)))
        }
    }

    /** [updatePart] for a song gesture. */
    fun updateSongPart(part: String, f: (Song) -> Song) {
        if (!onSong || editor == null) return
        songParts[part] = f
        val all = songParts.values.toList()
        updateSong { s -> all.fold(s) { acc, g -> g(acc) } }
    }

    fun update(pushNow: Boolean = false, f: (Track) -> Track) {
        if (!onSong) editor?.updateGesture(id, pushNow, f)
    }

    fun updateClip(sceneId: String, pushNow: Boolean = false, f: (Clip) -> Clip) {
        if (!onSong) editor?.updateGestureClip(id, sceneId, pushNow, f)
    }

    fun updateSong(f: (Song) -> Song) {
        if (onSong) editor?.updateSongGesture(id, f)
    }

    fun end() {
        val e = editor ?: return
        if (onSong) e.endSongGesture(id) else e.endGesture(id)
        forget()
    }

    /** Takes a track gesture's change back. A song gesture just ends. */
    fun cancel() {
        val e = editor ?: return
        if (onSong) e.endSongGesture(id) else e.cancelGesture(id)
        forget()
    }

    private fun forget() {
        editor = null
        id = 0
        parts.clear()
        songParts.clear()
    }
}

/** A [GestureHold] per control, by name, for a panel of several controls. */
class GestureHolds {
    private val holds = HashMap<String, GestureHold>()
    operator fun get(name: String): GestureHold = holds.getOrPut(name) { GestureHold() }

    fun endAll() = holds.values.forEach { it.end() }
}
