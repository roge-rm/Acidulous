package com.rm.acidulous.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.engine.uniqueIn
import com.rm.acidulous.io.*
import com.rm.acidulous.ui.UiPrefs
import kotlinx.serialization.builtins.ListSerializer

/**
 * The folder the user's files are kept in: songs, sets, patches, samples and
 * the rest. It's the app's own folder unless one is chosen in Settings, so a
 * synced folder can be shared by several devices.
 *
 * The open song's session and the other per-device files always stay in
 * [EngineAssets.localRoot], so two devices never write over each other's.
 */
object FilesFolder {
    /** Files in the user root that belong to this device and never move. */
    val LOCAL = setOf("session.json", "queued.json", "mix.json", "asking.json", "set.json")

    /** The folders that tell a root already holds files of ours. */
    private val FOLDERS = listOf("songs", "sets", SetRecording.FOLDER, "patches", "tunings", VenueRooms.FOLDER, "samples")

    /** The chosen folder that couldn't be used at start, so the app says so once; null when all is well. */
    var unusable by mutableStateOf<String?>(null)

    /**
     * Applies the stored folder. Call right after [EngineAssets.install],
     * before anything reads the user root. A folder that is missing or can't
     * be written to is left set but not used for this run.
     */
    fun applyAtStart() {
        val path = UiPrefs.filesFolder ?: return
        val dir = File(path)
        if (usable(dir)) EngineAssets.useRoot(dir) else unusable = path
    }

    /** Whether the platform lets the app use [dir] at all. Android says no to shared storage once the all files permission is taken away. */
    var permits: (File) -> Boolean = { true }

    /** Whether [dir] is a folder (made if it's missing) that files can be written in. */
    fun usable(dir: File): Boolean {
        if (!permits(dir)) return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val probe = File(dir, ".acidulous-probe")
        return runCatching { probe.writeText("x"); probe.delete(); true }.getOrDefault(false)
    }

    /** Whether [dir] already holds songs, patches or other files of ours. */
    fun hasFiles(dir: File): Boolean =
        FOLDERS.any { name -> File(dir, name).let { it.isDirectory && it.walk().any { f -> f.isFile } } }

    /** Whether [a] and [b] are the same folder, or one is inside the other. */
    fun overlaps(a: File, b: File): Boolean {
        val x = a.canonicalFile.invariantSeparatorsPath.trimEnd('/') + "/"
        val y = b.canonicalFile.invariantSeparatorsPath.trimEnd('/') + "/"
        return x.startsWith(y) || y.startsWith(x)
    }

    /**
     * Makes [dir] the files folder, or the app's own again when null, and
     * refreshes what was read from the old one. Files already loaded in the
     * engine keep playing; what loads from now on comes from [dir].
     */
    fun switchTo(dir: File?) {
        EngineAssets.useRoot(dir)
        UiPrefs.chooseFilesFolder(dir?.absolutePath)
        unusable = null
        EngineSync.sampleRoot = EngineAssets.userRoot()
    }

    /** What a [transfer] did. [problem] is set when it stopped early; nothing is deleted from the source then. */
    class Outcome(
        val copied: Int, val same: Int, val kept: Int, val problem: String? = null,
        /** Files that were kept under a new name: old path to new, both relative to the folder. */
        val renamed: Map<String, String> = emptyMap(),
        /** The paths in the target folder of every file that was copied in. */
        val brought: List<String> = emptyList(),
    )

