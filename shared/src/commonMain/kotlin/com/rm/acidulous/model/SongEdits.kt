package com.rm.acidulous.model

import kotlin.math.roundToInt

/**
 * Pure edits on the song. Each returns a new [Song] and nothing here touches
 * the engine. [SongEditor] wraps these with undo.
 */

fun Song.updateTrack(index: Int, f: (Track) -> Track): Song {
    val track = tracks.getOrNull(index) ?: return this
    return copy(tracks = tracks.toMutableList().also { it[index] = f(track) })
}

/** Edits the clip for ([trackIndex], [sceneId]), creating it with [create] if absent. */
fun Song.updateClip(trackIndex: Int, sceneId: String, create: () -> Clip, f: (Clip) -> Clip): Song =
    updateTrack(trackIndex) { track ->
        val current = track.clips[sceneId] ?: create()
        track.copy(clips = track.clips + (sceneId to f(current)))
    }

/** A clip sized to its scene. The recorder uses this when there's no clip yet. */
fun Song.emptyClipFor(sceneId: String): Clip {
    val scene = scenes.firstOrNull { it.id == sceneId } ?: return Clip()
    return Clip(bars = barsOf(scene))
}

fun Song.addNote(trackIndex: Int, sceneId: String, note: Note): Song =
    updateClip(trackIndex, sceneId, { emptyClipFor(sceneId) }) { clip ->
        clip.copy(notes = clip.notes + note)
    }

fun Song.clipLengthTicks(sceneId: String, clip: Clip): Int {
    val scene = scenes.firstOrNull { it.id == sceneId } ?: return clip.bars * 4 * PPQN
    return clip.bars * signatureOf(scene).ticksPerBar
}

// --- Structure: scenes ----------------------------------------------------------

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
fun newId(prefix: String): String = prefix + "-" + kotlin.uuid.Uuid.random().toString().substring(0, 8)

/** Appends a blank scene, or inserts one after [afterIndex]. */
fun Song.addScene(afterIndex: Int? = null, name: String? = null): Song {
    val scene = Scene(id = newId("s"), name = name ?: Names.scene(scenes.size + 1))
    val at = afterIndex?.let { (it + 1).coerceIn(0, scenes.size) } ?: scenes.size
    return copy(scenes = scenes.toMutableList().also { it.add(at, scene) })
}

/** Inserts a copy after [index]: the scene's settings and every track's clip for it. */
fun Song.duplicateScene(index: Int): Song {
    val source = scenes.getOrNull(index) ?: return this
    val dup = source.copy(id = newId("s"), name = Names.copyOf(source.name))
    val newScenes = scenes.toMutableList().also { it.add(index + 1, dup) }
    val newTracks = tracks.map { t ->
        val clip = t.clips[source.id] ?: return@map t
        t.copy(clips = t.clips + (dup.id to clip.copy()))
    }
    return copy(scenes = newScenes, tracks = newTracks)
}

/** Removes the scene and every clip keyed by it. The last scene cannot be removed. */
fun Song.deleteScene(index: Int): Song {
    val scene = scenes.getOrNull(index) ?: return this
    if (scenes.size <= 1) return this
    return copy(
        scenes = scenes - scene,
        tracks = tracks.map { t -> if (scene.id in t.clips) t.copy(clips = t.clips - scene.id) else t },
    )
}

fun Song.moveScene(from: Int, to: Int): Song {
    if (from !in scenes.indices || to !in scenes.indices || from == to) return this
    return copy(scenes = scenes.toMutableList().also { it.add(to, it.removeAt(from)) })
}

fun Song.updateScene(index: Int, f: (Scene) -> Scene): Song {
    val scene = scenes.getOrNull(index) ?: return this
    val next = f(scene)
    if (next === scene) return this
    return copy(scenes = scenes.toMutableList().also { it[index] = next })
}

// --- Structure: tracks ----------------------------------------------------------

const val MAX_TRACKS = 16

fun Song.addTrack(machineType: String, name: String? = null): Song {
    if (tracks.size >= MAX_TRACKS) return this
    val track = Track(id = newId("t"), name = name ?: uniqueTrackName(machineType), machine = Machine(type = machineType))
    return copy(tracks = tracks + track)
}

/**
 * The machine's name for the first track that uses it, then 2, 3 and so on.
 * One Reflux is just "Reflux".
 */
