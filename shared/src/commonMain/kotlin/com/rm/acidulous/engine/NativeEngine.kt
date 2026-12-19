package com.rm.acidulous.engine

import com.rm.acidulous.model.LoopShape

/**
 * The only way into the native audio engine.
 *
 * Nothing here blocks the caller: note and parameter calls go onto lock-free
 * queues the audio thread drains, and objects are built on the calling
 * thread before being handed over.
 */
object NativeEngine {

    fun start(): Boolean = EngineNative.nativeStart()

    fun stop() = EngineNative.nativeStop()

    val isRunning: Boolean get() = EngineNative.nativeIsRunning()

    /** Queues a machine of [typeName] to be mounted on [rackId]. Applied at a block boundary. */
    fun mountMachine(rackId: Int, typeName: String): Boolean = EngineNative.nativeMountMachine(rk(rackId), typeName)
    fun unmountMachine(rackId: Int) = EngineNative.nativeUnmountMachine(rk(rackId))
    /** Mounts an insert effect on one of a rack's four slots. An empty [typeName] clears it. */
    fun mountEffect(rackId: Int, slot: Int, typeName: String): Boolean = EngineNative.nativeMountEffect(rk(rackId), slot, typeName)

    /**
     * Put an effect on one of the two send buses, or empty it with "".
     *
     * No rack, because sends belong to the song. Their parameters use the
     * units `send1` and `send2`, the same way inserts use `effect1` to
     * `effect4`.
     */
    fun mountSend(slot: Int, typeName: String): Boolean =
        if (playingDeck == 0) EngineNative.nativeMountSend(slot, typeName) else deckMountSend(0, slot, typeName)
    fun mountMasterInsert(slot: Int, typeName: String): Boolean =
        if (playingDeck == 0) EngineNative.nativeMountMasterInsert(slot, typeName) else deckMountMasterInsert(0, slot, typeName)
    fun mountGroupInsert(group: Int, slot: Int, typeName: String): Boolean =
        if (playingDeck == 0) EngineNative.nativeMountGroupInsert(group, slot, typeName) else deckMountGroupInsert(0, group, slot, typeName)
    /** Group [group]'s peak since the last read. */
    fun groupPeak(group: Int): Float =
        if (playingDeck == 0) EngineNative.nativeGroupPeak(group) else EngineNative.nativeDeckGroupPeak(playingDeck, group)

    /**
     * An effect on the incoming audio, before anything hears it.
     *
     * Unlike a track insert, it runs before the capture sees the block, so
     * it's recorded into the take. Its parameters use the units `input1` and
     * `input2`, like sends use `send1` and `send2`.
     */
    fun mountInputEffect(slot: Int, typeName: String): Boolean =
        EngineNative.nativeMountInputEffect(slot, typeName)
    /**
     * Builds what machines need before they can be mounted (Trinity's
     * wavetables, ~0.1 s). Call once on a worker at startup. Blocks.
     */
    fun prewarm() = EngineNative.nativePrewarm()

    /** Mounts a modifier (Scale, Chord, Arp) before the machine. An empty [typeName] clears it. */
    fun mountInputMod(rackId: Int, slot: Int, typeName: String): Boolean = EngineNative.nativeMountInputMod(rk(rackId), slot, typeName)

    /**
     * The longest a sample may be, in seconds.
     *
     * Two limits because they cost differently. [PAD_SECONDS] is a pad's own
     * sample: one of thirteen, so 30 seconds each is already 150 MB for a
     * kit. [SLICE_SECONDS] is the one file a Forage slices. It's mounted once
     * and every pad reads part of it, so it can be a whole track: ten minutes
     * is 230 MB. Must match kMaxDecodeSeconds and kMaxSliceSeconds in
     * engine/format/Decoded.h.
     */
    const val PAD_SECONDS = 30
    const val SLICE_SECONDS = 600

    /** Decodes a WAV and mounts it on a pad. An empty path clears it. Returns an error message, or "" on success. */
    fun loadSample(rackId: Int, slot: Int, absolutePath: String, maxSeconds: Int = PAD_SECONDS): String =
        EngineNative.nativeLoadSample(rk(rackId), slot, absolutePath, maxSeconds)
    /**
     * Multisample maps for Mosaic. All three block while the instrument is
     * built and decoded, so call them from a worker.
     */
    suspend fun soundFontPresets(path: String): List<String> {
        val raw = EngineNative.nativeSoundFontPresets(path)
        if (raw.startsWith("!")) return emptyList()
        return raw.trim().lines().filter { it.isNotBlank() }
    }
    suspend fun soundFontError(path: String): String = EngineNative.nativeSoundFontPresets(path).let { if (it.startsWith("!")) it.drop(1) else "" }
    suspend fun loadSoundFont(rackId: Int, path: String, presetIndex: Int): String = EngineNative.nativeLoadSoundFont(rk(rackId), path, presetIndex)
    /** One zone per line: path|lowKey|highKey|rootKey|lowVel|highVel|cents|gain|pan|loop */
    suspend fun loadZoneMap(rackId: Int, spec: String, name: String): String = EngineNative.nativeLoadZoneMap(rk(rackId), spec, name)
    /** "name|zones|samples|seconds" for the mounted map, or "". */
    fun sampleMapInfo(rackId: Int): String = EngineNative.nativeSampleMapInfo(rk(rackId))

    /** "name|frames|stereo" for a loaded pad, or "". */
    fun sampleInfo(rackId: Int, slot: Int): String = EngineNative.nativeSampleInfo(rk(rackId), slot)

    /**
     * A pad's sample as [out].size / 2 pairs of min and max, for drawing,
     * from [fromFrame] until [toFrame], or the whole sample when they're
     * equal. A window, so zooming in shows real detail.
     *
     * Returns how many columns were filled, or 0 if the pad is empty. Fine
     * on a resize but too slow to call every frame, since it walks the
     * whole range.
     */
    fun sampleShape(rack: Int, pad: Int, out: FloatArray, fromFrame: Int = 0, toFrame: Int = 0): Int =
        EngineNative.nativeSampleShape(rk(rack), pad, out, fromFrame, toFrame)

    /** What an import produced: where it went, and whether all of it made it. */
    data class Imported(val path: String, val truncated: Boolean)

    /**
     * Make an imported file usable: where to find it, or a failure with the
     * reason.
     *
     * A WAV comes back unchanged. Anything else is decoded and written next
     * to itself as a WAV, and the original removed, so nothing downstream
     * sees another format. Decodes the file, so call it off the main thread.
     *
     * [Imported.truncated] means the file was longer than [maxSeconds] and
     * was cut short, which the user needs to be told.
     */
    suspend fun importAudio(absolutePath: String, maxSeconds: Int = PAD_SECONDS): Result<Imported> {
        val out = EngineNative.nativeImportAudio(absolutePath, maxSeconds)
        val word = out.substringBefore('\n')
        val rest = out.substringAfter('\n', "")
        return when (word) {
            "ok" -> Result.success(Imported(rest, truncated = false))
            "cut" -> Result.success(Imported(rest, truncated = true))
            else -> Result.failure(IllegalArgumentException(rest.ifEmpty { "it didn't load" }))
        }
    }

    /**
     * What a loop file looks like to a machine that follows the song: how
     * many bars it probably is (0 if no whole number fits) and how long those
     * bars are in seconds, leaving out any room before the first hit and any
     * ringing past the last bar, and where they start. Null if the file can't
     * be read. Decodes the file, so call it off the main thread.
     */
    suspend fun loopShape(absolutePath: String): LoopShape? =
        EngineNative.nativeLoopShape(absolutePath).split('|').takeIf { it.size == 3 }?.let { (b, s, f) ->
            val bars = b.toFloatOrNull() ?: return@let null
            val seconds = s.toFloatOrNull() ?: return@let null
            val start = f.toFloatOrNull() ?: return@let null
            LoopShape(bars, seconds, start)
        }

