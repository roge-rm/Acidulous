package com.rm.acidulous.model

import com.rm.acidulous.io.*

import com.rm.acidulous.engine.EngineAssets
import kotlinx.serialization.json.Json

/** One JSON file per song under the engine's writable user root. */
object SongStore {

    val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true // a newer file opened by an older build only loses what it can't read
    }

    fun encode(song: Song): String = json.encodeToString(Song.serializer(), song)
    fun decode(text: String): Song = normalise(json.decodeFromString(Song.serializer(), text))

    /**
     * Brings an old song up to date as it's read, and puts each modifier in
     * the slot its control owns.
     *
     * Older songs put modifiers in any free slot, so an Arp could be in the
     * chord's slot, where the chord chip wouldn't see it and the first tap
     * would replace it. Moving them on load is simpler than making every
     * control search all slots, and does nothing for songs already in order.
     */
    private fun normalise(song: Song): Song {
        // The sends were two fixed effects before they were slots. Old songs
        // are updated here with every other change to the saved format.
        @Suppress("NAME_SHADOWING") var song = song.copy(master = song.master.migrated())
        // Groups were Bus tracks in 0.7.0 and are mixer strips now.
        song = song.busTracksToGroups()
        song = renamed(song)
        // The LFOs' rates grew from eight to seventeen.
        song = RateMigration.song(song)
        // Songs from before swing worked have 0 here, which now means a
        // percentage. 50 is straight.
        if (song.swing < SWING_STRAIGHT) song = song.copy(swing = SWING_STRAIGHT)
        // The engine has MAX_TRACKS racks. The app never makes more tracks,
        // but a bundle from somewhere else could, and the rest would show
        // and never sound.
        if (song.tracks.size > MAX_TRACKS) song = song.copy(tracks = song.tracks.take(MAX_TRACKS))
        song = repaired(song)
        val home = mapOf("Chord" to 0, "Scale" to 1, "Arp" to 2)
        if (song.tracks.none { t -> (0 until MODIFIER_SLOTS).any { home[t.modifierAt(it).type]?.let { h -> h != it } == true } }) {
            return song
        }
        return song.copy(
            tracks = song.tracks.map { track ->
                val placed = arrayOfNulls<UnitSlot>(MODIFIER_SLOTS)
                for (slot in 0 until MODIFIER_SLOTS) {
                    val ev = track.modifierAt(slot)
                    val h = home[ev.type] ?: continue
                    if (placed[h] == null) placed[h] = ev
                }
                track.copy(modifiers = List(MODIFIER_SLOTS) { placed[it] ?: UnitSlot() })
            },
        )
    }

    /**
     * Values the app never writes, brought back into range: a file from
     * somewhere else, or a hand edit. A 0/0 signature divided by zero as the
     * song was synced and ended the app, and a tempo, bar count or note can
     * do the same further in. A song the app wrote comes through unchanged.
     */
    private fun repaired(song: Song): Song {
        fun bpm(b: Float) = if (b.isFinite()) b.coerceIn(BPM_MIN, BPM_MAX) else 120f
        fun note(n: Note) =
            if (n.tick >= 0 && n.length >= 1 && n.pitch in 0..127 && n.velocity in 1..127) n
            else n.copy(tick = n.tick.coerceAtLeast(0), length = n.length.coerceAtLeast(1),
                        pitch = n.pitch.coerceIn(0, 127), velocity = n.velocity.coerceIn(1, 127))
        fun clip(c: Clip) =
            if (c.bars >= 1 && c.grid >= 1 && c.notes.all { note(it) === it }) c
            else c.copy(bars = c.bars.coerceAtLeast(1), grid = if (c.grid >= 1) c.grid else PPQN / 4, notes = c.notes.map(::note))
        return song.copy(
            tempo = bpm(song.tempo),
            signature = if (song.signature.sensible) song.signature else Signature(),
            scenes = song.scenes.map { s ->
                s.copy(
                    repeat = s.repeat.coerceAtLeast(1),
                    signature = s.signature?.takeIf { it.sensible },
                    tempo = s.tempo?.let { t -> t.copy(bpm = bpm(t.bpm)) },
                    ramp = s.ramp?.let { r -> r.copy(toBpm = bpm(r.toBpm), bars = r.bars.coerceAtLeast(1)) },
                )
            },
            tracks = song.tracks.map { t -> t.copy(clips = t.clips.mapValues { (_, c) -> clip(c) }) },
        )
    }

    /**
     * Machines that have been renamed.
     *
     * A saved track only knows its machine by this name, so without an entry
     * here a renamed machine opens as a silent track with its notes still
     * showing. Only used when reading.
     */
    private val RENAMED = mapOf("Subvert" to "Reflux")

    private fun renamed(song: Song): Song {
        if (song.tracks.none { RENAMED.containsKey(it.machine.type) }) return song
        return song.copy(
            tracks = song.tracks.map { track ->
                val now = RENAMED[track.machine.type] ?: return@map track
                track.copy(machine = track.machine.copy(type = now))
            },
        )
    }

    fun directory(): File = File(EngineAssets.userRoot(), "songs").apply { mkdirs() }

    /** A song's file. One saved before names kept brackets and accents stays where it is. */
    fun fileFor(name: String): File {
        val file = File(directory(), "${safeName(name)}.json")
        if (file.isFile) return file
        val old = File(directory(), "${oldSafeName(name)}.json")
        return if (old.isFile) old else file
    }

    /** Under [FilesFolder.lock], so a save never lands in the old folder while the files folder is being changed. */
    fun save(song: Song): File = com.rm.acidulous.util.locked(FilesFolder.lock) {
        fileFor(song.name).also { it.writeTextSafely(encode(song)) }
    }

    fun load(name: String): Song = decode(fileFor(name).readText())

    /**
     * The working song, saved all the time and reloaded on the next start.
     * Separate from the named songs in [directory]: this is what was open,
     * not what was saved, so leaving the app never loses an edit.
     */
    fun sessionFile(): File = File(EngineAssets.localRoot(), "session.json")

    fun saveSession(song: Song) {
        // If the app is killed mid-write, the previous session is kept.
        sessionFile().writeTextSafely(encode(song))
    }

    fun loadSession(): Song? =
        sessionFile().takeIf { it.isFile }?.let { runCatching { decode(it.readText()) }.getOrNull() }

    /** The queued song, kept beside the session so it comes back queued with its edits. */
    fun queuedFile(): File = File(EngineAssets.localRoot(), "queued.json")

    /** Writes the queued song, or removes the file with none. */
    fun saveQueued(queued: QueuedSession?) {
        if (queued == null) queuedFile().delete()
        else queuedFile().writeTextSafely(json.encodeToString(QueuedSession.serializer(), queued))
    }

    private val queuedLock = Any()
    private var queuedWritten = 0L
    private var queuedCounted = 0L

    /** The number for the next [saveQueued], counted up on each call so an older save never writes over a newer one. */
    fun nextQueuedSave(): Long = com.rm.acidulous.util.locked(queuedLock) { ++queuedCounted }

    /**
     * [saveQueued] and [saveQuestions] as save number [number], skipped if a
     * newer one is already written. Any thread.
     */
    fun saveQueued(queued: QueuedSession?, questions: List<Song>, number: Long) = com.rm.acidulous.util.locked(queuedLock) {
        if (number > queuedWritten) {
            runCatching { saveQueued(queued); saveQuestions(questions) }.onSuccess { queuedWritten = number }
        }
    }

    /** The set's mix: crossfader, song faders and where the perform effects run. */
    fun mixFile(): File = File(EngineAssets.localRoot(), "mix.json")

    /** Writes the set's mix, or removes the file when it's all at rest. */
    fun saveMix(mix: SetMixSession) {
        if (mix == SetMixSession()) mixFile().delete()
        else mixFile().writeTextSafely(json.encodeToString(SetMixSession.serializer(), mix))
    }

    fun loadMix(): SetMixSession? = mixFile().takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(SetMixSession.serializer(), f.readText()) }.getOrNull()
    }

    /** Songs still waiting for "save changes?", kept so the question is asked again after a quit. */
    fun questionsFile(): File = File(EngineAssets.localRoot(), "asking.json")

    /** Writes [songs], or removes the file with none. */
    fun saveQuestions(songs: List<Song>) {
        if (songs.isEmpty()) questionsFile().delete()
        else questionsFile().writeTextSafely(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), songs))
    }

    fun loadQuestions(): List<Song> = questionsFile().takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), f.readText()).map(::normalise) }.getOrNull()
    }.orEmpty()

    fun loadQueued(): QueuedSession? = queuedFile().takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(QueuedSession.serializer(), f.readText()).let { it.copy(song = normalise(it.song)) } }.getOrNull()
    }

    fun delete(name: String): Boolean = fileFor(name).delete()

    fun exists(name: String): Boolean = fileFor(name).isFile

    /** [wanted] if nothing is saved under it, else "wanted (2)", "wanted (3)" and so on. */
    fun freeName(wanted: String, taken: (String) -> Boolean = ::exists): String {
        if (!taken(wanted)) return wanted
        var n = 2
        while (taken("$wanted ($n)")) n++
        return "$wanted ($n)"
    }

    /**
     * Saves [song] under [name] and removes the file it had under [old], if
     * that's a different file. Whatever was saved under [name] is replaced.
     */
    fun rename(song: Song, old: String, name: String): Song {
        val oldFile = fileFor(old)
        val renamed = song.copy(name = name)
        if (oldFile.isFile && old != name && old.equals(name, ignoreCase = true)) {
            // On a disk that ignores case both names are one file, so the old one is moved aside first.
            val aside = File(directory(), "${safeName(old)}.renaming")
            if (aside.exists()) aside.delete()
            if (oldFile.renameTo(aside)) {
                try {
                    save(renamed)
                } catch (e: Throwable) {
                    fileFor(old).takeIf { !it.isFile }?.let { aside.renameTo(it) }
                    throw e
                }
                aside.delete()
                return renamed
            }
        }
        val saved = save(renamed)
        if (oldFile.isFile && oldFile.absolutePath != saved.absolutePath) oldFile.delete()
        return renamed
    }

    /**
     * What an open song is compared to for unsaved changes: the file under its
     * name, else null for a song that has content but was never saved. An
     * empty new song counts as saved.
     */
    fun baseline(song: Song, exists: (String) -> Boolean = ::exists, load: (String) -> Song = ::load): Song? {
        if (exists(song.name)) runCatching { load(song.name) }.getOrNull()?.let { return it }
        return if (song.tracks.size <= 1 && song.tracks.all { it.clips.isEmpty() }) song else null
    }

    /**
     * A new song: one scene, one empty track.
     *
     * The caller picks the machine (`UiPrefs.newSong` passes the one from
     * settings, Hexbeat by default). The track is named after the machine,
     * the same rule `uniqueTrackName` uses for the first track of a machine.
     * An empty [machine] is none: the song starts with no tracks.
     */
    fun blank(
        name: String,
        tempo: Float = 120f,
        signature: Signature = Signature(),
        machine: String = "Hexbeat",
    ): Song = Song(
        name = name,
        tempo = tempo,
        signature = signature,
        tracks = if (machine.isEmpty()) emptyList() else listOf(
            Track(id = newId("t"), name = machine, machine = Machine(machine)),
        ),
        scenes = listOf(Scene(id = newId("s"), name = Names.scene(1))),
    )

    fun list(): List<String> =
        directory().listFiles { f -> f.extension == "json" }
            ?.map { it.nameWithoutExtension }
            ?.sorted()
            ?: emptyList()

    /** The file name for a song name: only characters no file system takes are swapped out. */
    internal fun safeName(name: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u007f]"), "_").trimStart('.').trim().let(::shortened).ifEmpty { "untitled" }

    /** File names stop at 255 bytes, so a long name is cut at 200, never inside a character. */
    private fun shortened(name: String): String {
        var s = name
        while (s.encodeToByteArray().size > 200) s = s.dropLast(if (s.last().isLowSurrogate()) 2 else 1)
        return s.trim()
    }

    private fun oldSafeName(name: String): String =
        name.trim().replace(Regex("[^A-Za-z0-9 _-]"), "_").ifEmpty { "untitled" }
}