fun Song.uniqueTrackName(base: String): String {
    val taken = tracks.map { it.name }.toSet()
    if (base !in taken) return base
    var n = 2
    while ("$base $n" in taken) ++n
    return "$base $n"
}

fun Song.deleteTrack(index: Int): Song {
    val track = tracks.getOrNull(index) ?: return this
    // Sidechains point at tracks by position, so the tracks after this one
    // move up a place, and a sidechain that listened to this track goes back
    // to its own input.
    return copy(tracks = tracks - track).remapSidechains { k ->
        when {
            k - 1 == index -> 0
            k - 1 > index -> k - 1
            else -> k
        }
    }
}

fun Song.duplicateTrack(index: Int): Song {
    val source = tracks.getOrNull(index) ?: return this
    if (tracks.size >= MAX_TRACKS) return this
    val dup = source.copy(id = newId("t"), name = Names.copyOf(source.name), clips = source.clips.mapValues { it.value.copy() })
    // The copy goes in after its source, so everything after it moves down one.
    return copy(tracks = tracks.toMutableList().also { it.add(index + 1, dup) })
        .remapSidechains { k -> if (k - 1 > index) k + 1 else k }
}

/** The parameter that holds a track's position; see [remapSidechains]. */
const val SIDECHAIN_PARAM = "sidechain"
/** Its steps: 0 for the effect's own input, then the sixteen tracks. */
const val SIDECHAIN_STEPS = 17

/**
 * Re-points every sidechain and keyed mod after tracks have moved.
 *
 * A compressor, gate or filter that listens to another track stores it by
 * position: `sidechain` is 0 for its own input and 1..16 for a track, since
 * that's how the engine, lanes and controller mappings address it. An
 * insert's mod keyed from a track stores it in `mod_key`, 0..15, or none. So
 * moving tracks has to update both everywhere they can live: the inserts,
 * the send buses, the input's, a machine that listens (Diction talking), and
 * any automation lane on them. [f] takes and returns the 1-based track, or 0.
 *
 * A mod keyed from a deleted track hears nothing: its key, and any lane
 * point that named the track, go to none, whatever its source is now, since
 * a lane may switch it to keyed later.
 */
fun Song.remapSidechains(f: (Int) -> Int): Song {
    val last = (SIDECHAIN_STEPS - 1).toFloat()
    fun remap(v01: Float): Float {
        val k = (v01 * last).roundToInt()
        return if (k == 0) v01 else (f(k).coerceIn(0, SIDECHAIN_STEPS - 1) / last)
    }
    /** The key's new value; a deleted track's is none. */
    fun remapKey(v01: Float): Float {
        val k = InsertMod.keyTrack(v01)
        if (k == InsertMod.NO_KEY) return v01
        val to = f(k + 1)
        return if (to == 0) InsertMod.keyValue(InsertMod.NO_KEY) else InsertMod.keyValue(to - 1)
    }
    /** [modLanes]: a lane on one of the slot's mod settings, so it has a mod even with none in its params. */
    fun UnitSlot.remapped(modLanes: Boolean = false): UnitSlot {
        var p = params
        p[SIDECHAIN_PARAM]?.let { p = p + (SIDECHAIN_PARAM to remap(it)) }
        if (modLanes || p.keys.any { InsertMod.isModParam(it) }) {
            val was = p[InsertMod.KEY] ?: 0f
            val now = remapKey(was)
            if (now != was) p = p + (InsertMod.KEY to now)
        }
        return if (p === params) this else copy(params = p)
    }
    val lane = ":$SIDECHAIN_PARAM"
    val keyLane = ":${InsertMod.KEY}"
    return copy(
        tracks = tracks.map { t ->
            val lanes = t.clips.values.flatMap { it.automation.keys }.toSet()
            t.copy(
                machine = t.machine.params[SIDECHAIN_PARAM]?.let { v -> t.machine.copy(params = t.machine.params + (SIDECHAIN_PARAM to remap(v))) } ?: t.machine,
                effects = t.effects.mapIndexed { s, slot ->
                    val unit = "${effectUnit(s)}:"
                    slot.remapped(lanes.any { it.startsWith(unit) && InsertMod.isModParam(laneParam(it)) })
                },
                clips = t.clips.mapValues { (_, c) ->
                    if (c.automation.keys.none { it.endsWith(lane) || it.endsWith(keyLane) }) c
                    else c.copy(automation = c.automation.mapValues { (key, l) ->
                        // A lock's "back to the knob" isn't a track number.
                        when {
                            key.endsWith(lane) ->
                                l.copy(points = l.points.map { if (it.value == LANE_BASE) it else it.copy(value = remap(it.value)) })
                            key.endsWith(keyLane) -> l.copy(
                                points = l.points.map { if (it.value == LANE_BASE) it else it.copy(value = remapKey(it.value)) },
                            )
                            else -> l
                        }
                    })
                },
            )
        },
        master = master.copy(
            sends = master.sends.map { it.remapped() },
            inserts = master.inserts.map { it.remapped() },
            groups = master.groups.map { g -> g.copy(inserts = g.inserts.map { it.remapped() }) },
        ),
        input = input.map { it.remapped() },
    )
}