    /**
     * Where [count] slices fall in a file, as fractions of its length.
     *
     * [mode] 0 finds transients, 1 divides evenly. Returns count+1 boundaries
     * so slice n is points[n]..points[n+1], or empty if the file can't be
     * read. Decodes the file, so call it off the main thread.
     */
    suspend fun slicePoints(absolutePath: String, mode: Int, count: Int): List<Float> =
        EngineNative.nativeSlicePoints(absolutePath, mode, count)
            .split(',').mapNotNull { it.trim().toFloatOrNull() }

    /**
     * Renders the whole song to [path]. [format] indexes AudioFormat in the
     * engine: 0 wav, 1 aiff, 2 flac. Blocks, so use a worker. Returns "" on
     * success or an error, and "cancelled" after [cancelRender].
     */
    suspend fun renderSong(
        path: String, tailSeconds: Float = 2f, format: Int = 0, bits: Int = 24,
        startScene: Int = 0, maxSeconds: Float = 0f,
    ): String = EngineNative.nativeRenderSong(path, tailSeconds, format, bits, startScene, maxSeconds)

    /** One pass, one file per entry. A rack of -1 is the master mix, -2 - g group g; others are app racks. */
    suspend fun renderStems(
        paths: Array<String>, racks: IntArray, tailSeconds: Float = 2f, format: Int = 0, bits: Int = 24,
        startScene: Int = 0, maxSeconds: Float = 0f,
    ): String = EngineNative.nativeRenderStems(paths, IntArray(racks.size) { if (racks[it] >= 0) rk(racks[it]) else racks[it] }, tailSeconds, format, bits, startScene, maxSeconds)
    fun cancelRender() = EngineNative.nativeCancelRender()
    /** [integrated LUFS, true peak dBTP] of the song as an export would render it, or null. */
    suspend fun measureLoudness(tailSeconds: Float, startScene: Int, maxSeconds: Float): FloatArray? =
        EngineNative.nativeMeasureLoudness(tailSeconds, startScene, maxSeconds)
    fun setRenderGain(db: Float) = EngineNative.nativeSetRenderGain(db)
    /** The app's deck (0 the open song, 1 the queued one) whose song the next renders play. */
    fun setRenderDeck(deck: Int) = EngineNative.nativeSetRenderDeck(dk(deck))
    /** Momentary, short-term and integrated LUFS and true peak dBTP of the master. Reading keeps it measuring. */
    fun loudness(): FloatArray = if (playingDeck == 0) EngineNative.nativeLoudness() else EngineNative.nativeDeckLoudness(playingDeck)
    fun resetLoudness() = if (playingDeck == 0) EngineNative.nativeResetLoudness() else EngineNative.nativeDeckResetLoudness(playingDeck)
    val isRendering: Boolean get() = EngineNative.nativeIsRendering()
    val renderedSeconds: Float get() = EngineNative.nativeRenderedSeconds()
    val renderedPeak: Float get() = EngineNative.nativeRenderedPeak()

    /** Every machine type the engine can build, from its registry. */
    val machineTypes: List<String> get() = EngineNative.nativeMachineTypes().toList()
    fun machineParamNames(type: String): List<String> = EngineNative.nativeMachineParamNames(type).toList()
    fun machineParamInfo(type: String): List<ParamInfo> = EngineNative.nativeMachineParamInfo(type).map { ParamInfo.parse(it) }
    /** Every insert effect type, from the effect registry. */
    val effectTypes: List<String> get() = EngineNative.nativeEffectTypes().toList()
    fun effectParamInfo(type: String): List<ParamInfo> = EngineNative.nativeEffectParamInfo(type).map { ParamInfo.parse(it) }
    val inputModTypes: List<String> get() = EngineNative.nativeInputModTypes().toList()
    fun inputModParamInfo(type: String): List<ParamInfo> = EngineNative.nativeInputModParamInfo(type).map { ParamInfo.parse(it) }
    /** Normalised 0..1 value of a mounted unit's parameter, or -1. */
    fun paramNormalized(rackId: Int, unit: String, name: String): Float =
        if (rackId == com.rm.acidulous.model.SongDeck.NO_RACK) -1f else EngineNative.nativeParamNormalized(rk(rackId), unit, name)

    /**
     * Told of every key played into a rack, from the screen or a MIDI port,
     * while something is listening: the chord window learning a shape.
     */
    @kotlin.concurrent.Volatile var noteWatch: ((rack: Int, note: Int, on: Boolean) -> Unit)? = null

    fun noteOn(rackId: Int, note: Int, velocity: Int = 100) {
        noteWatch?.invoke(rackId, note, true)
        EngineNative.nativeNoteOn(rk(rackId), note, velocity)
    }

    fun noteOff(rackId: Int, note: Int) {
        noteWatch?.invoke(rackId, note, false)
        EngineNative.nativeNoteOff(rk(rackId), note)
    }

    /**
     * A channel message from a MIDI port, addressed to a rack. Everything a
     * keyboard sends (notes, wheel, pressure, bend) comes this way, so
     * playing hardware takes the same path as playing on screen, recording
     * included.
     */
    fun midiEvent(rackId: Int, status: Int, data1: Int, data2: Int, channel: Int = NO_CHANNEL) {
        noteWatch?.let { watch ->
            val kind = status and 0xf0
            if (kind == 0x90 && data2 > 0) watch(rackId, data1, true)
            else if (kind == 0x80 || kind == 0x90) watch(rackId, data1, false)
        }
        EngineNative.nativeMidiEvent(rk(rackId), status, data1, data2, channel)
    }

    /**
     * An MPE zone on one rack. [kind] is 0 off, 1 lower, 2 upper.
     *
     * The rack needs it to know which incoming channels are fingers, and how
     * far a per-note bend goes: 48 semitones by the spec, where a normal bend
     * is 2.
     */
    fun setMpeZone(kind: Int, members: Int, bendSemis: Float) =
        EngineNative.nativeSetMpeZone(kind, members, bendSemis)

    /** Which member channels are holding a note, one bit per channel. */
    val mpeHeldMask: Int get() = EngineNative.nativeMpeHeldMask()

    /** The channel for the app's own notes: none, since they didn't come from a cable. */
    const val NO_CHANNEL = 0xff

    /**
     * Mod wheel is CC 1, pressure is channel aftertouch. Both 0..127.
     *
     * [record] says this was played. Mod and pressure are recorded into a
     * lane while armed, so re-sending a control's current value (which the
     * editor does when you change track) must pass false, or opening a track
     * would write a point nobody played.
     */
    fun controlChange(rackId: Int, cc: Int, value: Int, record: Boolean = true) =
        EngineNative.nativeControlChange(rk(rackId), cc, value, record)

    fun channelPressure(rackId: Int, value: Int, record: Boolean = true) =
        EngineNative.nativeChannelPressure(rk(rackId), value, record)

    /**
     * [unit] is "machine", "effect1".."effect4", "mod1", "mod2", "mod3" or "channel".
     * [value] is normalised 0..1. [quantise], in ticks: while playing, the
     * value waits for the rack's next multiple of it (the next bar, say) and
     * lands there. 0 means now. Returns false if the name is unknown for
     * what's mounted.
     */
    fun setParam(rackId: Int, unit: String, name: String, value: Float, record: Boolean = true, quantise: Int = 0): Boolean =
        // A song that's gone has no rack, and a master unit mustn't fall to deck 0's.
        rackId != com.rm.acidulous.model.SongDeck.NO_RACK &&
            EngineNative.nativeSetParam(rk(rackId), unit, name, value, record, quantise)