    /**
     * Copies every file under [from] that isn't per-device into [to], checks
     * each copy by size, then deletes the originals. A file already there
     * with the same content is skipped. One with the same name and different
     * content keeps both: the new one gets a name from [uniqueIn].
     * [progress] gets files done and the total. Run it off the main thread.
     */
    fun transfer(from: File, to: File, progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Outcome {
        val files = ArrayList<String>()
        val dirs = ArrayList<String>()
        val base = from.canonicalFile
        for (top in from.listFiles() ?: emptyArray()) {
            if (top.name in LOCAL) continue
            for (f in top.walk()) {
                val rel = f.canonicalFile.relativeTo(base).invariantSeparatorsPath
                if (f.isFile) files += rel else if (f.isDirectory) dirs += rel
            }
        }
        var copied = 0
        var same = 0
        var kept = 0
        val renamed = LinkedHashMap<String, String>()
        val brought = ArrayList<String>()
        progress(0, files.size)
        for ((i, rel) in files.withIndex()) {
            val source = File(from, rel)
            var target = File(to, rel)
            try {
                target.parentFile?.mkdirs()
                if (target.exists()) {
                    if (target.length() == source.length() && target.readBytes().contentEquals(source.readBytes())) {
                        same++
                        progress(i + 1, files.size)
                        continue
                    }
                    val dir = target.parentFile ?: to
                    target = File(dir, uniqueIn(dir, target.name))
                    kept++
                    renamed[rel] = target.relativeTo(to).invariantSeparatorsPath
                }
                source.copyTo(target, overwrite = false)
                if (target.length() != source.length()) return Outcome(copied, same, kept, rel)
                copied++
                brought += target.relativeTo(to).invariantSeparatorsPath
            } catch (e: Exception) {
                return Outcome(copied, same, kept, rel)
            }
            progress(i + 1, files.size)
        }
        for (rel in files) File(from, rel).delete()
        // Deepest first, and a folder with something left in it stays.
        for (rel in dirs.sortedByDescending { it.length }) File(from, rel).delete()
        if (renamed.isNotEmpty()) repointRenamed(to, renamed, brought)
        return Outcome(copied, same, kept, renamed = renamed, brought = brought)
    }

    /**
     * After a merge kept some of this device's files under new names, makes
     * the files that came over (in [to], listed in [brought]) and this
     * device's own session files name the new paths. Songs and patches
     * change their sample, take and impulse paths ([SongBundle.repoint]),
     * and their own name when their file was renamed; sets change the song
     * names they list. Files that don't name a renamed file are left as they are.
     */
    fun repointRenamed(to: File, renamed: Map<String, String>, brought: List<String>) {
        val names = Renames(renamed)
        fun song(s: Song) = names.song(s)
        fun set(l: SetList) = names.set(l)
        fun patch(p: Patch): Patch =
            p.copy(settings = p.settings.mapValues { (_, v) -> SongBundle.repointValue(v, renamed) })

        // Reads [text], and returns it untouched unless [change] alters the value.
        fun <T> edit(text: String, read: (String) -> T, write: (T) -> String, change: (T) -> T): String {
            val before = read(text)
            val after = change(before)
            return if (after == before) text else write(after)
        }
        fun rewrite(file: File, change: (String) -> String) {
            if (!file.isFile) return
            try {
                val text = file.readText()
                val next = change(text)
                if (next != text) file.writeTextSafely(next)
            } catch (e: Exception) {
                // A file that can't be read or written stays as it was.
            }
        }
        val json = SongStore.json
        for (rel in brought) {
            val file = File(to, rel)
            when {
                rel.startsWith("songs/") && rel.endsWith(".json") ->
                    rewrite(file) { edit(it, SongStore::decode, SongStore::encode, ::song) }
                rel.startsWith("sets/") && rel.endsWith(".${SetStore.EXTENSION}") ->
                    rewrite(file) { edit(it, SetStore::decode, SetStore::encode, ::set) }
                rel.startsWith("patches/") && rel.endsWith(".json") ->
                    rewrite(file) {
                        edit(it, { t -> PatchStore.json.decodeFromString(Patch.serializer(), t) },
                            { p -> PatchStore.json.encodeToString(Patch.serializer(), p) }, ::patch)
                    }
            }
        }
        // This device's own files: the open song, the queued one, the questions and the running set.
        rewrite(SongStore.sessionFile()) { edit(it, SongStore::decode, SongStore::encode, ::song) }
        rewrite(SongStore.queuedFile()) {
            edit(it, { t -> json.decodeFromString(QueuedSession.serializer(), t) },
                { q -> json.encodeToString(QueuedSession.serializer(), q) },
                { q -> q.copy(name = names.songNames[q.name] ?: q.name, song = song(q.song)) })
        }
        rewrite(SongStore.questionsFile()) {
            val list = ListSerializer(Song.serializer())
            edit(it, { t -> json.decodeFromString(list, t) }, { l -> json.encodeToString(list, l) }, { l -> l.map(::song) })
        }
        rewrite(SetStore.sessionFile()) {
            edit(it, { t -> json.decodeFromString(SetSession.serializer(), t) },
                { s -> json.encodeToString(SetSession.serializer(), s) }, { s -> s.copy(list = set(s.list)) })
        }
    }

    /**
     * What a merge renamed ([renamed]: old path to new, relative to the
     * folder), as changes to apply to songs and sets: paths they name, and
     * the names of song and set files that were renamed.
     */
    class Renames(val renamed: Map<String, String>) {
        val songNames: Map<String, String> = renamed.entries
            .filter { it.key.startsWith("songs/") && it.key.endsWith(".json") && it.key.count { c -> c == '/' } == 1 }
            .associate { it.key.removePrefix("songs/").removeSuffix(".json") to it.value.removePrefix("songs/").removeSuffix(".json") }
        val setNames: Map<String, String> = renamed.entries
            .filter { it.key.startsWith("sets/") && it.key.endsWith(".${SetStore.EXTENSION}") }
            .associate { it.key.removePrefix("sets/").removeSuffix(".${SetStore.EXTENSION}") to it.value.removePrefix("sets/").removeSuffix(".${SetStore.EXTENSION}") }

        fun song(s: Song): Song {
            val moved = SongBundle.repoint(s, renamed)
            return songNames[moved.name]?.let { moved.copy(name = it) } ?: moved
        }

        fun set(l: SetList): SetList =
            l.copy(name = setNames[l.name] ?: l.name, songs = l.songs.map { e -> songNames[e.song]?.let { e.copy(song = it) } ?: e })
    }

    /**
     * Makes the songs open in memory (the main one, the queued one and the
     * running set) follow a merge's renames, so the next autosave writes the
     * new paths. Call on the main thread.
     */
    fun repointOpen(renamed: Map<String, String>, main: SongEditor, queue: SongQueue) {
        if (renamed.isEmpty()) return
        val names = Renames(renamed)
        main.rewrite(names::song)
        queue.queued?.let { q ->
            q.editor.rewrite(names::song)
            names.songNames[q.name]?.let { q.name = it }
        }
        queue.set?.let { it.list = names.set(it.list) }
    }
}