/**
 * How many inserts' mods would lose their key if track [index] went: keyed
 * from it now, or with a lane that keys it or can switch the source to
 * keyed. A mod on an LFO whose unused key named the track doesn't count.
 */
fun Song.modsKeyedFrom(index: Int): Int {
    fun names(v01: Float) = v01 != LANE_BASE && InsertMod.keyTrack(v01) == index
    fun keyedNow(p: Map<String, Float>) =
        ((p[InsertMod.SOURCE] ?: 0f) * (InsertMod.SOURCES - 1)).roundToInt() == InsertMod.KEYED
    fun counts(p: Map<String, Float>, lanes: List<Lane>, sourceLane: Boolean): Boolean {
        val keyNames = names(p[InsertMod.KEY] ?: 0f)
        return (keyNames && (keyedNow(p) || sourceLane)) || lanes.any { l -> l.points.any { names(it.value) } }
    }
    var n = 0
    tracks.forEachIndexed { t, track ->
        if (t == index) return@forEachIndexed
        track.effects.forEachIndexed { s, slot ->
            val unit = effectUnit(s)
            val autos = track.clips.values.map { it.automation }
            val keyLanes = autos.mapNotNull { it[laneKey(unit, InsertMod.KEY)] }
            val sourceLane = autos.any { laneKey(unit, InsertMod.SOURCE) in it }
            val modded = sourceLane || keyLanes.isNotEmpty() || slot.params.keys.any { InsertMod.isModParam(it) }
            if (modded && counts(slot.params, keyLanes, sourceLane)) n++
        }
    }
    val songSlots = master.sends + master.inserts + master.groups.flatMap { it.inserts } + input
    for (slot in songSlots) if (counts(slot.params, emptyList(), false)) n++
    return n
}

fun Song.changeMachine(index: Int, machineType: String): Song =
    updateTrack(index) { it.copy(machine = Machine(type = machineType)) }

fun Song.renameTrack(index: Int, name: String): Song = updateTrack(index) { it.copy(name = name) }

// --- Machine parameters (song side of a knob) --------------------------------------

/**
 * Sets a mixer value by the name the engine and the lanes use.
 *
 * The strip stores musical units (gain 0..1.5, pan -1..1) but everything that
 * uses names works normalised, so the conversion happens here.
 */
fun Track.withMixerParam(name: String, v01: Float): Track = copy(
    mixer = when (name) {
        "gain" -> mixer.copy(volume = EngineParams.volumeFrom01(v01))
        "pan" -> mixer.copy(pan = EngineParams.panFrom01(v01))
        "sendreverb" -> mixer.copy(sendReverb = v01)
        "senddelay" -> mixer.copy(sendDelay = v01)
        "mute" -> mixer.copy(mute = v01 >= 0.5f)
        "solo" -> mixer.copy(solo = v01 >= 0.5f)
        else -> mixer
    },
)

fun Track.withParam(name: String, v01: Float): Track =
    copy(machine = machine.copy(params = machine.params + (name to v01.coerceIn(0f, 1f))))

fun Track.withPatch(params: Map<String, Float>): Track = copy(machine = machine.copy(params = params))

fun Track.withSetting(name: String, value: String?): Track =
    copy(machine = machine.copy(settings = if (value == null) machine.settings - name else machine.settings + (name to value)))

// --- Insert effects --------------------------------------------------------------------