    // --- Transport -----------------------------------------------------------
    /** Play from the top of [sceneIdx]; -1 restarts the current scene. */
    fun transportPlay(sceneIdx: Int = -1) =
        if (playingDeck == 0) EngineNative.nativeTransportPlay(sceneIdx) else EngineNative.nativeDeckPlay(playingDeck, sceneIdx)
    /**
     * Stops the set: both decks. A song-end change under way is called off,
     * unless the song it left has already ended.
     */
    fun transportStop() {
        EngineNative.nativeCancelFollows()
        EngineNative.nativeTransportStop()
        for (deck in 1 until DECKS) EngineNative.nativeDeckStop(deck)
        onSetStop?.invoke()
    }
    /** Told after [transportStop], for the song queue to arm its change again. Main thread. */
    var onSetStop: (() -> Unit)? = null

    /** Back to the start of the song without playing. See Transport.h. */
    fun transportRewind() = if (playingDeck == 0) EngineNative.nativeTransportRewind() else EngineNative.nativeDeckRewind(playingDeck)

    /** The scene queued to follow this one, or -1. Setting it cancels a pending stop. */
    var queuedScene: Int
        get() = if (playingDeck == 0) EngineNative.nativeQueuedScene() else EngineNative.nativeDeckQueuedScene(playingDeck)
        set(value) = if (playingDeck == 0) EngineNative.nativeQueueScene(value) else EngineNative.nativeDeckQueueScene(playingDeck, value)

    /** Let the playing scene finish its repeats and then stop. */
    var stopAtEnd: Boolean
        get() = if (playingDeck == 0) EngineNative.nativeIsStopAtEndArmed() else EngineNative.nativeDeckStopAtEndArmed(playingDeck)
        set(value) = if (playingDeck == 0) EngineNative.nativeSetStopAtEnd(value) else EngineNative.nativeDeckSetStopAtEnd(playingDeck, value)
    /** The set is playing: either deck, so a change from one song to the next reads as one play. */
    val isPlaying: Boolean get() = (0 until DECKS).any { deckIsPlaying(it) }
    fun setLoopScene(on: Boolean) = if (playingDeck == 0) EngineNative.nativeSetLoopScene(on) else EngineNative.nativeDeckSetLoopScene(playingDeck, on)
    fun setLoopSong(on: Boolean) = if (playingDeck == 0) EngineNative.nativeSetLoopSong(on) else EngineNative.nativeDeckSetLoopSong(playingDeck, on)

    // The deck whose last scene plays again at its song's end, -1 for none.
    private var loopLastDeck = -1

    /**
     * The playing song's last scene plays again at its end, and no other
     * deck's does. Only calls the engine on a change, so it can be called each poll.
     */
    fun setLoopLast(on: Boolean) {
        val deck = if (on) playingDeck else -1
        if (deck == loopLastDeck) return
        if (loopLastDeck >= 0) EngineNative.nativeDeckSetLoopLast(loopLastDeck, false)
        if (deck >= 0) EngineNative.nativeDeckSetLoopLast(deck, true)
        loopLastDeck = deck
    }

    /** REC arm: while armed, playing records. */
    var recordArmed: Boolean
        get() = EngineNative.nativeIsRecordArmed()
        set(on) = EngineNative.nativeSetRecordArmed(on)

    /**
     * Drains live events timestamped by the audio thread while recording.
     * Fills [out] with 5 longs per event: absTick, sceneId, tickInIteration,
     * packed (rack shl 24 or cmd shl 16 or p1 shl 8 or p2), and for parameter
     * events (cmd 0xf0, p1 = unit ordinal) (index shl 32 or float bits).
     * Returns the count.
     */
    fun drainRecorded(out: LongArray): Int = EngineNative.nativeDrainRecorded(out)
    val recordedDropped: Int get() = EngineNative.nativeGetRecordedDropped()

    /** The song tempo. Reading returns the effective tempo, which a scene may override. */
    var tempo: Float
        get() = EngineNative.nativeGetTempo()
        set(bpm) = if (playingDeck == 0) EngineNative.nativeSetTempo(bpm) else EngineNative.nativeDeckSetTempo(playingDeck, bpm)

    /** Packed scene | repeat | tick-in-iteration. Decode with [Position.unpack]. */
    val positionPacked: Long get() = if (playingDeck == 0) EngineNative.nativeGetPositionPacked() else EngineNative.nativeDeckPosition(playingDeck)

    // --- Clip mode -----------------------------------------------------------
    /** Turns the grid into a launcher: every rack plays whichever clip it was given. Both songs' decks. */
    fun setLauncher(on: Boolean) {
        if (playingDeck == 0) EngineNative.nativeSetLauncher(on) else EngineNative.nativeDeckSetLauncher(playingDeck, on)
        EngineNative.nativeDeckSetLauncher(dk(1), on)
    }

    /**
     * Whether Fill trigs may sound.
     *
     * Held rather than latched, so it's a plain flag. An offline render never
     * has it held, so songs with fill trigs export the same way every time.
     */
    fun setFill(on: Boolean) = if (playingDeck == 0) EngineNative.nativeSetFill(on) else EngineNative.nativeDeckSetFill(playingDeck, on)

    /** 0 swaps at the end of the playing clip's cycle; otherwise a tick grid. One for both songs' decks. */
    fun setLaunchQuantise(ticks: Int) {
        if (playingDeck == 0) EngineNative.nativeSetLaunchQuantise(ticks) else EngineNative.nativeDeckSetLaunchQuantise(playingDeck, ticks)
        EngineNative.nativeDeckSetLaunchQuantise(dk(1), ticks)
    }

    /**
     * A cell was tapped. Whether that starts, cancels or stops a clip is
     * decided on the audio thread against what's actually playing, so a tap
     * is never read against stale state.
     */
    fun launchClip(rack: Int, sceneId: Long) = EngineNative.nativeLaunchClip(rk(rack), sceneId)

    /**
     * A scene's header in clip mode: its clips start and every track without
     * a clip in it stops, all on one tick (the next grid line, or the end of
     * the longest clip playing). A track already playing its clip carries on.
     */
    fun launchScene(sceneId: Long) = if (playingDeck == 0) EngineNative.nativeLaunchScene(sceneId) else EngineNative.nativeDeckLaunchScene(playingDeck, sceneId)
    fun stopAllClips() = if (playingDeck == 0) EngineNative.nativeStopAllClips() else EngineNative.nativeDeckStopAllClips(playingDeck)

    /** Forget what this track had queued, whatever has happened since. */
    fun cancelLaunch(rack: Int) = EngineNative.nativeCancelLaunch(rk(rack))

    // --- MIDI out ------------------------------------------------------------
    /** 24 pulses per quarter note, plus start, stop and song position. */
    fun setClockOut(on: Boolean) = EngineNative.nativeSetClockOut(on)

    /** Fills [out] with two longs per event: frame, then rack|status|d1|d2. */
    fun drainMidiOut(out: LongArray): Int = EngineNative.nativeDrainMidiOut(out)

    /**
     * Ties the engine's frame count to the wall clock: [out] becomes frame,
     * nanoseconds, sample rate. The frame is -1 until the audio stream has
     * run long enough to know.
     */
    fun audioAnchor(out: LongArray) = EngineNative.nativeAudioAnchor(out)

    // --- Clock in ------------------------------------------------------------
    /** Follow an incoming clock rather than the song's own tempo. */
    fun setExternalSync(on: Boolean) = EngineNative.nativeSetExternalSync(on)
    /** A track's tuning: 128 ratios to equal temperament, or null for equal temperament. */
    fun setTuning(rack: Int, ratios: FloatArray?) =
        if (rack < 0 && playingDeck != 0) EngineNative.nativeDeckSetSongTuning(playingDeck, ratios) else EngineNative.nativeSetTuning(rk(rack), ratios)
    /** A rack's eight macro knob names, joined by newlines. Only stored; the norns shows them. */
    fun setMacroNames(rack: Int, names: String) = EngineNative.nativeSetMacroNames(rk(rack), names)

