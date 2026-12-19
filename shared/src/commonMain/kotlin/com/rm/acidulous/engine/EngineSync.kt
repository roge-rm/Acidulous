package com.rm.acidulous.engine

import com.rm.acidulous.io.*

import com.rm.acidulous.model.lyrics.Accent
import com.rm.acidulous.model.lyrics.Lexicon
import com.rm.acidulous.model.lyrics.Lyrics
import kotlin.concurrent.Volatile

import com.rm.acidulous.util.format

import com.rm.acidulous.util.Log
import com.rm.acidulous.model.Locks
import com.rm.acidulous.model.Track
import com.rm.acidulous.model.Clip
import com.rm.acidulous.model.RISER_LENGTHS
import com.rm.acidulous.model.STOP_LENGTHS
import com.rm.acidulous.model.SWING_MAX
import com.rm.acidulous.model.THROW_TIMES
import com.rm.acidulous.model.SWING_STRAIGHT
import com.rm.acidulous.model.swingOf
import com.rm.acidulous.model.EFFECT_SLOTS
import com.rm.acidulous.model.EngineParams
import com.rm.acidulous.model.effectSlotOf
import com.rm.acidulous.model.effectUnit
import com.rm.acidulous.model.MODIFIER_SLOTS
import com.rm.acidulous.model.modifierSlotOf
import com.rm.acidulous.model.modifierUnit
import com.rm.acidulous.model.MachineUi
import com.rm.acidulous.model.Master
import com.rm.acidulous.model.Mixer
import com.rm.acidulous.model.PlayMode
import com.rm.acidulous.model.INPUT_SLOTS
import com.rm.acidulous.model.inputUnit
import com.rm.acidulous.model.GROUP_INSERT_SLOTS
import com.rm.acidulous.model.MASTER_INSERT_SLOTS
import com.rm.acidulous.model.MAX_GROUPS
import com.rm.acidulous.model.MixGroup
import com.rm.acidulous.model.groupInsertUnit
import com.rm.acidulous.model.SEND_SLOTS
import com.rm.acidulous.model.masterInsertUnit
import com.rm.acidulous.model.BIAS_MACHINE
import com.rm.acidulous.model.reelSpec
import com.rm.acidulous.model.sendUnit
import com.rm.acidulous.model.slotOf
import com.rm.acidulous.model.VenueRooms
import com.rm.acidulous.model.BorrowFiles
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.laneParam
import com.rm.acidulous.model.isPedalLane
import com.rm.acidulous.model.laneUnit
import com.rm.acidulous.res.*
import org.jetbrains.compose.resources.StringResource

/**
 * The one place the song meets the engine.
 *
 * The engine plays immutable snapshots and never sees the [Song] itself.
 * [push] builds one through the native builder and commits it as one
 * constructor-queue record, applied at a block boundary. Call it after every
 * edit.
 */
object EngineSync {
    /** The open song's end goes by Settings > two songs, not its repeat button: it doesn't loop back to its start. */
    var endsOverride = false

    /**
     * What the engine has been sent, so only changes are sent again. The live
     * one is [live]; a recording that mustn't touch the engine runs the
     * ensure functions against a [Memory] of its own, which the loads running
     * on the worker can't see. Each deck has its own live memory: deck d's
     * track t is engine rack d * 16 + t.
     */
    class Memory(val live: Boolean = false, deck: Int = 0) {
        /** The app's deck: 0 the open song's, 1 the queued one's (see NativeEngine.playingDeck). Swapped by [swapDecks]. */
        var deck = deck
        /** Which memory this is, for keys that must not change when the decks swap. */
        val id = deck
        /** The deck's first rack, as the app numbers them. */
        val base get() = deck * RACKS
        /** The screen's readouts (formula errors, map status and the like) follow deck 0 only. */
        val shown get() = live && deck == 0
        val mounted = arrayOfNulls<String>(RACKS)
        val mountedEffects = Array(RACKS) { arrayOfNulls<String>(EFFECT_SLOTS) }
        val mountedModifiers = Array(RACKS) { arrayOfNulls<String>(MODIFIER_SLOTS) }
        val mountedInput = arrayOfNulls<String>(INPUT_SLOTS)
        val loadedSamples = HashMap<String, String>() // "rack:slot" -> relative path
        val loadedMaps = arrayOfNulls<String>(RACKS)   // the source string a rack's map was built from
        val loadedFreezes = arrayOfNulls<String>(RACKS) // which frozen clips a rack has, as one identity string
        val builtClouds = arrayOfNulls<String>(RACKS)   // the spectrum a rack's Cumulus tables were built from
        val loadedFormulas = arrayOfNulls<String>(RACKS) // the text a rack's Formulate was compiled from
        val loadedTakes = arrayOfNulls<String>(RACKS)    // the file a rack's Pollen is granulating
        val loadedReels = arrayOfNulls<String>(RACKS)    // the spec a rack's Bias was built from
        val loadedVoices = arrayOfNulls<String>(RACKS * 2) // the specs a rack's Diction sings and morphs from
        /** Voice specs by setting, and the save they were read at, so an index isn't read on every sync. */
        val voiceSpecs = mutableMapOf<String, Pair<Int, String>>()
        val loadedPatches = arrayOfNulls<String>(RACKS)
        val mountedSends = arrayOfNulls<String>(SEND_SLOTS)
        val mountedMasterInserts = arrayOfNulls<String>(MASTER_INSERT_SLOTS)
        val mountedGroupInserts = Array(MAX_GROUPS) { arrayOfNulls<String>(GROUP_INSERT_SLOTS) }
        /** What each rack was last told about its tuning, so only changes are pushed. */
        val pushedTuning = arrayOfNulls<String>(RACKS)
        /** The song's own tuning as last pushed, for the group, master and input inserts. */
        var pushedSongTuning: String? = null
        /** The macro names each rack was last told. */
        val pushedMacros = arrayOfNulls<String>(RACKS)
        /** The formula each Formula effect slot was last given, by [effectFormulaKey]; absent when it isn't a Formula. */
        val loadedEffectFormulas = mutableMapOf<String, String>()
        /** What each Venue slot was last built from, by [effectFormulaKey]: the impulse and its shape. */
        val loadedImpulses = mutableMapOf<String, String>()

        fun clear() {
        mounted.fill(null)
        mountedEffects.forEach { it.fill(null) }
        mountedModifiers.forEach { it.fill(null) }
        mountedInput.fill(null)
        loadedSamples.clear()
        loadedMaps.fill(null)
        loadedFreezes.fill(null)
        builtClouds.fill(null)
        loadedFormulas.fill(null)
        loadedEffectFormulas.clear()
        loadedImpulses.clear()
        loadedTakes.fill(null)
        loadedReels.fill(null)
        loadedVoices.fill(null)
        loadedPatches.fill(null)
        mountedSends.fill(null)
        mountedMasterInserts.fill(null)
        mountedGroupInserts.forEach { it.fill(null) }
        pushedTuning.fill(null)
        pushedSongTuning = null
        pushedMacros.fill(null)
        voiceSpecs.clear()
    }
    }
    private var live = Memory(true)
    /** The queued song's deck. */
    private var queuedLive = Memory(true, 1)
    private fun memoryOf(deck: Int) = if (deck == 0) live else queuedLive

    private const val TAG = "Acidulous.Sync"
    private const val RACKS = 16
    /** Most clips have no per-note expression, so they can all share this. */
    private val EMPTY_FLOATS = FloatArray(0)


    /**
     * The result of the last formula compile, by rack: empty if it worked,
     * otherwise the reason. The panel shows it so a typed formula never
     * fails silently.
     */
    val formulaErrors = androidx.compose.runtime.mutableStateMapOf<Int, String>()

    /**
     * The same for Formula effects, by slot: "3:effect1" for a track insert
     * (rack 3), "-1:master2" and the like for the song's own slots.
     */
    val effectFormulaErrors = androidx.compose.runtime.mutableStateMapOf<String, String>()

    /** The key [effectFormulaErrors] uses for a slot. */
    fun effectFormulaKey(rack: Int, unit: String): String = "${if (effectSlotOf(unit) != null) rack else -1}:$unit"

    /** [effectFormulaKey] with the deck in front past deck 0, for the loaders' bookkeeping both decks share. */
    private fun slotKey(m: Memory, rack: Int, unit: String): String =
        if (m.id == 0) effectFormulaKey(rack, unit) else "d${m.id}/" + effectFormulaKey(rack, unit)

    /**
     * What the engine said about the last Nexus patch it built, by rack:
     * empty if all was well, otherwise why, such as a formula module whose
     * expression doesn't parse. The patch editor shows it.
     */
    val nexusWarnings = androidx.compose.runtime.mutableStateMapOf<Int, String>()
    // Building a multisample means parsing and decoding, sometimes tens of
    // megabytes, so it never runs on the caller's thread.
    private val mapLoader = com.rm.acidulous.util.SerialWorker("Acidulous.MapLoader")
    /** Hands a load to the worker, or for a recording's memory runs it here at once. */
    private fun load(m: Memory, task: suspend () -> Unit) {
        if (m.live) mapLoader.execute(task) else com.rm.acidulous.util.runNow(task)
    }

    /** Runs [block] with a memory of its own, for recording what a fresh engine would be sent. Nothing live is touched. */
    fun <T> scratch(block: (Memory) -> T): T = block(Memory())