private fun Track.withEffectSlot(slot: Int, f: (EffectSlot) -> EffectSlot): Track {
    if (slot !in 0 until EFFECT_SLOTS) return this
    val list = List(EFFECT_SLOTS) { effectAt(it) }.toMutableList()
    list[slot] = f(list[slot])
    return copy(effects = list)
}

/**
 * Puts a fresh effect of [type] in [slot], or clears it when empty. Setting
 * the type it already has changes nothing, so its settings are kept.
 */
fun Track.withEffect(slot: Int, type: String): Track =
    withEffectSlot(slot) { if (it.type == type) it else EffectSlot(type = type) }

fun Track.withEffectParam(slot: Int, name: String, v01: Float): Track =
    withEffectSlot(slot) { it.copy(params = it.params + (name to v01.coerceIn(0f, 1f))) }

fun Track.withEffectBypass(slot: Int, bypass: Boolean): Track = withEffectSlot(slot) { it.copy(bypass = bypass) }

/**
 * Puts a whole preset on one slot, replacing what was there.
 *
 * Like [withPatch] for a machine: anything the preset doesn't mention goes to
 * the effect's default, and the panel pushes those defaults itself. The
 * slot's mod stays as it was; an effect preset doesn't carry one. The
 * slot's sidechain track stays too, unless the preset names one.
 */
fun Track.withEffectPatch(slot: Int, params: Map<String, Float>): Track =
    withEffectSlot(slot) {
        val keep = if (SIDECHAIN_PARAM in params) emptyMap() else it.params.filterKeys { k -> k == SIDECHAIN_PARAM }
        it.copy(params = InsertMod.withoutMod(params) + keep + InsertMod.modOf(it.params), fromPatch = false)
    }

/** The unit name the engine uses for a slot: "effect1".."effect4". */
fun effectUnit(slot: Int): String = "effect${slot + 1}"

/** The unit a send bus's parameters use. */
fun sendUnit(slot: Int): String = "send${slot + 1}"

// --- Groups in the mixer ------------------------------------------------------------

/** The unit a group insert's parameters use: "group1fx1" .. "group4fx2". */
fun groupInsertUnit(group: Int, slot: Int): String = "group${group + 1}fx${slot + 1}"

private fun Song.withGroup(group: Int, f: (MixGroup) -> MixGroup): Song {
    val list = master.groups
    if (group !in list.indices) return this
    return copy(master = master.copy(groups = list.toMutableList().also { it[group] = f(it[group]) }))
}

/** Adds a new group at the end, if there's room. */
fun Song.addGroup(name: String): Song {
    if (master.groups.size >= MAX_GROUPS) return this
    return copy(master = master.copy(groups = master.groups + MixGroup(name = name)))
}

fun Song.renameGroup(group: Int, name: String): Song = withGroup(group) { it.copy(name = name) }
fun Song.withGroupVolume(group: Int, volume: Float): Song = withGroup(group) { it.copy(volume = volume) }
fun Song.withGroupMute(group: Int, mute: Boolean): Song = withGroup(group) { it.copy(mute = mute) }
fun Song.withGroupSolo(group: Int, solo: Boolean): Song = withGroup(group) { it.copy(solo = solo) }
fun Song.withGroupPan(group: Int, pan: Float): Song = withGroup(group) { it.copy(pan = pan) }

private fun Song.withGroupInsertSlot(group: Int, slot: Int, f: (UnitSlot) -> UnitSlot): Song {
    if (slot !in 0 until GROUP_INSERT_SLOTS) return this
    return withGroup(group) { g ->
        val list = List(GROUP_INSERT_SLOTS) { g.insertAt(it) }.toMutableList()
        list[slot] = f(list[slot])
        g.copy(inserts = list)
    }
}
fun Song.withGroupInsert(group: Int, slot: Int, type: String): Song =
    withGroupInsertSlot(group, slot) { if (type == it.type) it else UnitSlot(type) }
fun Song.withGroupInsertParam(group: Int, slot: Int, name: String, v01: Float): Song =
    withGroupInsertSlot(group, slot) { it.copy(params = it.params + (name to v01)) }
fun Song.withGroupInsertBypass(group: Int, slot: Int, bypass: Boolean): Song =
    withGroupInsertSlot(group, slot) { it.copy(bypass = bypass) }

/**
 * Removes group [group]. Its tracks go back to the master, and tracks in the
 * groups after it move down with their group.
 */