    // --- Ableton Link -------------------------------------------------------
    fun setLink(on: Boolean) = EngineNative.nativeSetLink(on)
    fun linkEnabled(): Boolean = EngineNative.nativeLinkEnabled()
    fun setLinkStartStop(on: Boolean) = EngineNative.nativeSetLinkStartStop(on)
    /** Peers in the top word, the session tempo in hundredths in the bottom. */
    fun linkStatus(): Long = EngineNative.nativeLinkStatus()

    /** A real-time MIDI byte, on the frame it arrived. */
    fun midiClockIn(frame: Long, status: Int, d1: Int, d2: Int) = EngineNative.nativeMidiClockIn(frame, status, d1, d2)

    /** Packed locked | bpm x100 | phase error in microseconds. */
    fun syncState(): Long = EngineNative.nativeSyncState()

    /** Fills [out] (one per rack) with packed scene | pending | tick-in-cycle. */
    fun launchStates(out: LongArray) = if (playingDeck == 0) EngineNative.nativeLaunchStates(out) else EngineNative.nativeDeckLaunchStates(playingDeck, out)

    fun notesOn(rackId: Int): Int = EngineNative.nativeGetNotesOn(rk(rackId))
    fun debugParam(rackId: Int, name: String): Float = EngineNative.nativeDebugParam(rk(rackId), name)
    fun notesOff(rackId: Int): Int = EngineNative.nativeGetNotesOff(rk(rackId))

    // --- Song snapshot builder (see EngineSync) ------------------------------
    fun snapshotBegin(): Long = EngineNative.nativeSnapshotBegin()
    fun snapshotAddScene(
        handle: Long, sceneId: Long, ticksPerBar: Int, repeat: Int, bpmOverride: Float,
        smooth: Boolean, fadeIn: Boolean, fadeOut: Boolean,
        /** A tempo change over the scene's last [rampBars] bars. 0 for none. */
        rampToBpm: Float = 0f, rampBars: Int = 0,
    ): Boolean = EngineNative.nativeSnapshotAddScene(handle, sceneId, ticksPerBar, repeat, bpmOverride, rampToBpm, rampBars, smooth, fadeIn, fadeOut)
    /** True if the engine still has this clip rev and reused it. False means send it in full. */
    fun snapshotSetClipCached(handle: Long, rack: Int, scene: Int, rev: Long): Boolean =
        EngineNative.nativeSnapshotSetClipCached(handle, rack, scene, rev)
    /**
     * @param notes flat [tick, length, pitch, velocity, curvePointCount, trig] x count,
     * where `trig` is `Note.trigWord` (chance, condition and ratchet in one
     * int) and `tick` already includes the note's nudge
     * @param playMode bit 0 one-shot, bit 1 the dice roll freely
     * @param seed the clip's own dice, so a probability repeats
     * @param expr flat [kind, tick, value] x point, in note order. Each note
     * takes the number of points it declared
     * @param lyrics each note's sounds for a singer, in note order, split by
     * `|`, e.g. `HH AX|L OW|`. Null when no note has words
     */
    fun snapshotSetClip(
        handle: Long, rack: Int, scene: Int, rev: Long, bars: Int, playMode: Int, mute: Boolean, seed: Int,
        notes: IntArray, expr: FloatArray, lyrics: String? = null,
    ): Boolean = EngineNative.nativeSnapshotSetClip(handle, rack, scene, rev, bars, playMode, mute, seed, notes, expr, lyrics)
    fun snapshotSetLane(handle: Long, rack: Int, scene: Int, machineType: String, unit: String, name: String, linear: Boolean, points: FloatArray): Boolean =
        EngineNative.nativeSnapshotSetLane(handle, rack, scene, machineType, unit, name, linear, points)
    fun snapshotCommit(handle: Long): Boolean =
        if (playingDeck == 0) EngineNative.nativeSnapshotCommit(handle) else EngineNative.nativeSnapshotCommitDeck(handle, playingDeck)
    fun snapshotAbandon(handle: Long) = EngineNative.nativeSnapshotAbandon(handle)

    /** Decode a WAV and mount it with its transients. Worker only. */
    suspend fun loadTake(rack: Int, path: String): String = EngineNative.nativeLoadTake(rk(rack), path)

    /**
     * What an audio track holds, one line per region:
     *
     *     sceneId|lane|absPath|offset|frames|startTick|ticks|bpm|loop
     *
     * One line per lane per cell, so a take across four scenes is four lines
     * naming one file. The engine decodes each distinct file once however
     * many lines mention it. An empty spec clears the reel.
     */
    suspend fun loadReel(rack: Int, spec: String): String = EngineNative.nativeLoadReel(rk(rack), spec)
    /** Listens through a phrase on a Bias, or stops with an empty spec. See `listenSpec`. */
    suspend fun listenReel(rack: Int, spec: String): String = EngineNative.nativeListenReel(rk(rack), spec)
    /** Frames played since listening started on [rack], -1 when not listening. */
    fun listenPlayed(rack: Int): Long = EngineNative.nativeListenPlayed(rk(rack))
    /** A stack's takes scored by phrase, flat, or null. See `model/Comp.kt` (scoreSpec). */
    suspend fun scoreTakes(spec: String): FloatArray? = EngineNative.nativeScoreTakes(spec)
    /** The shift that lines up each phrase of a double, or null. See `model/Comp.kt` (lineUpSpec). */
    suspend fun lineUp(spec: String): FloatArray? = EngineNative.nativeLineUp(spec)

    /**
     * Where takes too long to hold in memory are converted to. Set once at
     * startup.
     *
     * If unset, long takes are held in memory up to the resident limit
     * instead of being mapped from a file.
     */
    fun setCacheRoot(path: String) = EngineNative.nativeSetCacheRoot(path)

    /** The longest a take may be, in seconds. The engine enforces it. */
    const val REEL_SECONDS = 300

    /**
     * A sung take for a Molt. Decoding and pitch-marking happen on the
     * caller's thread, so only call this from a worker. An empty path clears
     * what's mounted.
     */
    suspend fun loadUtterance(rack: Int, path: String): String = EngineNative.nativeLoadUtterance(rk(rack), path)
    /**
     * A file for an Abacus to borrow its levels from, analysed on the
     * caller's thread, so only call this from a worker. An empty path clears it.
     */
    suspend fun loadBorrowFile(rack: Int, path: String): String = EngineNative.nativeLoadBorrowFile(rk(rack), path)
    /**
     * A recorded voice for a Diction: a line per held vowel,
     * "PHONE|path|holdFrom|holdTo" in frames, or "" for the built-in voice.
     */
    /** A Diction's recorded voice: slot 0 the one it sings in, 1 the one it morphs to. */
    suspend fun loadVoice(rack: Int, slot: Int, spec: String): String = EngineNative.nativeLoadVoice(rk(rack), slot, spec)

    /** Compile and mount Formulate's expression and tables. Returns "" or the reason. */
    suspend fun loadFormula(rack: Int, formula: String, arp: String, duty: String, vol: String): String =
        EngineNative.nativeLoadFormula(rk(rack), formula, arp, duty, vol)

    /**
     * Compile a Formula effect's expression and hand it to the effect in [unit]'s
     * slot ("effect1", "send2", "master1", "group3fx2", "input1"...; [rack] for
     * a track insert). Returns "" or the reason.
     */
    suspend fun loadEffectFormula(rack: Int, unit: String, formula: String): String =
        EngineNative.nativeLoadEffectFormula(rk(rack), unit, formula)