    /** What the live memory holds as one text, for a test to compare. */
    fun memoryText(): String = buildString {
        fun add(name: String, a: Array<String?>) { append(name).append(a.joinToString(",", "[", "]")).append('\n') }
        val m = live
        add("mounted", m.mounted); add("input", m.mountedInput); add("maps", m.loadedMaps); add("freezes", m.loadedFreezes)
        add("clouds", m.builtClouds); add("formulas", m.loadedFormulas); add("takes", m.loadedTakes); add("reels", m.loadedReels)
        add("voices", m.loadedVoices); add("patches", m.loadedPatches); add("sends", m.mountedSends)
        add("masterInserts", m.mountedMasterInserts); add("tuning", m.pushedTuning); add("macros", m.pushedMacros)
        m.mountedEffects.forEachIndexed { i, a -> add("fx$i", a) }
        m.mountedModifiers.forEachIndexed { i, a -> add("mod$i", a) }
        m.mountedGroupInserts.forEachIndexed { i, a -> add("group$i", a) }
        append("samples").append(m.loadedSamples.entries.sortedBy { it.key }.joinToString()).append('\n')
        append("effectFormulas").append(m.loadedEffectFormulas.entries.sortedBy { it.key }.joinToString()).append('\n')
        append("impulses").append(m.loadedImpulses.entries.sortedBy { it.key }.joinToString()).append('\n')
        append("voiceSpecs").append(m.voiceSpecs.entries.sortedBy { it.key }.joinToString()).append('\n')
        append("synced").append(synced?.name).append('\n')
        append("status").append(mapStatus).append(patchStatus).append('\n')
    }

    /** Returns once the loads handed to the worker so far have run, for tools that need the engine settled. */
    suspend fun loadsDone() {
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        mapLoader.execute { done.complete(Unit) }
        done.await()
    }

    /** Set while a map is being built, so the panel can say so. */
    @Volatile var mapStatus: String = ""
        private set

    /** Where relative sample paths in the document resolve. Set once at startup. */
    var sampleRoot: com.rm.acidulous.io.File? = null

    /** Where frozen clips are written and read. Set once, at startup. */
    var freezeRoot: com.rm.acidulous.io.File? = null
    var patchStatus: String = ""
        private set

    /**
     * A new engine is empty, so forget everything this remembers sending and
     * the next push sends it all.
     *
     * The engine is restarted whenever the activity is (a language change, a
     * keyboard plugged in, Android bringing the app back), but this object
     * lives as long as the process. Without this it would skip mounting
     * machines and the song would come back silent. Called before every
     * start.
     */
    fun forgetEngine() {
        // The host keeps its decoded impulses across a restart; any slot not a Venue after it lets go of its own.
        com.rm.acidulous.util.locked(orphanImpulses) {
            orphanImpulses.addAll(live.loadedImpulses.keys)
            orphanImpulses.addAll(queuedLive.loadedImpulses.keys)
        }
        live.clear()
        queuedLive.clear()
        synced = null
        syncedQueued = null
    }


    /**
     * Reports something the user did that didn't work, in words they can act
     * on, like a file that isn't a supported format. Set by the host.
     */
    var onProblem: ((StringResource, Array<out Any>) -> Unit)? = null

    /** A string resource and its arguments, so the host shows it in the user's language. */
    private fun problem(message: StringResource, vararg args: Any) {
        Log.w(TAG, "problem $message: ${args.joinToString(" | ")}")
        onProblem?.invoke(message, args)
    }

    /** A file's own name, which is what the user recognises. */
    private fun shortName(rel: String) = rel.substringAfterLast('/')

    /**
     * Pads reference samples by a path relative to [sampleRoot] in
     * `Machine.settings` ("p03_sample"). Loads what changed and clears what
     * was removed.
     */
    fun ensureSamples(song: Song, m: Memory = live) {
        val root = sampleRoot ?: return
        song.tracks.forEachIndexed { rack, track ->
            if (rack >= RACKS || !MachineUi.acceptsSamples(track.machine.type)) return@forEachIndexed
            for (pad in 0 until 13) {
                val key = "$rack:$pad"
                val rel = track.machine.settings["p%02d_sample".format(pad)] ?: ""
                if (m.loadedSamples[key] == rel) continue
                if (m.mounted[rack] != track.machine.type) continue // machine not m.mounted yet
                if (rel.isEmpty() && m.loadedSamples[key] == null) { m.loadedSamples[key] = ""; continue } // never loaded: nothing to clear
                val err = NativeEngine.loadSample(m.base + rack, pad, if (rel.isEmpty()) "" else com.rm.acidulous.io.File(root, rel).absolutePath)
                // The key is set either way, so a file that won't load is
                // reported once, not on every sync. Changing the setting
                // tries again.
                m.loadedSamples[key] = rel
                if (err.isNotEmpty()) problem(Res.string.sync_pad_failed, pad + 1, shortName(rel), err)
            }
            // The shared file the pads slice, in the slot above them. One copy
            // for all thirteen pads, instead of decoding a large file thirteen
            // times. It can also be much longer than a pad sample.
            val sliceKey = "$rack:shared"
            val sliceRel = track.machine.settings["slice_sample"] ?: ""
            if (m.loadedSamples[sliceKey] != sliceRel && m.mounted[rack] == track.machine.type &&
                !(sliceRel.isEmpty() && m.loadedSamples[sliceKey] == null)) {
                val err = NativeEngine.loadSample(
                    m.base + rack, 13, if (sliceRel.isEmpty()) "" else com.rm.acidulous.io.File(root, sliceRel).absolutePath,
                    // The longer limit: one file for the whole machine, so it
                    // can be a whole track rather than a break.
                    maxSeconds = NativeEngine.SLICE_SECONDS,
                )
                m.loadedSamples[sliceKey] = sliceRel
                if (err.isNotEmpty()) problem(Res.string.sync_file_failed, shortName(sliceRel), err)
            }
        }
    }

    /**
     * Makes the racks match the tracks: mounts what's missing or changed and
     * unmounts racks whose track is gone. The index is the rack id, so
     * deleting a track shifts the ones after it and their machines remount on
     * their new racks.
     */
    fun ensureMachines(song: Song, m: Memory = live) {
        song.tracks.forEachIndexed { rack, track ->
            if (rack < RACKS && m.mounted[rack] != track.machine.type) {
                if (NativeEngine.mountMachine(m.base + rack, track.machine.type)) {
                    m.mounted[rack] = track.machine.type
                    for (pad in 0 until 13) m.loadedSamples.remove("$rack:$pad") // a new machine starts empty
                    m.loadedMaps[rack] = null
                    m.loadedTakes[rack] = null
                    m.loadedVoices[rack * 2] = null
                    m.loadedVoices[rack * 2 + 1] = null
                } else {
                    Log.w(TAG, "could not mount ${track.machine.type} on rack $rack")
                }
            }
        }
        for (rack in song.tracks.size until RACKS) {
            if (m.mounted[rack] != null) {
                NativeEngine.unmountMachine(m.base + rack)
                m.mounted[rack] = null
            }
        }
    }