fun Song.deleteGroup(group: Int): Song {
    if (group !in master.groups.indices) return this
    val n = group + 1
    // The perform pages' target follows its group, or goes back to the whole
    // mix if its group is the one being removed.
    val target = master.perform.target
    val retarget = when {
        target == n -> 0
        target > n -> target - 1
        else -> target
    }
    return copy(
        master = master.copy(
            groups = master.groups.filterIndexed { i, _ -> i != group },
            perform = master.perform.copy(target = retarget),
        ),
        tracks = tracks.map { t ->
            val o = t.mixer.output
            when {
                o == n -> t.copy(mixer = t.mixer.copy(output = 0))
                o > n -> t.copy(mixer = t.mixer.copy(output = o - 1))
                else -> t
            }
        },
    )
}

/**
 * Songs saved in 0.7.0 had groups as tracks with a Bus machine. Each becomes a
 * mixer group with its tracks routed to it, and the Bus track is removed.
 */
fun Song.busTracksToGroups(): Song {
    val buses = tracks.withIndex().filter { it.value.machine.type == "Bus" }.map { it.index }
    if (buses.isEmpty()) return this
    val room = MAX_GROUPS - master.groups.size
    val groupOf = HashMap<Int, Int>() // old 1-based track number -> new group number, 0 for none
    var groups = master.groups
    for ((i, b) in buses.withIndex()) {
        if (i < room) {
            val t = tracks[b]
            groups = groups + MixGroup(t.name, t.mixer.volume, t.mixer.mute, t.mixer.solo, t.effects, t.mixer.pan)
            groupOf[b + 1] = groups.size
        } else {
            groupOf[b + 1] = 0
        }
    }
    var song = copy(
        master = master.copy(groups = groups),
        tracks = tracks.map { t ->
            val to = groupOf[t.mixer.output]
            if (to == null || t.machine.type == "Bus") t else t.copy(mixer = t.mixer.copy(output = to))
        },
    )
    for (b in buses.sortedDescending()) song = song.deleteTrack(b)
    return song
}

/** The unit a master insert's parameters use: "master1", "master2". */
fun masterInsertUnit(slot: Int): String = "master${slot + 1}"

private fun Song.withMasterInsertSlot(slot: Int, f: (UnitSlot) -> UnitSlot): Song {
    if (slot !in 0 until MASTER_INSERT_SLOTS) return this
    val list = List(MASTER_INSERT_SLOTS) { master.insertAt(it) }.toMutableList()
    list[slot] = f(list[slot])
    return copy(master = master.copy(inserts = list))
}

fun Song.withMasterInsert(slot: Int, type: String): Song =
    withMasterInsertSlot(slot) { if (type == it.type) it else UnitSlot(type) }

fun Song.withMasterInsertParam(slot: Int, name: String, v01: Float): Song =
    withMasterInsertSlot(slot) { it.copy(params = it.params + (name to v01)) }

fun Song.withMasterInsertBypass(slot: Int, bypass: Boolean): Song =
    withMasterInsertSlot(slot) { it.copy(bypass = bypass) }

/** Puts [type] on [slot]'s send. A different type starts fresh; the same type keeps its settings. */
fun Song.withSend(slot: Int, type: String): Song {
    if (slot !in 0 until SEND_SLOTS) return this
    val list = List(SEND_SLOTS) { master.sendAt(it) }.toMutableList()
    list[slot] = if (type == list[slot].type) list[slot] else UnitSlot(type)
    return copy(master = master.copy(sends = list))
}

/** Sets one parameter of [slot]'s send, by the effect's own name for it. */
fun Song.withSendParam(slot: Int, name: String, v01: Float): Song {
    if (slot !in 0 until SEND_SLOTS) return this
    val list = List(SEND_SLOTS) { master.sendAt(it) }.toMutableList()
    val s = list[slot]
    list[slot] = s.copy(params = s.params + (name to v01))
    return copy(master = master.copy(sends = list))
}

fun Song.withSendBypass(slot: Int, bypass: Boolean): Song {
    if (slot !in 0 until SEND_SLOTS) return this
    val list = List(SEND_SLOTS) { master.sendAt(it) }.toMutableList()
    list[slot] = list[slot].copy(bypass = bypass)
    return copy(master = master.copy(sends = list))
}
/**
 * The effect slot a unit names: a track insert ("effect1".."effect4", on
 * [rack]), a send, a master or group insert, or an input effect. Null if
 * there is no such slot.
 */