    /**
     * Reads the impulse at [path], shapes it with a Venue's length, decay and
     * stretch (normalised) and hands it to the Venue in [unit]'s slot. An
     * empty path takes it away. Returns "" or what went wrong.
     */
    suspend fun loadImpulse(rack: Int, unit: String, path: String, length01: Float, decay01: Float, stretch01: Float): String =
        EngineNative.nativeLoadImpulse(rk(rack), unit, path, length01, decay01, stretch01)

    /**
     * Build and mount Cumulus's tables for a rack. Slow, so worker only.
     * [spectrum01] is the spectrum parameters in table order, NaN for any
     * the song never set. Passed in rather than read from the engine, which
     * may not have them yet.
     */
    suspend fun buildCloud(rack: Int, spectrum01: FloatArray): String = EngineNative.nativeBuildCloud(rk(rack), spectrum01)

    // --- Freeze --------------------------------------------------------------
    /** What a freeze produced, or why it didn't happen. */
    sealed class FreezeResult {
        data class Ok(val frames: Int, val ticks: Int, val bpm: Float, val peak: Float, val tail: Int) :
            FreezeResult()
        data class Failed(val reason: String) : FreezeResult()
    }

    /**
     * Render one clip to [path]. Stops the audio stream while it runs, so
     * call it on a worker and not while the transport is running.
     */
    suspend fun freezeClip(rack: Int, sceneId: Long, path: String, tailSeconds: Float = 8f): FreezeResult {
        val out = EngineNative.nativeFreezeClip(rk(rack), sceneId, path, tailSeconds)
        val parts = out.split("|")
        return if (parts.size == 6 && parts[0] == "ok") {
            FreezeResult.Ok(
                parts[1].toInt(), parts[2].toInt(), parts[3].toFloat(), parts[4].toFloat(), parts[5].toInt(),
            )
        } else {
            FreezeResult.Failed(out)
        }
    }

    /** Give a rack its frozen clips, or none. Returns "" or the reason. */
    suspend fun loadFrozen(
        rack: Int,
        sceneIds: LongArray,
        paths: Array<String>,
        bpms: FloatArray,
        ticks: IntArray,
        tails: IntArray,
    ): String = EngineNative.nativeLoadFrozen(rk(rack), sceneIds, paths, bpms, ticks, tails)

    /**
     * Takes every rack's frozen clips away. Song lines start with it, so a
     * host replaying one song after another doesn't keep the last one's.
     */
    fun clearFrozen() = EngineNative.nativeClearFrozen()

    /**
     * Adds one frozen clip to a rack's set, replacing any for that scene.
     * Engine lines mount freezes this way (MountFrozen); the app loads whole
     * sets. [loopFrames] and [peak] are for other hosts: the engine takes
     * the loop from the file's length less [tailFrames], as [loadFrozen] does.
     */
    suspend fun mountFrozen(
        rack: Int, sceneId: Long, path: String, bpm: Float, ticks: Int, loopFrames: Int, tailFrames: Int, peak: Float,
    ): String = EngineNative.nativeMountFrozen(rk(rack), sceneId, path, bpm, ticks, loopFrames, tailFrames, peak)

    // --- Settings that belong to the device ----------------------------------
    /** Output buffer size in bursts: 1 tight, 2 default, 4 safe. */
    fun setBufferBursts(bursts: Int) = EngineNative.nativeSetBufferBursts(bursts)

    /** The smallest output buffer this device has been found to hold, frames; kept between runs so it starts there. 0 off Android. */
    fun setBufferFloor(frames: Int) = EngineNative.nativeSetBufferFloor(frames)
    val bufferFloor: Int get() = EngineNative.nativeBufferFloor()
    /** What the stream actually buffers, which the device may round. */
    val bufferFrames: Int get() = EngineNative.nativeBufferFrames()
    /** Held notes per rack, 0 for no limit. */
    fun setVoiceLimit(notes: Int) = EngineNative.nativeSetVoiceLimit(notes)
    /** 1 full, 0 lean. */
    fun setQuality(level: Int) = EngineNative.nativeSetQuality(level)
    /** Bits in a recorded or exported WAV: 24 or 16. */
    fun setRecordBits(bits: Int) = EngineNative.nativeSetRecordBits(bits)

    // --- Diagnostics ---------------------------------------------------------
    val sampleRate: Int get() = EngineNative.nativeGetSampleRate()
    val framesPerBurst: Int get() = EngineNative.nativeGetFramesPerBurst()
    val isLowLatency: Boolean get() = EngineNative.nativeIsLowLatency()
    val xRunCount: Long get() = EngineNative.nativeGetXRunCount()
    val loadAvg: Float get() = EngineNative.nativeGetLoadAvg()

    /**
     * The worst block and the worst callback since the last read, in
     * microseconds, and how many callbacks have overrun.
     *
     * Reading clears the two peaks, so only one thing should poll them (the
     * diagnostics loop). [loadAvg] is a smoothed average and isn't cleared:
     * it shows how hard the engine is working, while these show how close it
     * came to a dropout.
     */
    val worstBlockUs: Int get() = EngineNative.nativeWorstBlockUs()
    val worstCallbackUs: Int get() = EngineNative.nativeWorstCallbackUs()
    val worstCallbackCpuUs: Int get() = EngineNative.nativeWorstCallbackCpuUs()
    val lateCallbacks: Long get() = EngineNative.nativeLateCallbacks()

    /**
     * Late callbacks that were late without doing the work, meaning they
     * were descheduled rather than slow. If this tracks [lateCallbacks] the
     * device isn't short of CPU but of priority, and cheaper DSP won't help.
     */
    val stalledCallbacks: Long get() = EngineNative.nativeStalledCallbacks()

    /** One callback's worth of audio in microseconds, from the stream's own rate. */
    val callbackBudgetUs: Int get() = EngineNative.nativeCallbackBudgetUs()

    /** Mirrors `Engine::Phase`, in order. */
    enum class Phase { Input, Sequencer, Racks, Master, Capture }

    fun worstPhaseUs(phase: Phase): Int = EngineNative.nativeWorstPhaseUs(phase.ordinal)

    /** The most this rack has cost since last read, in microseconds. Reading clears it. */
    fun worstRackUs(rack: Int): Int = EngineNative.nativeWorstRackUs(rk(rack))

    /**
     * What this rack costs in its worst block out of a hundred, in
     * microseconds.
     *
     * The peak above is one block out of a whole song, so a single interrupt
     * sets it and nothing brings it back down. This needs one block in a
     * hundred to agree before it moves, so it's more repeatable. Not cleared
     * by reading.
     */
    fun rackPercentileUs(rack: Int): Int = EngineNative.nativeRackPercentileUs(rk(rack))

    /** Restart the measurements above. The reset button. */
    fun resetRackCosts() = EngineNative.nativeResetRackCosts()
    /** Whether that rack was playing frozen audio when it set its peak. Read before [worstRackUs]. */
    fun worstRackWasFrozen(rack: Int): Boolean = EngineNative.nativeWorstRackWasFrozen(rk(rack))
    /**
     * How often a block is interrupted rather than slow, 0 to 100.
     *
     * The worst-block, per-phase and per-track figures only count blocks
     * that ran uninterrupted, so this is also how much they miss. High means
     * the fix is scheduling, not DSP.
     */
    val interruptedPercent: Float get() = EngineNative.nativeInterruptedPercent()

    /** Whether the scheduler is being told our deadline, and whether it could be. */
    val hintRunning: Boolean get() = EngineNative.nativeHintRunning()
    val hintAvailable: Boolean get() = EngineNative.nativeHintAvailable()
    /** 0 no API, 1 waiting, 2 the audio thread never named itself, 3 refused, 4 on. */
    val hintState: Int get() = EngineNative.nativeHintState()
    /** How many fast cores the audio thread is pinned to; 0 when it isn't. */
    val fastCores: Int get() = EngineNative.nativeFastCores()