    /**
     * The same for insert slots: a slot whose type changed gets a new effect
     * (or none), so its state starts clean. A slot with the same type keeps
     * its effect and only has its parameters pushed.
     */
    fun ensureEffects(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            for (slot in 0 until EFFECT_SLOTS) {
                val want = track?.effectAt(slot)?.type?.ifEmpty { null }
                if (m.mountedEffects[rack][slot] == want) continue
                if (NativeEngine.mountEffect(m.base + rack, slot, want ?: "")) m.mountedEffects[rack][slot] = want
                else Log.w(TAG, "could not mount effect ${want ?: "(none)"} on rack $rack slot $slot")
            }
        }
    }

    /**
     * Mounts new effects in [slots] of [rack] at the next sync, even where the
     * type is the same, so a patch's inserts start with nothing ringing on.
     */
    /** [remountEffects] for app rack [appRack]: a track of the open song (0-15) or the queued one (16-31). */
    fun remountEffectsAt(appRack: Int, slots: Collection<Int>) {
        if (appRack !in 0 until 2 * RACKS) return
        remountEffects(appRack % RACKS, slots, memoryOf(appRack / RACKS))
    }

    fun remountEffects(rack: Int, slots: Collection<Int>, m: Memory = live) {
        if (rack !in 0 until RACKS) return
        for (slot in slots) {
            if (slot !in 0 until EFFECT_SLOTS) continue
            m.mountedEffects[rack][slot] = null
            m.loadedEffectFormulas.remove(effectFormulaKey(rack, effectUnit(slot)))
            val key = slotKey(m, rack, effectUnit(slot))
            if (m.loadedImpulses.remove(key) != null && m.live) com.rm.acidulous.util.locked(orphanImpulses) { orphanImpulses.add(key) }
        }
    }

    /**
     * The two send buses, the same way.
     *
     * One array rather than sixteen, because sends belong to the song, not a
     * rack.
     */

    fun ensureSends(song: Song, m: Memory = live) {
        for (slot in 0 until SEND_SLOTS) {
            val want = song.master.sendAt(slot).type.ifEmpty { null }
            if (m.mountedSends[slot] == want) continue
            if (if (m.deck == 0) NativeEngine.mountSend(slot, want ?: "") else NativeEngine.deckMountSend(m.deck, slot, want ?: "")) m.mountedSends[slot] = want
            else Log.w(TAG, "could not mount send ${want ?: "(none)"} on slot $slot")
        }
        // The master inserts, the same way.
        for (slot in 0 until MASTER_INSERT_SLOTS) {
            val want = song.master.insertAt(slot).type.ifEmpty { null }
            if (m.mountedMasterInserts[slot] == want) continue
            if (if (m.deck == 0) NativeEngine.mountMasterInsert(slot, want ?: "") else NativeEngine.deckMountMasterInsert(m.deck, slot, want ?: "")) m.mountedMasterInserts[slot] = want
            else Log.w(TAG, "could not mount master insert ${want ?: "(none)"} on slot $slot")
        }
    }

    /** The mixer groups' inserts. A group that doesn't exist has empty slots. */
    fun ensureGroups(song: Song, m: Memory = live) {
        for (g in 0 until MAX_GROUPS) for (slot in 0 until GROUP_INSERT_SLOTS) {
            val want = song.master.groups.getOrNull(g)?.insertAt(slot)?.type?.ifEmpty { null }
            if (m.mountedGroupInserts[g][slot] == want) continue
            if (if (m.deck == 0) NativeEngine.mountGroupInsert(g, slot, want ?: "") else NativeEngine.deckMountGroupInsert(m.deck, g, slot, want ?: "")) m.mountedGroupInserts[g][slot] = want
            else Log.w(TAG, "could not mount group ${g + 1} insert ${want ?: "(none)"} on slot $slot")
        }
    }

    /**
     * Effects on the incoming audio.
     *
     * Same shape as [ensureSends] and m.mounted the same way. The difference is
     * that the engine runs them before the input is published, so they're
     * recorded into the take rather than applied on playback.
     */
    fun ensureInputFx(song: Song, m: Memory = live) {
        if (m.deck != 0) return // the input is the set's, and follows deck 0's song
        for (slot in 0 until INPUT_SLOTS) {
            val want = song.inputAt(slot).type.ifEmpty { null }
            if (m.mountedInput[slot] == want) continue
            if (NativeEngine.mountInputEffect(slot, want ?: "")) m.mountedInput[slot] = want
            else Log.w(TAG, "could not mount input effect ${want ?: "(none)"} on slot $slot")
        }
    }

    /**
     * Mosaic's instrument: a SoundFont preset or a list of WAV zones. The
     * source string is the identity, so nothing reloads unless it changes.
     */
    fun ensureSampleMaps(song: Song, m: Memory = live) {
        val root = sampleRoot ?: return
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val wanted = when {
                track == null || !MachineUi.acceptsSampleMap(track.machine.type) -> null
                m.mounted[rack] != track.machine.type -> null // wait for the machine
                else -> {
                    val sf2 = track.machine.settings["sf2"].orEmpty()
                    if (sf2.isNotEmpty()) "sf2:${track.machine.settings["sf2preset"] ?: "0"}:$sf2"
                    else track.machine.settings["zones"].orEmpty().ifEmpty { null }?.let { "zones:$it" }
                }
            }
            if (m.loadedMaps[rack] == wanted) continue
            m.loadedMaps[rack] = wanted
            if (wanted == null) continue
            val settings = track!!.machine.settings
            load(m) {
                if (m.shown) mapStatus = "loading…"
                val error = if (wanted.startsWith("sf2:")) {
                    val preset = settings["sf2preset"]?.toIntOrNull() ?: 0
                    NativeEngine.loadSoundFont(m.base + rack, com.rm.acidulous.io.File(root, settings["sf2"]!!).absolutePath, preset)
                } else {
                    val zones = com.rm.acidulous.model.Zones.decode(settings["zones"])
                    NativeEngine.loadZoneMap(m.base + rack, com.rm.acidulous.model.Zones.spec(zones, root), track.name)
                }
                if (m.shown) mapStatus = if (error.isEmpty()) "" else error
                if (error.isNotEmpty()) {
                    Log.w(TAG, "rack $rack map: $error")
                    m.loadedMaps[rack] = null // let a retry happen
                }
            }
        }
    }

    /** Modifiers follow the same rule as effects: remount on type change only. */
    fun ensureModifiers(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            for (slot in 0 until MODIFIER_SLOTS) {
                val want = track?.modifierAt(slot)?.type?.ifEmpty { null }
                if (m.mountedModifiers[rack][slot] == want) continue
                if (NativeEngine.mountInputMod(m.base + rack, slot, want ?: "")) m.mountedModifiers[rack][slot] = want
                else Log.w(TAG, "could not mount modifier ${want ?: "(none)"} on rack $rack slot $slot")
            }
        }
    }

    /**
     * The frozen clips a rack should have. The identity is the whole list, so
     * freezing or thawing one clip reloads that rack's set and leaves the
     * other racks alone, and nothing reloads while editing around a freeze.
     *
     * An outdated freeze (Freeze.outdated) is left out, so its clip plays the
     * machine. The tempo is the engine's to check (Rack::updateFrozen).
     */
    fun ensureFrozen(song: Song, m: Memory = live) {
        val root = freezeRoot ?: return
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val frozen = song.scenes.mapNotNull { scene ->
                val clip = track?.clips?.get(scene.id) ?: return@mapNotNull null
                val f = clip.frozen ?: return@mapNotNull null
                if (com.rm.acidulous.model.Freeze.outdated(song, track, clip, scene)) return@mapNotNull null
                Triple(scene.engineId, f, com.rm.acidulous.io.File(root, f.file))
            }.filter { it.third.isFile }
            val identity = frozen.joinToString(";") {
                "${it.first}:${it.second.file}:${it.second.bpm}:${it.second.ticks}:${it.second.tail}"
            }
            if (m.loadedFreezes[rack] == identity) continue
            m.loadedFreezes[rack] = identity
            load(m) {
                val error = NativeEngine.loadFrozen(
                    m.base + rack,
                    frozen.map { it.first }.toLongArray(),
                    frozen.map { it.third.absolutePath }.toTypedArray(),
                    frozen.map { it.second.bpm }.toFloatArray(),
                    frozen.map { it.second.ticks }.toIntArray(),
                    frozen.map { it.second.tail }.toIntArray(),
                )
                if (error.isNotEmpty()) {
                    Log.w(TAG, "frozen clips for rack $rack: $error")
                    m.loadedFreezes[rack] = null // let a retry happen
                } else if (frozen.isNotEmpty()) {
                    Log.i(TAG, "rack $rack holds ${frozen.size} frozen clip(s)")
                }
            }
        }
    }

    /**
     * What an audio track holds: a window into a file per scene, per lane.
     *
     * Unlike other machines, a tape's audio lives in the clips rather than in
     * `Machine.settings`, so [ensureSamples] and [ensureTakes] don't see it.
     * The spec is built from the whole track and is its own identity (see
     * `model/Bias.kt`), so nothing is sent until a take is added, trimmed or
     * moved.
     *
     * Runs off-thread like sample maps: five minutes of audio is the biggest
     * decode in the app.
     */
    fun ensureReels(song: Song, m: Memory = live) {
        val root = sampleRoot ?: return
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val wanted = when {
                track == null || track.machine.type != BIAS_MACHINE -> ""
                m.mounted[rack] != BIAS_MACHINE -> continue // wait for the machine
                else -> reelSpec(song, track, root)
            }
            // Never loaded and nothing to load: don't send an empty spec to
            // every non-tape rack on the first sync.
            if (m.loadedReels[rack] == null && wanted.isEmpty()) { m.loadedReels[rack] = ""; continue }
            if (m.loadedReels[rack] == wanted) continue
            m.loadedReels[rack] = wanted
            load(m) {
                if (m.shown) mapStatus = if (wanted.isEmpty()) "" else "Reading audio..."
                val error = NativeEngine.loadReel(m.base + rack, wanted)
                if (m.shown) mapStatus = ""
                if (error.isNotEmpty()) {
                    problem(Res.string.sync_tape_failed, error)
                    m.loadedReels[rack] = null // let a retry happen
                } else if (wanted.isNotEmpty()) {
                    Log.i(TAG, "rack $rack holds ${wanted.count { it == '\n' }} audio region(s)")
                }
            }
        }
    }

    /**
     * Cumulus's tables. Its spectrum parameters each mean an inverse
     * transform of about a quarter of a million points, so they're watched
     * here and rebuilt off-thread once they settle, rather than smoothed on
     * the audio thread. Everything from `morph` on is live and goes through
     * the normal parameter path.
     */
    fun ensureClouds(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val wanted = if (track?.machine?.type != "Cumulus" || m.mounted[rack] != "Cumulus") {
                null
            } else {
                CLOUD_PARAMS.joinToString(",") { "%s=%.5f".format(it, track.machine.params[it] ?: -1f) }
            }
            if (m.builtClouds[rack] == wanted) continue
            m.builtClouds[rack] = wanted
            if (wanted == null) continue
            load(m) {
                val values = FloatArray(CLOUD_PARAMS.size) { i ->
                    track!!.machine.params[CLOUD_PARAMS[i]] ?: Float.NaN
                }
                val error = NativeEngine.buildCloud(m.base + rack, values)
                if (error.isNotEmpty()) {
                    Log.w(TAG, "cumulus rack $rack: $error")
                    m.builtClouds[rack] = null // let a retry happen
                }
            }
        }
    }


    /**
     * Formula effects' expressions, in every slot an effect can go in. Like
     * [ensureFormulas]: compiled on a worker and handed to the effect. A slot
     * that stops being a Formula drops out of the cache, so a fresh one gets
     * its formula again.
     */
    fun ensureEffectFormulas(song: Song, m: Memory = live) {
        val slots = buildList {
            for (rack in 0 until RACKS) for (slot in 0 until EFFECT_SLOTS) add(Triple(rack, effectUnit(slot), m.mountedEffects[rack][slot]))
            for (slot in 0 until SEND_SLOTS) add(Triple(-1, sendUnit(slot), m.mountedSends[slot]))
            for (slot in 0 until MASTER_INSERT_SLOTS) add(Triple(-1, masterInsertUnit(slot), m.mountedMasterInserts[slot]))
            for (g in 0 until MAX_GROUPS) for (slot in 0 until GROUP_INSERT_SLOTS) add(Triple(-1, groupInsertUnit(g, slot), m.mountedGroupInserts[g][slot]))
            if (m.deck == 0) for (slot in 0 until INPUT_SLOTS) add(Triple(-1, inputUnit(slot), m.mountedInput[slot]))
        }
        for ((rack, unit, mountedType) in slots) {
            val key = effectFormulaKey(rack, unit)
            val wanted = if (mountedType == "Formula") song.slotOf(rack, unit)?.settings?.get("formula").orEmpty() else null
            if (wanted == null) {
                m.loadedEffectFormulas.remove(key)
                if (m.shown) effectFormulaErrors.remove(key)
                continue
            }
            if (m.loadedEffectFormulas[key] == wanted) continue
            m.loadedEffectFormulas[key] = wanted
            load(m) {
                val error = NativeEngine.loadEffectFormula(m.base + maxOf(rack, 0), unit, wanted)
                if (m.shown) effectFormulaErrors[key] = error
                if (error.isNotEmpty()) Log.w(TAG, "formula effect $key: $error")
            }
        }
    }

    /** The effect slots of every kind, as (rack or -1, unit, the type mounted there). */
    private fun effectSlots(m: Memory): List<Triple<Int, String, String?>> = buildList {
        for (rack in 0 until RACKS) for (slot in 0 until EFFECT_SLOTS) add(Triple(rack, effectUnit(slot), m.mountedEffects[rack][slot]))
        for (slot in 0 until SEND_SLOTS) add(Triple(-1, sendUnit(slot), m.mountedSends[slot]))
        for (slot in 0 until MASTER_INSERT_SLOTS) add(Triple(-1, masterInsertUnit(slot), m.mountedMasterInserts[slot]))
        for (g in 0 until MAX_GROUPS) for (slot in 0 until GROUP_INSERT_SLOTS) add(Triple(-1, groupInsertUnit(g, slot), m.mountedGroupInserts[g][slot]))
        if (m.deck == 0) for (slot in 0 until INPUT_SLOTS) add(Triple(-1, inputUnit(slot), m.mountedInput[slot]))
    }

    // Venue builds run here rather than on the map loader, since a knob
    // turning waits a moment before each one.
    private val impulseLoader = com.rm.acidulous.util.SerialWorker("Acidulous.Impulses")
    /** The newest build asked for, by slot key, so older ones still queued are skipped. */
    private val impulseAsked = HashMap<String, Int>()
    /** Venue slots built before the engine was forgotten, so the host may still hold their files. */
    private val orphanImpulses = HashSet<String>()

    /** How long a shape knob has to rest before the impulse is built again. */
    private const val IMPULSE_SETTLE_MS = 150L

    /**
     * Venue's impulses, in every slot an effect can go in. Read and built on
     * a worker and handed to the effect, like Cumulus's clouds: the slot's
     * length, decay and stretch shape the impulse before it's built, so a
     * change to them builds it again, once they've rested [IMPULSE_SETTLE_MS].
     * A new impulse is built at once.
     */
    fun ensureImpulses(song: Song, m: Memory = live) {
        val shape = VenueRooms.SHAPE.toList()
        val table by lazy { effectTable(VenueRooms.TYPE) }
        for ((rack, unit, mountedType) in effectSlots(m)) {
            val key = slotKey(m, rack, unit)
            val slot = if (mountedType == VenueRooms.TYPE) song.slotOf(rack, unit) else null
            if (slot == null || slot.type != VenueRooms.TYPE) {
                val had = m.loadedImpulses.remove(key) != null
                val orphan = m.live && com.rm.acidulous.util.locked(orphanImpulses) { orphanImpulses.remove(key) }
                if (had || orphan) {
                    // Lets the host drop the decoded file, and skips any build still queued.
                    val ask = com.rm.acidulous.util.locked(impulseAsked) {
                        ((impulseAsked[key] ?: 0) + 1).also { if (m.live) impulseAsked[key] = it }
                    }
                    val drop: suspend () -> Unit = drop@{
                        if (m.live && com.rm.acidulous.util.locked(impulseAsked) { impulseAsked[key] } != ask) return@drop
                        NativeEngine.loadImpulse(m.base + maxOf(rack, 0), unit, "", 1f, 1f, 1f)
                    }
                    if (m.live) impulseLoader.execute(drop) else com.rm.acidulous.util.runNow(drop)
                }
                continue
            }
            val impulse = VenueRooms.impulseOf(slot)
            val values = FloatArray(shape.size) { i ->
                slot.params[shape[i]] ?: table.firstOrNull { it.name == shape[i] }?.defaultNormalized ?: 1f
            }
            val wanted = impulse + "|" + values.joinToString(",") { "%.4f".format(it) }
            val before = m.loadedImpulses[key]
            if (before == wanted) continue
            m.loadedImpulses[key] = wanted
            // Only the shape moved: wait for the knob to rest.
            val settle = m.live && before != null && before.substringBefore('|') == impulse
            val ask = com.rm.acidulous.util.locked(impulseAsked) {
                ((impulseAsked[key] ?: 0) + 1).also { if (m.live) impulseAsked[key] = it }
            }
            fun stale() = m.live && com.rm.acidulous.util.locked(impulseAsked) { impulseAsked[key] } != ask
            val task: suspend () -> Unit = task@{
                if (stale()) return@task
                if (settle) {
                    kotlinx.coroutines.delay(IMPULSE_SETTLE_MS)
                    if (stale()) return@task
                }
                val path = impulsePath(impulse)
                if (path == null) {
                    problem(Res.string.sync_impulse_missing, VenueRooms.displayName(impulse))
                    return@task
                }
                val error = NativeEngine.loadImpulse(m.base + maxOf(rack, 0), unit, path, values[0], values[1], values[2])
                if (error.isNotEmpty()) problem(Res.string.sync_file_failed, shortName(impulse), error)
                else Log.i(TAG, "venue $key: ${impulse.ifEmpty { "(none)" }} built")
            }
            if (m.live) impulseLoader.execute(task) else com.rm.acidulous.util.runNow(task)
        }
    }

    /**
     * Where the engine reads [impulse] from: one of your files under
     * [sampleRoot], or one of our rooms, copied out of the app's resources
     * into the cache the first time. "" for none, null if it isn't there.
     */
    private suspend fun impulsePath(impulse: String): String? {
        if (impulse.isEmpty()) return ""
        val asset = VenueRooms.factoryAsset(impulse)
        if (asset != null) {
            val file = com.rm.acidulous.io.File(com.rm.acidulous.io.File(EngineAssets.cacheRoot(), "rooms").apply { mkdirs() }, asset.substringAfterLast('/'))
            if (!file.isFile) {
                val bytes = runCatching { Res.readBytes(asset) }.getOrNull() ?: return null
                file.writeBytesSafely(bytes)
            }
            return file.absolutePath
        }
        if (impulse.startsWith(VenueRooms.FACTORY)) return null
        val root = sampleRoot ?: return null
        val file = com.rm.acidulous.io.File(root, impulse)
        return if (file.isFile) file.absolutePath else null
    }

    /**
     * Formulate's expression and step tables. Text, like Nexus patches and
     * Mosaic zones: parsed on a worker and handed over as one object.
     */
    fun ensureFormulas(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val settings = track?.machine?.settings
            val wanted = if (track?.machine?.type != "Formulate" || m.mounted[rack] != "Formulate") {
                null
            } else {
                listOf("formula", "arp", "duty", "vol").joinToString("\u0001") { settings?.get(it).orEmpty() }
            }
            if (m.loadedFormulas[rack] == wanted) continue
            m.loadedFormulas[rack] = wanted
            if (wanted == null) { if (m.shown) formulaErrors.remove(rack); continue }
            val parts = wanted.split("\u0001")
            load(m) {
                val error = NativeEngine.loadFormula(m.base + rack, parts[0], parts[1], parts[2], parts[3])
                if (m.shown) formulaErrors[rack] = error
                if (error.isNotEmpty()) Log.w(TAG, "formulate rack $rack: $error")
            }
        }
    }

    /**
     * A machine's single take: a WAV decoded with its transients found and
     * m.mounted as one object. Pollen granulates it and Dice cuts it up.
     * Pollen's live buffer is the machine's own and needs nothing from here.
     */
    fun ensureTakes(song: Song, m: Memory = live) {
        val root = sampleRoot ?: return
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val wanted = when {
                track == null || !MachineUi.acceptsOneSample(track.machine.type) -> null
                m.mounted[rack] != track.machine.type -> null // wait for the machine
                else -> track.machine.settings["sample"].orEmpty()
            }
            if (m.loadedTakes[rack] == wanted) continue
            m.loadedTakes[rack] = wanted
            if (wanted == null) continue
            // Molt needs something different from the same file (glottal
            // pulses rather than transients), and Abacus its spectra, so each
            // gets its own decode. All run on a worker.
            val type = track?.machine?.type
            load(m) {
                val path = when {
                    wanted.isEmpty() -> ""
                    type == BorrowFiles.TYPE && wanted.startsWith(BorrowFiles.FACTORY) -> borrowAssetPath(wanted)
                    else -> com.rm.acidulous.io.File(root, wanted).absolutePath
                }
                if (path == null) {
                    problem(Res.string.sync_borrow_missing, BorrowFiles.displayName(wanted))
                    return@load
                }
                val error = when (type) {
                    "Molt" -> NativeEngine.loadUtterance(m.base + rack, path)
                    BorrowFiles.TYPE -> NativeEngine.loadBorrowFile(m.base + rack, path)
                    else -> NativeEngine.loadTake(m.base + rack, path)
                }
                // Reported and not retried: a file that won't decode won't
                // decode the second time either. `m.loadedTakes` is already set,
                // so changing the setting is what tries again.
                if (error.isNotEmpty()) problem(Res.string.sync_file_failed, shortName(wanted), error)
            }
        }
    }

    /** One of Abacus's own files, copied out of the app's resources into the cache the first time; null if it isn't one. */
    private suspend fun borrowAssetPath(setting: String): String? {
        val asset = BorrowFiles.factoryAsset(setting) ?: return null
        val file = com.rm.acidulous.io.File(com.rm.acidulous.io.File(EngineAssets.cacheRoot(), "borrow").apply { mkdirs() }, asset.substringAfterLast('/'))
        if (!file.isFile) {
            val bytes = runCatching { Res.readBytes(asset) }.getOrNull() ?: return null
            file.writeBytesSafely(bytes)
        }
        return file.absolutePath
    }

    /**
     * A Diction's recorded voice: its vowels analysed on a worker and m.mounted,
     * or the built-in voice when none is chosen. Keyed by what's sent, so a
     * vowel sung again is sent again.
     */
    fun ensureVoices(song: Song, m: Memory = live) {
        val root = sampleRoot ?: return
        val saves = com.rm.acidulous.model.voice.VoiceBank.saves
        for (at in 0 until RACKS * 2) {
            val rack = at / 2
            val slot = at % 2
            val key = if (slot == 0) com.rm.acidulous.model.voice.VoiceBank.SETTING else com.rm.acidulous.model.voice.VoiceBank.SETTING_MORPH
            val track = song.tracks.getOrNull(rack)
            val setting = track?.machine?.settings?.get(key).orEmpty()
            // Morphing, both voices need their throats as line spectral
            // frequencies, which take a quarter of loading one; asked for so,
            // the voice sung in is loaded again once one to morph to is chosen.
            val morphing = track?.machine?.settings?.get(com.rm.acidulous.model.voice.VoiceBank.SETTING_MORPH).orEmpty().isNotEmpty()
            val wanted = when {
                track == null || track.machine.type != "Diction" -> null
                m.mounted[rack] != "Diction" -> null // wait for the machine
                setting.isEmpty() -> ""
                else -> (m.voiceSpecs[setting]?.takeIf { it.first == saves }?.second
                    ?: com.rm.acidulous.model.voice.VoiceBank.engineSpec(root, setting)
                        .also { m.voiceSpecs[setting] = saves to it }) + if (slot == 1 || morphing) "\nLSF" else ""
            }
            if (m.loadedVoices[at] == wanted) continue
            m.loadedVoices[at] = wanted
            if (wanted == null) continue
            load(m) {
                val error = NativeEngine.loadVoice(m.base + rack, slot, wanted)
                if (error.isNotEmpty()) problem(Res.string.sync_file_failed, shortName(setting.substringBeforeLast('/')), error)
            }
        }
    }

    /** A voice was sung into: a Diction singing it hears the new take. */
    fun voicesChanged() {
        synced?.let { ensureVoices(it) }
        syncedQueued?.let { ensureVoices(it, queuedLive) }
    }

    /** The song as last synced, for [play] to reset automated values from. */
    private var synced: Song? = null
    /** The same for the queued deck. */
    private var syncedQueued: Song? = null

    /**
     * Play, with every automated parameter reset to the song's value first.
     *
     * A lane leaves its parameter where it finished, and a scene without a
     * lane for it carries on from there, so the second time through the
     * start of the song would sound different. Resetting here matches what
     * an export does (see [pushForRender]). The knob moving back is notice
     * enough, and `PanelKnob` marks the knobs a lane moves.
     *
     * Not in the launcher, where a clip launched mid-set carries on from
     * where the last one left things.
     */
    fun play(sceneIdx: Int = -1, launcher: Boolean = false) {
        if (!launcher) synced?.let { resetAutomated(it) }
        NativeEngine.transportPlay(sceneIdx)
    }

    /** Reset every parameter a lane moves to the song's value or its default. */
    fun resetAutomated(song: Song) {
        song.tracks.forEachIndexed { rack, track ->
            if (rack >= RACKS) return@forEachIndexed
            val lanes = track.clips.values.flatMap { it.automation.keys }.toSet()
            if (lanes.isEmpty()) return@forEachIndexed
            var channel = false
            for (key in lanes) {
                val unit = laneUnit(key)
                if (unit == "channel") { channel = true; continue }
                val value = documentValue(track, key)
                if (value != null) NativeEngine.setParam(rack, unit, laneParam(key), value, record = false)
            }
            if (channel) pushChannel(rack, track, song.swingOf(track))
        }
    }

    /**
     * The song's value for the parameter a lane key names: the knob, or the
     * default if the song never set it. Null for ones the song doesn't
     * control: the channel is pushed as a whole, held effects are released by
     * stop, and the wheel and pressure come from the controller.
     */
    fun documentValue(track: Track, key: String): Float? {
        val unit = laneUnit(key)
        val name = laneParam(key)
        val fxSlot = effectSlotOf(unit)
        val modSlot = modifierSlotOf(unit)
        return when {
            unit == "machine" -> track.machine.params[name]
                ?: machineTable(track.machine.type).firstOrNull { it.name == name }?.defaultNormalized
            fxSlot != null -> track.effectAt(fxSlot).takeIf { !it.isEmpty }?.let { fx ->
                if (name == "bypass") EngineParams.bool01(fx.bypass)
                else fx.params[name] ?: effectTable(fx.type).firstOrNull { it.name == name }?.defaultNormalized
                    ?: effectTable(com.rm.acidulous.model.InsertMod.TYPE).firstOrNull { it.name == name }?.defaultNormalized
            }
            modSlot != null -> track.modifierAt(modSlot).takeIf { !it.isEmpty }?.let { mod ->
                if (name == "bypass") EngineParams.bool01(mod.bypass)
                else mod.params[name] ?: modifierTable(mod.type).firstOrNull { it.name == name }?.defaultNormalized
            }
            // A pedal's song value is up. Play starts with it up and its lane
            // puts it down where it says.
            com.rm.acidulous.model.isPedalLane(key) -> 0f
            else -> null
        }
    }

    /**
     * Step locks go back to the knob between steps, and the knob is read when
     * the clip is sent, so if a locked knob moves the clip is different to
     * the engine even though its rev hasn't changed. This folds the knobs'
     * values into the rev the engine caches on. Returns the rev unchanged for
     * a clip with no locks.
     */
    private fun lockedRev(track: Track, clip: Clip): Long {
        var h = 0L
        for ((key, lane) in clip.automation) {
            if (!Locks.isLocks(lane)) continue
            val base = documentValue(track, key) ?: continue
            h = h * 31 + key.hashCode() * 17L + base.toBits()
        }
        return if (h == 0L) clip.rev else clip.rev xor (h shl 24) xor Long.MIN_VALUE
    }

    /** Everything the engine needs after any edit: machines, effects, modifiers, then the snapshot. */
    fun sync(song: Song): Boolean {
        val was = synced
        synced = song
        ensureAll(song, live, frozen = true)
        was?.let { pushDropped(it, song, base = 0) }
        return push(song)
    }

    /** [sync] for a song on [deck]. Deck 0 is the same as [sync]. */
    fun syncDeck(song: Song, deck: Int): Boolean {
        if (deck == 0) return sync(song)
        val was = syncedQueued
        syncedQueued = song
        ensureAll(song, memoryOf(deck), frozen = true)
        was?.let { pushDropped(it, song, base = deck * RACKS) }
        return push(song, deck)
    }

    /**
     * Parameters the last push named and [now] doesn't go back to their
     * defaults, see [com.rm.acidulous.model.droppedParams]. After the mounts,
     * so a unit whose type changed has been replaced and isn't touched.
     */
    private fun pushDropped(was: Song, now: Song, base: Int) {
        for (d in com.rm.acidulous.model.droppedParams(was, now, RACKS)) {
            // The input chain is the set's and follows the open song only.
            if (base != 0 && d.track < 0 && d.unit.startsWith("input")) continue
            val table = when (d.kind) {
                com.rm.acidulous.model.UnitKind.Machine -> machineTable(d.type)
                com.rm.acidulous.model.UnitKind.Modifier -> modifierTable(d.type)
                com.rm.acidulous.model.UnitKind.Effect -> effectTable(d.type) + effectTable(com.rm.acidulous.model.InsertMod.TYPE)
            }
            val p = table.firstOrNull { it.name == d.name } ?: continue
            NativeEngine.setParam(base + d.track.coerceAtLeast(0), d.unit, d.name, p.defaultNormalized, record = false)
        }
    }

    /**
     * The queued song is now the open one: the two decks' memories change
     * places, along with NativeEngine.playingDeck, which the caller moves at
     * the same time. Main thread.
     */
    fun swapDecks() {
        deckTranspose.reverse()
        deckPerform.reverse()
        val was = live
        live = queuedLive
        queuedLive = was
        live.deck = 0
        queuedLive.deck = 1
        // The input chain is the set's, and stays as it was.
        was.mountedInput.copyInto(live.mountedInput)
        was.mountedInput.fill(null)
        val song = synced
        synced = syncedQueued
        syncedQueued = song
        formulaErrors.clear()
        effectFormulaErrors.clear()
        mapStatus = ""
    }

    /**
     * A set's transpose per deck (0 the open song's, 1 the queued one's),
     * added to each pitched track's own as the channel is pushed. Not part
     * of the song. Main thread.
     */
    private val deckTranspose = IntArray(2)

    /** [deck]'s songs play moved by [semitones] from the next push. */
    fun setDeckTranspose(deck: Int, semitones: Int) {
        if (deck in deckTranspose.indices) deckTranspose[deck] = semitones
    }

    /**
     * Where each deck's perform effects run while two songs are loaded (0 the
     * open song's, 1 the queued one's): 0 the song's whole mix, 1-4 a group,
     * -1 as the song says. Set state, never part of the song. Main thread.
     */
    private val deckPerform = intArrayOf(-1, -1)

    /** [deck]'s perform effects run on [target], pushed now and kept for each push of its song. */
    fun setDeckPerformTarget(deck: Int, target: Int) {
        if (deck !in deckPerform.indices) return
        deckPerform[deck] = target
        val song = if (deck == 0) synced else syncedQueued
        pushPerformTarget(song?.master ?: Master(), deck * RACKS)
    }

    /** Stops [deck] and takes everything off it, so it renders nothing once its tails end. */
    fun clearDeck(deck: Int) {
        if (deck == 0) return
        deckTranspose[deck] = 0
        NativeEngine.deckStop(deck)
        syncDeck(Song(name = ""), deck)
        syncedQueued = null
    }

    /** Sets every parameter the song on [deck] doesn't name to its default, as [pushUnnamedDefaults]. */
    fun pushUnnamedDefaults(song: Song, deck: Int) = unnamedDefaults(song, deck * RACKS)

    /**
     * What [sync] would send a fresh engine, against [m] (a [scratch]
     * memory), for recording a song's engine lines dry. Frozen clips are
     * mounted one by one ([mountFrozenLines]) if [frozenAudio], and their
     * notes are sent either way, so a host can play the audio or the notes.
     */
    fun syncFresh(song: Song, m: Memory, frozenAudio: Boolean = false): Boolean {
        ensureAll(song, m, frozen = false)
        if (frozenAudio) mountFrozenLines(song, m)
        return push(song)
    }

    /**
     * One MountFrozen per frozen clip that plays as audio (Freeze.current),
     * for engine lines. Only for recording dry: it adds to a rack's set
     * instead of replacing it the way [ensureFrozen] does.
     */
    private fun mountFrozenLines(song: Song, m: Memory) {
        val root = freezeRoot ?: return
        for ((target, f) in com.rm.acidulous.model.Freeze.current(song)) {
            if (target.track >= RACKS) continue
            val file = com.rm.acidulous.io.File(root, f.file)
            if (!file.isFile) continue
            val scene = song.scenes.first { it.id == target.sceneId }
            load(m) {
                val error = NativeEngine.mountFrozen(target.track, scene.engineId, file.absolutePath, f.bpm, f.ticks, f.frames, f.tail, f.peak)
                if (error.isNotEmpty()) Log.w(TAG, "frozen clip for rack ${target.track}: $error")
            }
        }
    }

    private fun ensureAll(song: Song, m: Memory, frozen: Boolean) {
        ensureMachines(song, m)
        ensureSamples(song, m)
        ensureEffects(song, m)
        ensureSends(song, m)
        ensureGroups(song, m)
        ensureInputFx(song, m)
        ensureModifiers(song, m)
        ensureSampleMaps(song, m)
        ensureNexusPatches(song, m)
        ensureClouds(song, m)
        ensureFormulas(song, m)
        ensureEffectFormulas(song, m)
        ensureImpulses(song, m)
        ensureTakes(song, m)
        ensureVoices(song, m)
        ensureReels(song, m)
        if (frozen) ensureFrozen(song, m)
        ensureTunings(song, m)
        ensureMacroNames(song, m)
    }

    /** The macro names of every machine with macros, sent when they change. A rack with none (or no longer one of them) sends "", which clears. */
    private fun ensureMacroNames(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val machine = song.tracks.getOrNull(rack)?.machine
            val names = if (machine == null || machine.type !in com.rm.acidulous.model.MACRO_MACHINES) ""
            else (1..8).joinToString("\n") { machine.settings["macro$it"].orEmpty() }.takeIf { it.isNotBlank() }.orEmpty()
            if (m.pushedMacros[rack] == names) continue
            m.pushedMacros[rack] = names
            NativeEngine.setMacroNames(m.base + rack, names)
        }
    }


    /**
     * Every melodic track's tuning (its own or the song's), from the song's
     * key. Drums and tape stay in equal temperament: a drum note picks a
     * sound, and a tape's pitch is the recording's.
     */
    private fun ensureTunings(song: Song, m: Memory = live) {
        val root = song.key?.root ?: 0
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val tuning = if (track == null || !MachineUi.takesTuning(track.machine.type)) null
            else (track.tuning ?: song.tuning)?.takeIf { !it.isEqual }
            val key = tuning?.let { "${it.name}|${it.cents.hashCode()}|$root" } ?: "equal"
            if (m.pushedTuning[rack] == key) continue
            m.pushedTuning[rack] = key
            NativeEngine.setTuning(m.base + rack, tuning?.let { com.rm.acidulous.model.Tunings.ratios(it, root) })
        }
        // Rack -1 is the song's tuning, for the inserts that aren't on a track.
        val songTuning = song.tuning?.takeIf { !it.isEqual }
        val songKey = songTuning?.let { "${it.name}|${it.cents.hashCode()}|$root" } ?: "equal"
        if (m.pushedSongTuning != songKey) {
            m.pushedSongTuning = songKey
            val ratios = songTuning?.let { com.rm.acidulous.model.Tunings.ratios(it, root) }
            if (m.deck == 0) NativeEngine.setTuning(-1, ratios) else NativeEngine.deckSetSongTuning(m.deck, ratios)
        }
    }

    /** Builds and commits [deck]'s snapshot, then sends its mixer and parameters. The tempo and input are deck 0's. */
    fun push(song: Song, deck: Int = 0): Boolean {
        val base = deck * RACKS
        val handle = NativeEngine.snapshotBegin()
        if (handle == 0L) return false

        for (scene in song.scenes) {
            val ok = NativeEngine.snapshotAddScene(
                handle,
                sceneId = scene.engineId,
                ticksPerBar = song.signatureOf(scene).ticksPerBar,
                repeat = scene.repeat,
                bpmOverride = scene.tempo?.bpm ?: 0f,
                smooth = scene.tempo?.smooth ?: false,
                fadeIn = scene.fadeIn,
                fadeOut = scene.fadeOut,
                rampToBpm = scene.ramp?.toBpm ?: 0f,
                rampBars = scene.ramp?.bars ?: 0,
            )
            if (!ok) {
                NativeEngine.snapshotAbandon(handle)
                return false
            }
        }

        var cached = 0
        var marshalled = 0
        song.tracks.forEachIndexed { rack, track ->
            if (rack >= RACKS) return@forEachIndexed
            // The pedals this track uses anywhere. A clip that doesn't use
            // one gets a lane holding it up from its first tick, or a pedal
            // left down by the last clip would stay down.
            val pedals = track.clips.values.flatMap { it.automation.keys }.filter { isPedalLane(it) }.toSet()
            song.scenes.forEachIndexed forEachIndexedInner@{ sceneIdx, scene ->
                val clip = track.clips[scene.id] ?: return@forEachIndexedInner
                val implicit = pedals - clip.automation.keys
                // Unchanged since the last push? Then it's one lookup, not a marshal.
                // A singer's words depend on the accent and on whether the
                // dictionary has loaded yet, not only on the clip.
                val sings = MachineUi.sendsWords(track) && clip.notes.any { it.lyric.isNotBlank() }
                val accent = Accent.of(MachineUi.wordsAccent(track.machine.type, track.machine.params))
                val rev = lockedRev(track, clip).let { r ->
                    if (implicit.isEmpty()) r else r xor (implicit.sorted().hashCode().toLong() shl 20) xor 0x5a5a
                }.let { r ->
                    if (!sings) r else r xor ((accent.ordinal + 1L) shl 40) xor (if (Lexicon.dictionary != null) 1L shl 44 else 0L)
                }
                if (NativeEngine.snapshotSetClipCached(handle, rack, sceneIdx, rev)) {
                    cached++
                    return@forEachIndexedInner
                }
                marshalled++
                val flat = IntArray(clip.notes.size * 6)
                // The curves of every note end to end, with each note saying
                // how many are its own. One array instead of a call per curve,
                // which for expressive chords would be hundreds of JNI calls.
                val expr = ArrayList<Float>()
                clip.notes.forEachIndexed { i, n ->
                    // The nudge is applied here and nowhere else, so
                    // micro-timing needs no extra engine property. The host
                    // re-sorts by tick afterwards, keeping notes sorted. A note
                    // nudged before the start of the clip lands on the downbeat
                    // rather than wrapping (the host's clamp decides that).
                    flat[i * 6] = n.tick + n.nudge
                    flat[i * 6 + 1] = n.length
                    flat[i * 6 + 2] = n.pitch
                    flat[i * 6 + 3] = n.velocity
                    flat[i * 6 + 5] = n.trigWord
                    var count = 0
                    if (n.hasExpression) {
                        n.curves.forEachIndexed { kind, curve ->
                            curve?.points?.forEach { p ->
                                expr.add(kind.toFloat()); expr.add(p.tick.toFloat()); expr.add(p.value)
                                count++
                            }
                        }
                    }
                    flat[i * 6 + 4] = count
                }
                NativeEngine.snapshotSetClip(
                    handle, rack, sceneIdx, rev, clip.bars,
                    // Bit 0 is the play mode, bit 1 is whether the dice roll
                    // freely. One word rather than a tenth argument for a bool.
                    playMode = (if (clip.playMode == PlayMode.OneShot) 1 else 0) or
                        (if (clip.freeRoll) 2 else 0),
                    mute = clip.mute,
                    seed = clip.seed,
                    notes = flat,
                    expr = if (expr.isEmpty()) EMPTY_FLOATS else expr.toFloatArray(),
                    lyrics = if (sings) Lyrics.forNotes(clip.notes, accent, Lexicon.dictionary)?.joinToString("|") else null,
                )
                for ((key, stored) in clip.automation) {
                    // Step locks say "back to the knob" between steps, so tell
                    // the engine where the knob is.
                    val lane = if (Locks.isLocks(stored)) {
                        Locks.resolve(stored, documentValue(track, key) ?: continue)
                    } else {
                        stored
                    }
                    val pts = FloatArray(lane.points.size * 2)
                    lane.points.forEachIndexed { i, p -> pts[i * 2] = p.tick.toFloat(); pts[i * 2 + 1] = p.value }
                    // The type the lane's parameter belongs to: the machine's, or the effect's in that slot.
                    val unit = laneUnit(key)
                    val ownerType = effectSlotOf(unit)?.let { track.effectAt(it).type }
                        ?: modifierSlotOf(unit)?.let { track.modifierAt(it).type }
                        ?: track.machine.type
                    NativeEngine.snapshotSetLane(handle, rack, sceneIdx, ownerType, unit, laneParam(key), lane.linear, pts)
                }
                for (key in implicit) {
                    NativeEngine.snapshotSetLane(
                        handle, rack, sceneIdx, track.machine.type, laneUnit(key), laneParam(key), false, floatArrayOf(0f, 0f),
                    )
                }
            }
        }

        // The swing unit is the song's. The amount is per track and goes with
        // the channel, resolved here so the engine never sees "follow the song".
        // The clock is the set's: a queued song follows the playing one's tempo.
        if (deck == 0) {
            NativeEngine.tempo = song.tempo
            NativeEngine.setSwingUnit(song.swingUnit)
            NativeEngine.setLoopSong(song.loopSong && !endsOverride)
        } else {
            NativeEngine.deckSetTempo(deck, song.tempo)
            NativeEngine.deckSetSwingUnit(deck, song.swingUnit)
            NativeEngine.deckSetLoopSong(deck, song.loopSong)
        }
        Log.d(TAG, "push deck $deck: ${song.scenes.size} scenes, $cached clips cached, $marshalled marshalled")
        // Consumes the handle either way.
        val ok = if (deck == 0) NativeEngine.snapshotCommit(handle) else NativeEngine.snapshotCommitDeck(handle, deck)
        song.tracks.forEachIndexed { rack, track ->
            if (rack < RACKS) {
                pushChannel(base + rack, track, song.swingOf(track))
                pushMachineParams(base + rack, track.machine.params)
                for (slot in 0 until EFFECT_SLOTS) pushSlot(base + rack, effectUnit(slot), track.effectAt(slot))
                for (slot in 0 until MODIFIER_SLOTS) pushSlot(base + rack, modifierUnit(slot), track.modifierAt(slot))
            }
        }
        pushMaster(song.master, base)
        pushSends(song.master, base)
        if (deck == 0) pushInputFx(song)
        return ok
    }

    /** Each unit type's parameter table, fetched once. */
    private val tables = HashMap<String, List<ParamInfo>>()
    private fun machineTable(type: String) = tables.getOrPut("machine:$type") { NativeEngine.machineParamInfo(type) }
    private fun effectTable(type: String) = tables.getOrPut("effect:$type") { NativeEngine.effectParamInfo(type) }
    private fun modifierTable(type: String) = tables.getOrPut("mod:$type") { NativeEngine.inputModParamInfo(type) }

    /**
     * Sets every parameter a song's units have but the song doesn't name to
     * its default.
     *
     * A patch only names what it changes (Rimshot names 11 of Genesis's 49
     * parameters). A rack that keeps the same machine type keeps its instance,
     * so without this the unnamed parameters would keep the previous song's
     * values, and a song and its export would sound different depending on
     * what was open before.
     *
     * Main thread only, like every other parameter push. A burst bigger than
     * the engine's queue waits in the host and lands in order (EngineHost's
     * ParamBacklog), so nothing here pauses.
     */
    fun pushUnnamedDefaults(song: Song) = unnamedDefaults(song, base = 0)

    private fun unnamedDefaults(song: Song, base: Int) {
        fun send(rack: Int, unit: String, name: String, v: Float) {
            NativeEngine.setParam(base + rack, unit, name, v, record = false)
        }
        song.tracks.forEachIndexed { rack, track ->
            if (rack >= RACKS || track.machine.type.isEmpty()) return@forEachIndexed
            for (p in machineTable(track.machine.type)) {
                if (p.name !in track.machine.params) send(rack, "machine", p.name, p.defaultNormalized)
            }
            for (slot in 0 until EFFECT_SLOTS) {
                val fx = track.effectAt(slot)
                if (fx.isEmpty) continue
                for (p in effectTable(fx.type)) if (p.name !in fx.params) send(rack, effectUnit(slot), p.name, p.defaultNormalized)
                modDefaults(rack, effectUnit(slot), fx.params, base, ::send)
            }
            for (slot in 0 until MODIFIER_SLOTS) {
                val mod = track.modifierAt(slot)
                if (mod.isEmpty) continue
                for (p in modifierTable(mod.type)) if (p.name !in mod.params) send(rack, modifierUnit(slot), p.name, p.defaultNormalized)
            }
        }
        val slots = song.master.sends.withIndex().map { sendUnit(it.index) to it.value } +
            song.master.inserts.withIndex().map { masterInsertUnit(it.index) to it.value } +
            song.master.groups.withIndex().flatMap { (g, group) ->
                group.inserts.withIndex().map { groupInsertUnit(g, it.index) to it.value }
            } +
            (if (base == 0) (0 until INPUT_SLOTS).map { inputUnit(it) to song.inputAt(it) } else emptyList())
        for ((unit, slot) in slots) {
            if (slot.isEmpty) continue
            for (p in effectTable(slot.type)) if (p.name !in slot.params) send(0, unit, p.name, p.defaultNormalized)
            modDefaults(0, unit, slot.params, base, ::send)
        }
    }

    /**
     * A slot's mod settings the song doesn't name, back to their defaults, but
     * only where the engine's differ: an effect kept from the last song keeps
     * its mod, and sending all 27 for every slot would be a lot of messages. Within
     * a hair, since a default read back through the curve can differ in the
     * last bit.
     */
    private fun modDefaults(rack: Int, unit: String, params: Map<String, Float>, base: Int, send: (Int, String, String, Float) -> Unit) {
        for (p in effectTable(com.rm.acidulous.model.InsertMod.TYPE)) {
            if (p.name in params) continue
            val now = NativeEngine.paramNormalized(base + rack, unit, p.name)
            if (kotlin.math.abs(now - p.defaultNormalized) > 1e-4f) send(rack, unit, p.name, p.defaultNormalized)
        }
    }

    /**
     * Resets every parameter to what the song says before a render.
     *
     * Automation lanes move parameters and leave them where they finished,
     * without the song knowing. So without this a render would start from
     * wherever the last playback left things, and two exports of the same
     * song could differ. Each render starts from the song: every named value,
     * and the default for everything else (see [pushUnnamedDefaults]).
     *
     * [base] is the song's first app rack: 0 the open song, 16 the queued one.
     * Main thread only, for the reason given there.
     */
    fun pushForRender(song: Song, base: Int = 0) {
        unnamedDefaults(song, base)
        song.tracks.forEachIndexed { track, t ->
            if (track >= RACKS) return@forEachIndexed
            val rack = base + track
            pushChannel(rack, t, song.swingOf(t))
            for ((name, v) in t.machine.params) NativeEngine.setParam(rack, "machine", name, v, record = false)
            for (slot in 0 until EFFECT_SLOTS) pushSlot(rack, effectUnit(slot), t.effectAt(slot))
            for (slot in 0 until MODIFIER_SLOTS) pushSlot(rack, modifierUnit(slot), t.modifierAt(slot))
        }
        pushMaster(song.master, base)
        pushSends(song.master, base)
        // The input is the set's, and follows the open song.
        if (base == 0) pushInputFx(song)
    }

    /** A full queue doesn't refuse a parameter (see [pushUnnamedDefaults]), so a refusal is a name the machine doesn't have. */
    fun pushMachineParams(rack: Int, params: Map<String, Float>) {
        var rejected = 0
        for ((name, v) in params) if (!NativeEngine.setParam(rack, "machine", name, v, record = false)) rejected++
        if (rejected > 0) Log.w(TAG, "rack $rack: $rejected of ${params.size} machine parameters have no such name")
    }

    fun pushSlot(rack: Int, unit: String, slot: com.rm.acidulous.model.UnitSlot) {
        if (slot.isEmpty) return
        for ((name, v) in slot.params) NativeEngine.setParam(rack, unit, name, v, record = false)
        NativeEngine.setParam(rack, unit, "bypass", EngineParams.bool01(slot.bypass), record = false)
    }

    // --- Mixer parameters: cheap enough to send in full on every push --------------

    /** The channel, and what the track itself does to its notes on the way to the machine. */
    fun pushChannel(rack: Int, track: com.rm.acidulous.model.Track, swing: Float) {
        pushChannel(rack, track.mixer, swing)
        val set = deckTranspose.getOrElse(rack / RACKS) { 0 }
        val pitched = MachineUi.takesTranspose(track.machine.type)
        val shift = if (pitched) (track.transpose + set).coerceIn(-48, 48) else 0
        NativeEngine.setParam(rack, "channel", "transpose", (shift + 48) / 96f, record = false)
        // Frozen audio has the track's own transpose in it, so only the set's moves it.
        NativeEngine.setParam(rack, "channel", "frozenshift", ((if (pitched) set.coerceIn(-48, 48) else 0) + 48) / 96f, record = false)
        NativeEngine.setParam(rack, "channel", "velocity", (track.velocity ?: 0).coerceIn(0, 127) / 127f, record = false)
    }

    fun pushChannel(rack: Int, m: Mixer, swing: Float = SWING_STRAIGHT) {
        NativeEngine.setParam(rack, "channel", "gain", EngineParams.volume01(m.volume), record = false)
        NativeEngine.setParam(rack, "channel", "pan", EngineParams.pan01(m.pan), record = false)
        NativeEngine.setParam(rack, "channel", "mute", EngineParams.bool01(m.mute), record = false)
        NativeEngine.setParam(rack, "channel", "midimode", m.midiMode / 2f, record = false)
        NativeEngine.setParam(rack, "channel", "midichannel", m.midiChannel / 15f, record = false)
        NativeEngine.setParam(rack, "channel", "output", m.output / 16f, record = false)
        NativeEngine.setParam(rack, "channel", "solo", EngineParams.bool01(m.solo), record = false)
        NativeEngine.setParam(rack, "channel", "sendreverb", EngineParams.unit01(m.sendReverb), record = false)
        NativeEngine.setParam(rack, "channel", "senddelay", EngineParams.unit01(m.sendDelay), record = false)
        // 50..75 as 0..1, the range the engine's own table uses.
        NativeEngine.setParam(
            rack, "channel", "swing",
            ((swing - SWING_STRAIGHT) / (SWING_MAX - SWING_STRAIGHT)).coerceIn(0f, 1f), record = false,
        )
    }

    /** The master, groups and perform settings of the deck whose first rack is [base]. */
    fun pushMaster(m: Master, base: Int = 0) {
        NativeEngine.setParam(base, "master", "volume", EngineParams.volume01(m.volume), record = false)
        // Every group's fader, and unity for groups that don't exist.
        for (g in 0 until MAX_GROUPS) {
            val group = m.groups.getOrNull(g) ?: MixGroup()
            NativeEngine.setParam(base, "master", "g${g + 1}gain", EngineParams.volume01(group.volume), record = false)
            NativeEngine.setParam(base, "master", "g${g + 1}mute", EngineParams.bool01(group.mute), record = false)
            NativeEngine.setParam(base, "master", "g${g + 1}solo", EngineParams.bool01(group.solo), record = false)
            NativeEngine.setParam(base, "master", "g${g + 1}pan", EngineParams.pan01(group.pan), record = false)
        }
        NativeEngine.setParam(base, "master", "limiteron", EngineParams.bool01(m.limiter.on), record = false)
        NativeEngine.setParam(base, "master", "limiterdrive", EngineParams.unit01(m.limiter.drive), record = false)
        // The held performance effects' settings. Addressed to a rack like
        // everything on this unit, though they belong to the master.
        NativeEngine.setParam(base, "perform", "stoplen", m.perform.stopLen / (STOP_LENGTHS - 1f), record = false)
        NativeEngine.setParam(base, "perform", "throwtime", m.perform.throwTime / (THROW_TIMES.size - 1f), record = false)
        NativeEngine.setParam(base, "perform", "feedback", (m.perform.feedback / 0.9f).coerceIn(0f, 1f), record = false)
        NativeEngine.setParam(base, "perform", "riserlen", m.perform.riserLen / (RISER_LENGTHS - 1f), record = false)
        NativeEngine.setParam(base, "perform", "xmode", m.perform.xMode.toFloat(), record = false)
        NativeEngine.setParam(base, "perform", "ymode", m.perform.yMode.toFloat(), record = false)
        pushPerformTarget(m, base)
    }

    /** Where the perform effects run: the set's choice for this deck while there is one, else the song's. */
    private fun pushPerformTarget(m: Master, base: Int) {
        // A target past the existing groups means the whole mix. The engine
        // falls back too, but only for a group with nothing in it.
        val set = deckPerform.getOrElse(base / RACKS) { -1 }
        val wanted = if (set >= 0) set else m.perform.target
        val target = wanted.takeIf { it in 1..m.groups.size } ?: 0
        NativeEngine.setParam(base, "perform", "target", target / MAX_GROUPS.toFloat(), record = false)
    }

    /** The input effects' parameters. */
    fun pushInputFx(song: Song) {
        for (slot in 0 until INPUT_SLOTS) pushSlot(0, inputUnit(slot), song.inputAt(slot))
    }

    /**
     * The parameters of whatever is on each send and master insert.
     *
     * [ensureSends] has already m.mounted them by now, as for every other slot,
     * since an effect's parameter names can't be resolved until it's there.
     */
    fun pushSends(m: Master, base: Int = 0) {
        for (slot in 0 until SEND_SLOTS) pushSlot(base, sendUnit(slot), m.sendAt(slot))
        for (slot in 0 until MASTER_INSERT_SLOTS) pushSlot(base, masterInsertUnit(slot), m.insertAt(slot))
        for ((g, group) in m.groups.withIndex()) {
            for (slot in 0 until GROUP_INSERT_SLOTS) pushSlot(base, groupInsertUnit(g, slot), group.insertAt(slot))
        }
    }

    /** The metronome lives on the transport, not in the song. */
    fun setMetronome(on: Boolean, volume: Float = 0.5f, voice: Int = 0, division: Int = 1, whenOn: Int = 0) {
        NativeEngine.setParam(0, "master", "clickon", EngineParams.bool01(on), record = false)
        NativeEngine.setParam(0, "master", "clickvolume", EngineParams.unit01(volume), record = false)
        // Both are stepped, and the engine reads them as an index from the
        // normalised value: three voices and five divisions.
        NativeEngine.setParam(0, "master", "clickvoice", EngineParams.unit01(voice / 2f), record = false)
        NativeEngine.setParam(0, "master", "clickdiv", EngineParams.unit01(division / 4f), record = false)
        NativeEngine.setParam(0, "master", "clickwhen", EngineParams.unit01(whenOn / 2f), record = false)
    }

    /**
     * The click's settings, without changing whether it's on.
     *
     * A separate call because the settings and the on/off switch are in
     * different places, and a changed voice should apply straight away.
     */
    fun setClickSettings(voice: Int, division: Int, whenOn: Int, volume: Float) {
        NativeEngine.setParam(0, "master", "clickvoice", EngineParams.unit01(voice / 2f), record = false)
        NativeEngine.setParam(0, "master", "clickdiv", EngineParams.unit01(division / 4f), record = false)
        NativeEngine.setParam(0, "master", "clickwhen", EngineParams.unit01(whenOn / 2f), record = false)
        NativeEngine.setParam(0, "master", "clickvolume", EngineParams.unit01(volume), record = false)
    }

    /**
     * Nexus patches. Only rebuilt when the topology changes: dragging a node
     * around the canvas changes the saved patch several times a second, and
     * rebuilding the graph for that would cut off every delay tail in it.
     */
    fun ensureNexusPatches(song: Song, m: Memory = live) {
        for (rack in 0 until RACKS) {
            val track = song.tracks.getOrNull(rack)
            val wanted = when {
                track == null || track.machine.type != "Nexus" -> null
                m.mounted[rack] != "Nexus" -> null // wait for the machine
                else -> {
                    // An empty Nexus has nothing to build, and asking the
                    // engine to parse it would only log a useless warning.
                    val p = com.rm.acidulous.model.NexusPatch.decode(track.machine.settings["nexus"])
                    if (p.modules.isEmpty()) null else p.topology()
                }
            }
            if (m.loadedPatches[rack] == wanted) continue
            m.loadedPatches[rack] = wanted
            if (wanted == null) continue
            val spec = com.rm.acidulous.model.NexusPatch
                .decode(track!!.machine.settings["nexus"]).encode()
            load(m) {
                val error = NativeEngine.loadNexusPatch(m.base + rack, spec)
                if (m.shown) patchStatus = error
                if (m.shown) nexusWarnings[rack] = error
                if (error.isNotEmpty()) Log.w(TAG, "rack $rack patch: $error")
                // The machine hadn't arrived: try again on the next sync.
                if (error == "that rack is not a Nexus") m.loadedPatches[rack] = null
            }
        }
    }

    /**
     * The parameters that decide what's in the tables. Mirrors the block at
     * the top of Cumulus::P, so keep the two in step.
     */
    private val CLOUD_PARAMS = listOf(
        "partials", "tilt", "odd", "comb", "combperiod", "vowel", "vowelamount",
        "bandwidth", "bwscale", "stretch", "seed",
        "btilt", "bbandwidth", "bstretch", "bcomb", "bvowel", "bodd",
    )
}