fun Song.slotOf(rack: Int, unit: String): UnitSlot? {
    effectSlotOf(unit)?.let { return tracks.getOrNull(rack)?.effectAt(it) }
    Regex("""(send|master|input)([12])""").matchEntire(unit)?.let {
        val slot = it.groupValues[2].toInt() - 1
        return when (it.groupValues[1]) {
            "send" -> master.sendAt(slot)
            "master" -> master.insertAt(slot)
            else -> inputAt(slot)
        }
    }
    Regex("""group([1-4])fx([12])""").matchEntire(unit)?.let {
        return master.groups.getOrNull(it.groupValues[1].toInt() - 1)?.insertAt(it.groupValues[2].toInt() - 1)
    }
    return null
}

/** Sets (or with null, removes) one word setting on the slot [unit] names. */
fun Song.withSlotSetting(rack: Int, unit: String, name: String, value: String?): Song {
    val f: (UnitSlot) -> UnitSlot = { s -> s.copy(settings = if (value == null) s.settings - name else s.settings + (name to value)) }
    effectSlotOf(unit)?.let { slot ->
        val track = tracks.getOrNull(rack) ?: return this
        return copy(tracks = tracks.toMutableList().also { it[rack] = track.withEffectSlot(slot, f) })
    }
    Regex("""(send|master|input)([12])""").matchEntire(unit)?.let { m ->
        val slot = m.groupValues[2].toInt() - 1
        return when (m.groupValues[1]) {
            "send" -> {
                if (slot !in 0 until SEND_SLOTS) return this
                copy(master = master.copy(sends = List(SEND_SLOTS) { if (it == slot) f(master.sendAt(it)) else master.sendAt(it) }))
            }
            "master" -> withMasterInsertSlot(slot, f)
            else -> {
                if (slot !in 0 until INPUT_SLOTS) return this
                copy(input = List(INPUT_SLOTS) { if (it == slot) f(inputAt(it)) else inputAt(it) })
            }
        }
    }
    Regex("""group([1-4])fx([12])""").matchEntire(unit)?.let { m ->
        val g = m.groupValues[1].toInt() - 1
        val slot = m.groupValues[2].toInt() - 1
        if (slot !in 0 until GROUP_INSERT_SLOTS) return this
        return withGroup(g) { group -> group.copy(inserts = List(GROUP_INSERT_SLOTS) { if (it == slot) f(group.insertAt(it)) else group.insertAt(it) }) }
    }
    return this
}

fun effectSlotOf(unit: String): Int? = when (unit) { "effect1" -> 0; "effect2" -> 1; "effect3" -> 2; "effect4" -> 3; else -> null }

// --- The input chain ---------------------------------------------------------------

/** The unit an input effect's parameters use: "input1", "input2". */
fun inputUnit(slot: Int): String = "input${slot + 1}"

/** Puts [type] on [slot]'s input effect. A different type starts fresh; the same type keeps its settings. */
fun Song.withInputFx(slot: Int, type: String): Song {
    if (slot !in 0 until INPUT_SLOTS) return this
    val list = List(INPUT_SLOTS) { inputAt(it) }.toMutableList()
    list[slot] = if (type == list[slot].type) list[slot] else UnitSlot(type)
    return copy(input = list)
}

fun Song.withInputFxParam(slot: Int, name: String, v01: Float): Song {
    if (slot !in 0 until INPUT_SLOTS) return this
    val list = List(INPUT_SLOTS) { inputAt(it) }.toMutableList()
    val s = list[slot]
    list[slot] = s.copy(params = s.params + (name to v01))
    return copy(input = list)
}

fun Song.withInputFxBypass(slot: Int, bypass: Boolean): Song {
    if (slot !in 0 until INPUT_SLOTS) return this
    val list = List(INPUT_SLOTS) { inputAt(it) }.toMutableList()
    list[slot] = list[slot].copy(bypass = bypass)
    return copy(input = list)
}

// --- Modifiers ---------------------------------------------------------------------------