    /** What this rack has cost recently, in microseconds. Decays by itself and isn't cleared by reading. */
    fun rackCostUs(rack: Int): Int = EngineNative.nativeRackCostUs(rk(rack))

    /** The worst recent callback, decaying. Safe for any number of readers. */
    val recentCallbackUs: Int get() = EngineNative.nativeRecentCallbackUs()

    /** Peak absolute sample since the last call, then reset. 0.0 means silence. */
    /**
     * The master meter: the open song's master, or the set's output (after
     * the crossfader and set limiter) while the other song plays too.
     * Reading clears both.
     */
    fun readPeakLevel(): Float {
        val open = if (playingDeck == 0) EngineNative.nativeReadPeakLevel() else EngineNative.nativeDeckPeakLevel(playingDeck)
        val set = EngineNative.nativeDeckPeakLevel(SET_PEAK)
        return if ((0 until DECKS).any { it != playingDeck && EngineNative.nativeDeckIsPlaying(it) }) set else open
    }
    /** The deck number that reads the set's output peak. */
    private const val SET_PEAK = -1
    fun readRackPeak(rackId: Int): Float = EngineNative.nativeReadRackPeak(rk(rackId))
    /** The scene fade multiplier the master is applying right now (1 = none). */
    val masterFade: Float get() = if (playingDeck == 0) EngineNative.nativeGetMasterFade() else EngineNative.nativeDeckMasterFade(playingDeck)

    /**
     * Stop everything and silence every tail right away. For when a patch
     * runs away, which is easy with a modular and painful on headphones.
     */
    fun panic() = EngineNative.nativePanic()


    // --- Nexus -----------------------------------------------------------

    /** Build a patch on this thread and hand it to the rack. Returns "" or an error. */
    suspend fun loadNexusPatch(rack: Int, spec: String): String = EngineNative.nativeLoadNexusPatch(rk(rack), spec)

    /** The module palette from the engine, one line per type. */
    fun nexusPalette(): String = EngineNative.nativeNexusPalette()

    /** Fills [out] with the scope trace and returns how many points were written. */
    fun nexusScope(rack: Int, out: FloatArray): Int = EngineNative.nativeNexusScope(rk(rack), out)

    /**
     * How much is moving in the patch: [NEXUS_SLOTS] module levels followed
     * by [NEXUS_CABLES] cable levels, so [out] should be that long.
     *
     * Slots are indexed by slot number and cables by their order in the
     * patch text, the same index their depth knobs use, so the editor can
     * read straight into what it's drawing. Levels are decaying peaks, not
     * instantaneous samples.
     */
    fun nexusActivity(rack: Int, out: FloatArray): Int = EngineNative.nativeNexusActivity(rk(rack), out)


    // --- Audio in --------------------------------------------------------

    /**
     * Opens the microphone or line in. Needs RECORD_AUDIO to be granted.
     *
     * [deviceId] is one of the platform's inputs (an `AudioDeviceInfo` id),
     * or 0 for the platform's default. It defaults to 0 because panels that
     * only listen don't care which input they get. Asking for a different
     * one while open reopens the stream.
     */
    fun startInput(deviceId: Int = 0): Boolean =
        EngineNative.nativeStartInput(deviceId).also { com.rm.acidulous.AppHost.current.inputSession(EngineNative.nativeInputSession()) }
    /** True if closing the input cut a recording short. */
    fun stopInput(): Boolean = EngineNative.nativeStopInput().also { com.rm.acidulous.AppHost.current.inputSession(0) }
    /**
     * The microphone raw, for instruments, or clean, with the platform's
     * noise suppression and level control, for voices. An open input
     * reopens. See AppHost.cleansInput.
     */
    fun setInputClean(on: Boolean) {
        EngineNative.nativeSetInputClean(on)
        com.rm.acidulous.AppHost.current.inputSession(EngineNative.nativeInputSession())
    }
    val inputRunning: Boolean get() = EngineNative.nativeInputRunning()
    /** What the open stream actually is, rather than what was asked for. */
    val inputChannels: Int get() = EngineNative.nativeInputChannels()
    val inputRate: Int get() = EngineNative.nativeInputRate()
    val inputDevice: Int get() = EngineNative.nativeInputDevice()
    /**
     * The loudest level since the last look, decayed rather than cleared, so
     * two meters on screen at once agree.
     */
    fun inputPeak(): Float = EngineNative.nativeInputPeak()

    /** Which pair the swing bends: 0 sixteenths, 1 eighths. For the whole song. */
    fun setSwingUnit(unit: Int) = if (playingDeck == 0) EngineNative.nativeSetSwingUnit(unit) else EngineNative.nativeDeckSetSwingUnit(playingDeck, unit)

    /**
     * The tuner. Only on while something shows it, because while it's on the
     * audio thread copies every input block into its buffer.
     */
    fun setTunerOn(on: Boolean) = EngineNative.nativeSetTunerOn(on)

    /**
     * The note in the last half second, in hertz, or 0 for none.
     *
     * Does the analysis on the calling thread, which takes about a
     * millisecond, so call it from a background dispatcher and not the UI
     * thread.
     */
    fun tunerHz(): Float = EngineNative.nativeTunerHz()
    fun setInputGain(gain: Float) = EngineNative.nativeSetInputGain(gain)
    fun setMonitorLevel(level: Float) = EngineNative.nativeSetMonitorLevel(level)

    /**
     * Capturing a room. The level check plays a 1 kHz tone at [levelDb] in
     * place of the song; the sweep plays [seconds] of sweep [repeats] times,
     * each with six seconds to ring out, and records the input.
     */
    fun roomTone(on: Boolean, levelDb: Float) = EngineNative.nativeRoomTone(on, levelDb)
    fun roomSweepStart(seconds: Float, repeats: Int, levelDb: Float): String =
        EngineNative.nativeRoomSweepStart(seconds, repeats, levelDb)
    fun roomSweepStop() = EngineNative.nativeRoomSweepStop()
    /** Frees the sweep, its recording and the impulse. Waits for an analysis, so not on the UI thread. */
    fun roomClose() = EngineNative.nativeRoomClose()
    /** 0 idle, 1 the tone, 2 sweeping, 3 recorded. */
    val roomSweepState: Int get() = EngineNative.nativeRoomSweepState()
    val roomSweepProgress: Float get() = EngineNative.nativeRoomSweepProgress()
    /** The loudest input sample in the sweep so far. */
    val roomSweepPeak: Float get() = EngineNative.nativeRoomSweepPeak()
    /**
     * Turns the recorded sweep into an impulse, kept in the engine, and fills
     * [picture] with its peaks in dB. Null and the reason when it fails.
     */
    suspend fun roomAnalyse(picture: FloatArray): Pair<RoomImpulse?, String> {
        val f = EngineNative.nativeRoomAnalyse(picture).split('|')
        if (f.size < 7 || f[0].isNotEmpty()) return null to f[0]
        return RoomImpulse(
            frames = f[1].toIntOrNull() ?: 0, autoFrames = f[2].toIntOrNull() ?: 0,
            directFrame = f[3].toIntOrNull() ?: 0, latencyFrames = f[4].toIntOrNull() ?: 0,
            snrDb = f[5].toFloatOrNull() ?: 0f, channels = f[6].toIntOrNull() ?: 1,
        ) to ""
    }
    /** Plays a click through the impulse cut to [frames]. */
    suspend fun roomListen(frames: Int): String = EngineNative.nativeRoomListen(frames)
    /** Writes the impulse cut to [frames] to [path] as a WAV. */
    suspend fun roomSave(path: String, frames: Int): String = EngineNative.nativeRoomSave(path, frames)