private fun Track.withModifierSlot(slot: Int, f: (UnitSlot) -> UnitSlot): Track {
    if (slot !in 0 until MODIFIER_SLOTS) return this
    val list = List(MODIFIER_SLOTS) { modifierAt(it) }.toMutableList()
    list[slot] = f(list[slot])
    return copy(modifiers = list)
}

/** Like [withEffect]: setting the type it already has keeps its settings. */
fun Track.withModifier(slot: Int, type: String): Track =
    withModifierSlot(slot) { if (it.type == type) it else UnitSlot(type = type) }
fun Track.withModifierParam(slot: Int, name: String, v01: Float): Track =
    withModifierSlot(slot) { it.copy(params = it.params + (name to v01.coerceIn(0f, 1f))) }
fun Track.withModifierBypass(slot: Int, bypass: Boolean): Track = withModifierSlot(slot) { it.copy(bypass = bypass) }

/**
 * Puts a whole preset on a modifier slot, like [withEffectPatch]: anything
 * the preset doesn't mention goes to its default. What [PatchStore.modifierKeeps]
 * names stays as it was.
 */
fun Track.withModifierPatch(slot: Int, params: Map<String, Float>): Track =
    withModifierSlot(slot) {
        it.copy(params = params.filterKeys { k -> !PatchStore.modifierKeeps(k) } +
            it.params.filterKeys { k -> PatchStore.modifierKeeps(k) })
    }

fun modifierUnit(slot: Int): String = "mod${slot + 1}"
fun modifierSlotOf(unit: String): Int? = when (unit) { "mod1" -> 0; "mod2" -> 1; "mod3" -> 2; else -> null }

/** How long the song plays once through, with scene tempos and ramps but ignoring glides into a scene. */
fun Song.durationSeconds(): Float {
    var total = 0f
    for (scene in scenes) {
        total += passSeconds(scene, last = false) * (scene.repeat - 1) + passSeconds(scene, last = true)
    }
    return total
}

/**
 * One pass of [scene], in seconds. Ramps only happen on the last pass. A
 * tempo moving evenly from b0 to b1 over n beats takes
 * 60 n ln(b1/b0) / (b1 - b0) seconds (the integral of one over the tempo).
 */
fun Song.passSeconds(scene: Scene, last: Boolean): Float {
    val bpm = scene.tempo?.bpm ?: tempo
    val beatsPerBar = signatureOf(scene).ticksPerBar.toFloat() / PPQN
    val bars = barsOf(scene)
    val ramp = scene.ramp?.takeIf { last && it.toBpm > 0f && it.toBpm != bpm }
        ?: return bars * beatsPerBar * 60f / bpm
    val rampBars = ramp.bars.coerceIn(1, bars)
    val steady = (bars - rampBars) * beatsPerBar * 60f / bpm
    val beats = rampBars * beatsPerBar
    val ramped = 60f * beats * kotlin.math.ln(ramp.toBpm / bpm) / (ramp.toBpm - bpm)
    return steady + ramped
}

/**
 * Seconds into the song at [repeat] of scene [sceneIndex], [tick] into that
 * pass, timed as [durationSeconds] is.
 */
fun Song.secondsAt(sceneIndex: Int, repeat: Int, tick: Long): Float {
    var total = 0f
    for (i in 0 until sceneIndex.coerceAtMost(scenes.size)) {
        val s = scenes[i]
        total += passSeconds(s, last = false) * (s.repeat - 1) + passSeconds(s, last = true)
    }
    val scene = scenes.getOrNull(sceneIndex) ?: return total
    val r = repeat.coerceIn(0, scene.repeat - 1)
    return total + passSeconds(scene, last = false) * r + secondsIntoPass(scene, last = r == scene.repeat - 1, tick)
}

/** Seconds [tick] into one pass of [scene]; a ramp is integrated as in [passSeconds]. */
private fun Song.secondsIntoPass(scene: Scene, last: Boolean, tick: Long): Float {
    val bpm = scene.tempo?.bpm ?: tempo
    val ticksPerBar = signatureOf(scene).ticksPerBar
    val bars = barsOf(scene)
    val t = tick.coerceIn(0L, bars.toLong() * ticksPerBar).toFloat()
    val ramp = scene.ramp?.takeIf { last && it.toBpm > 0f && it.toBpm != bpm }
        ?: return t / PPQN * 60f / bpm
    val rampStart = (bars - ramp.bars.coerceIn(1, bars)).toFloat() * ticksPerBar
    if (t <= rampStart) return t / PPQN * 60f / bpm
    val beats = (bars.toFloat() * ticksPerBar - rampStart) / PPQN
    val x = (t - rampStart) / PPQN
    val now = bpm + (ramp.toBpm - bpm) * x / beats
    return rampStart / PPQN * 60f / bpm + 60f * beats * kotlin.math.ln(now / bpm) / (ramp.toBpm - bpm)
}