    /** [source] 0 is the input, 1 is the output. Returns "" or an error. */
    fun startCapture(path: String, source: Int): String = EngineNative.nativeStartCapture(path, source)
    fun stopCapture() = EngineNative.nativeStopCapture()
    val capturing: Boolean get() = EngineNative.nativeCapturing()
    val capturedSeconds: Float get() = EngineNative.nativeCapturedSeconds()
    /** The finished file's exact length. Seconds as a float lose frames. */
    val capturedFrames: Long get() = EngineNative.nativeCapturedFrames()
    val capturedPeak: Float get() = EngineNative.nativeCapturedPeak()
    val captureOverflowed: Boolean get() = EngineNative.nativeCaptureOverflowed()
    /** True once an input capture has run with nothing arriving at all. */
    val captureDeaf: Boolean get() = EngineNative.nativeCaptureDeaf()

    /** Records the set's output, as heard, to [path] until stopped. Returns "" or an error. */
    fun startSetRecording(path: String): String = EngineNative.nativeStartSetRecording(path)
    fun stopSetRecording() = EngineNative.nativeStopSetRecording()
    val setRecording: Boolean get() = EngineNative.nativeSetRecording()
    /** Frames recorded so far; once stopped, the file's length. */
    val setRecordedFrames: Long get() = EngineNative.nativeSetRecordedFrames()
    val setRecordedPeak: Float get() = EngineNative.nativeSetRecordedPeak()
    /** The disk fell behind and part of the set recording was lost. */
    val setRecordingGap: Boolean get() = EngineNative.nativeSetRecordingGap()

    /**
     * Flatten one Bias cell's four lanes into one file: a comp.
     *
     * The tape medium isn't applied, because a comp is an edit and the patch
     * applies the medium on playback. Baking it in would apply it twice.
     * Runs offline, faster than real time, with the transport stopped.
     * Returns "" or the reason.
     */
    suspend fun compCell(rack: Int, sceneId: Long, frames: Int, bpm: Float, path: String,
                 peakOut: FloatArray): String =
        EngineNative.nativeCompCell(rk(rack), sceneId, frames, bpm, path, peakOut)

    /**
     * Which rack the next recording is for, or -1 for none.
     *
     * Only an armed rack gets the song's boundaries marked against the frames
     * being written, and only one can be armed since there's one capture.
     * Also resets the marks, so a new take starts clean.
     */
    fun armCapture(rack: Int) = EngineNative.nativeArmCapture(rk(rack))

    /**
     * The boundaries the recording crossed, five longs each:
     * `frame, sceneId, tick, cycleTicks, millibpm`.
     *
     * Returns how many were written, or -1 if the capture dropped frames. In
     * that case every index after the drop is wrong and the take must not be
     * split. [MARK_LONGS] is the stride.
     */
    fun captureMarks(out: LongArray): Int = EngineNative.nativeCaptureMarks(out)
    const val MARK_LONGS = 5
    const val MAX_MARKS = 512

    // --- A file on disk, rather than a mounted pad -----------------------

    /**
     * The waveform of a file, as min/max pairs, the same as [sampleShape]
     * gives for a loaded pad.
     *
     * `sampleShape` only works for Forage pads, so it has nothing for Dice,
     * Pollen, Molt or Mosaic, or for a recording that isn't mounted yet.
     * Reads and decodes the file, so use a worker, never a frame loop.
     */
    suspend fun fileShape(path: String, out: FloatArray, fromFrame: Int = 0, toFrame: Int = 0): Int =
        EngineNative.nativeFileShape(path, out, fromFrame, toFrame)

    /** "name|frames|channels|rate|peak", or "" if it can't be read. */
    suspend fun fileInfo(path: String): String = EngineNative.nativeFileInfo(path)

    /**
     * [fileInfo] and [fileShape] in one decode: fills [out] with min/max
     * pairs for the whole file and returns the same string as [fileInfo].
     *
     * Putting a take on a tape lane needs both for the same file, and asking
     * separately decodes it twice, which for a five-minute recording is two
     * peaks of well over 100 MB. Use a worker, never the audio or main
     * thread.
     */
    suspend fun fileSurvey(path: String, out: FloatArray): String = EngineNative.nativeFileSurvey(path, out)
    /**
     * Cuts a Diction voice take: [kind] 0 held, 1 glide, 2 between, and where
     * the consonant was shown, in seconds, or -1. See EngineHost::cutTake.
     */
    suspend fun cutTake(path: String, kind: Int, noteHz: Float, consonantNear: Float): String =
        EngineNative.nativeCutTake(path, kind, noteHz, consonantNear)

    /**
     * Play a file once, to hear it. An empty path stops it.
     *
     * Completely outside the song: not recorded, exported or frozen, and
     * stopped by a panic. Reads and decodes on the calling thread.
     */
    fun auditionFile(path: String): String = EngineNative.nativeAuditionFile(path)
    val auditioning: Boolean get() = EngineNative.nativeAuditioning()
    /** How far through the auditioned file, 0..1, or -1 when there isn't one. For a playhead. */
    val auditionProgress: Float get() = EngineNative.nativeAuditionProgress()

    /** How many values [editSample] takes, in the order the engine unpacks them. */
    const val EDIT_OPS = 14

    /**
     * Read [src], apply the edit and write [dst]. Returns "" or the reason.
     *
     * [dst] may be [src] to overwrite. The engine writes to a temporary file
     * and renames it, so a failure leaves the original alone. [ops] is a flat
     * array because a dozen arguments of the same type make it easy to swap
     * two, and the order is written out on both sides:
     *
     *   0 from        1 to          2 fadeInMs    3 fadeOutMs
     *   4 gainDb      5 normaliseTo 6 reverse     7 lowCutHz
     *   8 cutoffHz    9 resonance  10 filterType 11 squash
     *  12 squashAttackMs           13 squashReleaseMs
     */
    fun editSample(src: String, dst: String, ops: FloatArray): String =
        EngineNative.nativeEditSample(src, dst, ops)

    /**
     * The edit [editSample] would make, in memory only: fills [out] like
     * [fileShape] with the kept part edited and the rest as it is, so it
     * lines up with the file. If [auditionPreview] is playing, what it plays
     * changes to match without starting over. Decodes on the first call for
     * a file, so use a worker.
     */
    suspend fun editPreview(src: String, ops: FloatArray, out: FloatArray, fromFrame: Int = 0, toFrame: Int = 0): Int =
        EngineNative.nativeEditPreview(src, ops, out, fromFrame, toFrame)

    /** Plays the last [editPreview] from the start. [auditionFile] with "" stops it. */
    fun auditionPreview(): String = EngineNative.nativeAuditionPreview()

    /** Bars of clicks before playback actually starts. 0 is none. */
    fun setCountInBars(bars: Int) = EngineNative.nativeSetCountInBars(bars)

    /** Armed and stopped, the first note starts the song ([onNote]); recording stops after one pass ([once]). */
    fun setRecordModes(onNote: Boolean, once: Boolean) = EngineNative.nativeSetRecordModes(onNote, once)

    /** Ticks left of the count-in, or 0 when not counting in. */
    val countInRemaining: Long get() = EngineNative.nativeCountInRemaining()

    /** Milliseconds played since play, after any count-in. Held after a stop until the next play. */
    val elapsedMs: Long get() = EngineNative.nativeElapsedMs()

    // --- Decks ---------------------------------------------------------------
    // Two songs can be loaded at once, each on an engine deck of DECK_RACKS
    // racks. The racks and decks the app passes here are its own: deck 0 and
    // racks 0-15 are the open song's, deck 1 and racks 16-31 the queued
    // one's, whichever engine deck each is on ([playingDeck]). The calls
    // above without a deck act on the open song's.
    const val DECKS = 2
    const val DECK_RACKS = 16

    /**
     * The engine deck the open song plays on. The song queue moves it when
     * the decks swap roles at a song-end change. Main thread writes; a
     * loader reads it for each call.
     */
    @kotlin.concurrent.Volatile var playingDeck = 0