/**
 * Sets a master parameter by name, so a mapped controller reaches it the same
 * way it reaches a track.
 *
 * The names are the engine's own ([MasterBus]'s table), matching
 * [Track.withMixerParam].
 */
fun Song.withMasterParam(name: String, v01: Float): Song {
    groupParam(name)?.let { (g, what) ->
        return if (what == "gain") withGroupVolume(g, EngineParams.volumeFrom01(v01)) else withGroupPan(g, EngineParams.panFrom01(v01))
    }
    return copy(master = when (name) {
        "volume" -> master.copy(volume = EngineParams.volumeFrom01(v01))
        // Send effect parameters are reached under the units `send1` and
        // `send2` by the effect's own names; see [Song.withSendParam].
        "limiteron" -> master.copy(limiter = master.limiter.copy(on = v01 >= 0.5f))
        "limiterdrive" -> master.copy(limiter = master.limiter.copy(drive = v01))
        else -> master
    })
}

/** A group strip's master parameter ("g1gain" .. "g4pan") as its group index and "gain" or "pan". */
fun groupParam(name: String): Pair<Int, String>? {
    val m = Regex("g([1-9])(gain|pan)").matchEntire(name) ?: return null
    return (m.groupValues[1].toInt() - 1) to m.groupValues[2]
}

/**
 * Every Venue playing the impulse [old] plays [new] instead, for a room that was
 * renamed (the new path) or deleted (""). The song is returned as it was when none does.
 */
fun Song.withImpulseChanged(old: String, new: String): Song {
    var changed = false
    val f: (UnitSlot) -> UnitSlot = { s ->
        if (s.type == VenueRooms.TYPE && s.settings[VenueRooms.SETTING] == old) {
            changed = true
            s.copy(settings = s.settings + (VenueRooms.SETTING to new))
        } else s
    }
    val next = copy(
        tracks = tracks.map { t -> t.copy(effects = t.effects.map(f)) },
        input = input.map(f),
        master = master.copy(
            sends = master.sends.map(f),
            inserts = master.inserts.map(f),
            groups = master.groups.map { g -> g.copy(inserts = g.inserts.map(f)) },
        ),
    )
    return if (changed) next else this
}

/** Swaps what two lane keys of [a] and [b] unit name, so automation follows its unit. */
private fun Map<String, Lane>.withUnitsSwapped(a: String, b: String): Map<String, Lane> =
    entries.associate { (k, v) ->
        val unit = k.substringBefore(':')
        val name = k.substringAfter(':', "")
        (if (unit == a) laneKey(b, name) else if (unit == b) laneKey(a, name) else k) to v
    }

private fun Track.withUnitsSwapped(a: String, b: String): Track =
    copy(clips = clips.mapValues { (_, c) -> if (c.automation.isEmpty()) c else c.copy(automation = c.automation.withUnitsSwapped(a, b)) })

/** Swaps insert effects [a] and [b], with their automation, so the sound follows the move. */
fun Track.withEffectsSwapped(a: Int, b: Int): Track {
    if (a == b || a !in 0 until EFFECT_SLOTS || b !in 0 until EFFECT_SLOTS) return this
    val list = List(EFFECT_SLOTS) { effectAt(it) }.toMutableList()
    list[a] = list[b].also { list[b] = list[a] }
    return copy(effects = list).withUnitsSwapped(effectUnit(a), effectUnit(b))
}

/** Swaps modifiers [a] and [b], with their automation. */
fun Track.withModifiersSwapped(a: Int, b: Int): Track {
    if (a == b || a !in 0 until MODIFIER_SLOTS || b !in 0 until MODIFIER_SLOTS) return this
    val list = List(MODIFIER_SLOTS) { modifierAt(it) }.toMutableList()
    list[a] = list[b].also { list[b] = list[a] }
    return copy(modifiers = list).withUnitsSwapped(modifierUnit(a), modifierUnit(b))
}