    /** The engine rack for the app's [rack]. */
    fun rk(rack: Int): Int = com.rm.acidulous.model.SongDeck.engineRack(rack, playingDeck)

    /** The engine deck for the app's [deck]. */
    fun dk(deck: Int): Int = if (playingDeck == 0 || deck !in 0 until DECKS) deck else (deck + playingDeck) % DECKS

    fun snapshotCommitDeck(handle: Long, deck: Int): Boolean = EngineNative.nativeSnapshotCommitDeck(handle, dk(deck))
    fun deckPlay(deck: Int, sceneIdx: Int = -1) = EngineNative.nativeDeckPlay(dk(deck), sceneIdx)
    fun deckStop(deck: Int) = EngineNative.nativeDeckStop(dk(deck))
    fun deckIsPlaying(deck: Int): Boolean = EngineNative.nativeDeckIsPlaying(dk(deck))
    fun deckPosition(deck: Int): Long = EngineNative.nativeDeckPosition(dk(deck))
    fun deckSetLoopSong(deck: Int, on: Boolean) = EngineNative.nativeDeckSetLoopSong(dk(deck), on)
    fun deckSetLoopScene(deck: Int, on: Boolean) = EngineNative.nativeDeckSetLoopScene(dk(deck), on)
    fun deckSetStopAtEnd(deck: Int, on: Boolean) = EngineNative.nativeDeckSetStopAtEnd(dk(deck), on)
    fun deckQueueScene(deck: Int, idx: Int) = EngineNative.nativeDeckQueueScene(dk(deck), idx)
    fun deckSetLauncher(deck: Int, on: Boolean) = EngineNative.nativeDeckSetLauncher(dk(deck), on)
    fun deckLaunchScene(deck: Int, sceneId: Long) = EngineNative.nativeDeckLaunchScene(dk(deck), sceneId)
    fun deckStopAllClips(deck: Int) = EngineNative.nativeDeckStopAllClips(dk(deck))
    fun deckLaunchStates(deck: Int, out: LongArray) = EngineNative.nativeDeckLaunchStates(dk(deck), out)
    fun deckMountSend(deck: Int, slot: Int, typeName: String): Boolean = EngineNative.nativeDeckMountSend(dk(deck), slot, typeName)
    fun deckMountMasterInsert(deck: Int, slot: Int, typeName: String): Boolean = EngineNative.nativeDeckMountMasterInsert(dk(deck), slot, typeName)
    fun deckMountGroupInsert(deck: Int, group: Int, slot: Int, typeName: String): Boolean =
        EngineNative.nativeDeckMountGroupInsert(dk(deck), group, slot, typeName)
    fun deckGroupPeak(deck: Int, group: Int): Float = EngineNative.nativeDeckGroupPeak(dk(deck), group)
    fun deckLoudness(deck: Int): FloatArray = EngineNative.nativeDeckLoudness(dk(deck))
    fun deckResetLoudness(deck: Int) = EngineNative.nativeDeckResetLoudness(dk(deck))
    fun deckSetSongTuning(deck: Int, ratios: FloatArray?) = EngineNative.nativeDeckSetSongTuning(dk(deck), ratios)
    fun deckSetSwingUnit(deck: Int, unit: Int) = EngineNative.nativeDeckSetSwingUnit(dk(deck), unit)
    /** The song tempo of [deck]'s song. The deck that leads plays at it. */
    fun deckSetTempo(deck: Int, bpm: Float) = EngineNative.nativeDeckSetTempo(dk(deck), bpm)

    /** The set's crossfader, [x] 0 all engine deck 0, 1 all deck 1, 0.5 both at unity. */
    fun setCrossfader(x: Float) = EngineNative.nativeSetCrossfader(x)

    /** Engine deck [deck]'s song fader on the set mix: [volume] a gain, 1 for 0 dB. */
    fun setSongFader(deck: Int, volume: Float, mute: Boolean) = EngineNative.nativeSetSongFader(deck, volume, mute)

    /** Engine deck [deck]'s peak after its song fader, since the last read. */
    fun songFaderPeak(deck: Int): Float = EngineNative.nativeSongFaderPeak(deck)

    /** The engine deck whose perform effects run on the set's output, or -1 for each in its own master. */
    fun setSetPerformDeck(deck: Int) = EngineNative.nativeSetSetPerformDeck(deck)

    // Song-end changes. These take engine decks, since a change is what
    // swaps them.
    /**
     * Engine deck [deck] starts when engine deck [leader]'s song ends,
     * [offsetTicks] after its end (a gap) or before it (negative, an
     * overlap), and the tempo glides to its song's over [glideTicks], 0 to
     * jump. [leader] -1 disarms. Arming clears the last change's state.
     * With [jumpScene] 0 or more, [leader]'s song ends with the scene it's
     * playing and [deck] starts at [jumpScene].
     */
    fun setFollow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long, jumpScene: Int = -1) =
        EngineNative.nativeDeckSetFollow(deck, leader, offsetTicks, glideTicks, jumpScene)
    /** The change into engine deck [deck]: [FOLLOW_STARTED] and [LEADER_ENDED]. */
    fun followState(deck: Int): Int = EngineNative.nativeDeckFollowState(deck)
    const val FOLLOW_STARTED = 1
    const val LEADER_ENDED = 2
    /** Engine deck [deck] is stopped and has been silent for a second, so its tails are done. */
    fun deckQuiet(deck: Int): Boolean = EngineNative.nativeDeckQuiet(deck)
    /** Engine deck [deck] sets the tempo while it plays, gliding to it over [glideTicks] from the tempo now, 0 to jump. */
    fun setLeadDeck(deck: Int, glideTicks: Long = 0) =
        EngineNative.nativeSetLeadDeck(deck, glideTicks.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    /** The open song is on engine deck [deck]: the set's transport, click and recording go with it. Not the tempo lead. */
    fun setOpenDeck(deck: Int) = EngineNative.nativeSetOpenDeck(deck)
    /** Whether engine deck [deck] is playing. */
    fun engineDeckPlaying(deck: Int): Boolean = EngineNative.nativeDeckIsPlaying(deck)
    /** Clip mode: engine deck [deck]'s clips stop on the next line, or at the ends of their loops. Its transport runs on. */
    fun dropClips(deck: Int, atLoopEnd: Boolean) = EngineNative.nativeDeckDrop(deck, if (atLoopEnd) 2 else 1)
    private val soundingScratch = LongArray(DECK_RACKS)
    /** A clip on engine deck [deck] is playing or waiting to launch or stop. Main thread. */
    fun engineDeckClipsSounding(deck: Int): Boolean {
        EngineNative.nativeDeckLaunchStates(deck, soundingScratch)
        return soundingScratch.any { LaunchState.unpack(it).let { s -> s.playing || s.pending != LaunchState.NONE } }
    }

    /** Cores to render tracks on, the audio thread's included; 0 is auto. */
    fun setCores(cores: Int) = EngineNative.nativeSetCores(cores)
    /** Cores rendering tracks now, and the most there can be on this device. */
    val coresInUse: Int get() = EngineNative.nativeCoresInUse()
    val coresMax: Int get() = EngineNative.nativeCoresMax()
    /** The longest the sound waited on another core's track since the last read, in microseconds. Reading clears it. */
    fun readWorkerWaitPeakUs(): Int = EngineNative.nativeReadWorkerWaitPeakUs()

}

/** An impulse captured from a room, as the engine found it. Frames at 48 kHz. */
data class RoomImpulse(
    val frames: Int,
    /** Where its tail meets the noise floor. */
    val autoFrames: Int,
    val directFrame: Int,
    val latencyFrames: Int,
    val snrDb: Float,
    val channels: Int,
)
