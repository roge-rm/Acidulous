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
        // A missing folder isn't made at start: it may be a drive or sync that isn't there yet.
        if (usable(dir, create = false)) EngineAssets.useRoot(dir) else unusable = path
    }

    /** Whether the platform lets the app use [dir] at all. Android says no to shared storage once the all files permission is taken away. */
    var permits: (File) -> Boolean = { true }

    /** Whether [dir] is a folder (made if it's missing and [create]) that files can be written in. */
    fun usable(dir: File, create: Boolean = true): Boolean {
        if (!permits(dir)) return false
        if (!dir.isDirectory && !(create && dir.mkdirs())) return false
        val probe = File(dir, ".acidulous-probe")
        return runCatching { probe.writeText("x"); probe.delete(); true }.getOrDefault(false)
    }

    /** Whether [dir] already holds songs, patches or other files of ours. */
    fun hasFiles(dir: File): Boolean =
        FOLDERS.any { name -> File(dir, name).let { it.isDirectory && it.list()?.isNotEmpty() == true } }

    /** Held while files move and the folder switches, and by every save into the user folder, so none lands in the old one. */
    val lock = Any()

    private val holdLock = Any()
    private var holds = 0

    /**
     * Runs a write into the user folder that takes a while (a file decoded
     * into it, an import) so a folder change is refused until it's done.
     * Short writes use [writing] instead.
     */
    inline fun <T> holding(block: () -> T): T {
        enter()
        try { return block() } finally { leave() }
    }

    @PublishedApi internal fun enter() { com.rm.acidulous.util.locked(holdLock) { holds++ } }
    @PublishedApi internal fun leave() { com.rm.acidulous.util.locked(holdLock) { holds-- } }

    /** A short write into the user folder, waiting for a folder change in progress, so it lands in the folder that stays. */
    inline fun <T> writing(block: () -> T): T = com.rm.acidulous.util.locked(lock, block)

    /** Whether something is writing into the folder for a long time: a recording, a capture or an import. A change waits for it. */
    fun busy(): Boolean = com.rm.acidulous.util.locked(holdLock) { holds > 0 } ||
        com.rm.acidulous.engine.NativeEngine.capturing || com.rm.acidulous.engine.NativeEngine.setRecording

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
        /** Links that weren't followed, so they were left where they are. */
        val skipped: List<String> = emptyList(),
        /** Files that were kept under a new name: old path to new, both relative to the folder. */
        val renamed: Map<String, String> = emptyMap(),
        /** The paths in the target folder of every file that was copied in. */
        val brought: List<String> = emptyList(),
    )

    /** What [scan] found under a folder, as paths relative to it. */
    private class Found(val files: ArrayList<String> = ArrayList(), val dirs: ArrayList<String> = ArrayList(), val skipped: ArrayList<String> = ArrayList(),
        /** Links to a file inside the folder: the link's path to the path it points at, both relative to the folder. */
        val links: LinkedHashMap<String, String> = LinkedHashMap())

    /**
     * The files and folders under [from] that aren't per-device. Links to
     * folders aren't entered, and a link to a file is only taken if the file
     * is inside [from]; any other link is listed in `skipped`.
     */
    private fun scan(from: File): Found {
        val found = Found()
        val base = from.canonicalFile.path
        fun visit(dir: File, rel: String) {
            for (entry in dir.listFiles() ?: emptyArray()) {
                if (rel.isEmpty() && entry.name in LOCAL) continue
                val path = if (rel.isEmpty()) entry.name else "$rel/${entry.name}"
                when {
                    entry.isSymbolicLink ->
                        if (entry.isFile && entry.canonicalFile.path.startsWith(base + FILE_SEPARATOR)) {
                            found.links[path] = entry.canonicalFile.path.removePrefix(base + FILE_SEPARATOR).replace(FILE_SEPARATOR, "/")
                        } else found.skipped += path
                    entry.isDirectory -> { found.dirs += path; visit(entry, path) }
                    entry.isFile -> found.files += path
                }
            }
        }
        visit(from, "")
        return found
    }

    /**
     * Copies every file under [from] that isn't per-device into [to] and
     * checks each copy by size. A file already there with the same content is
     * skipped. One with the same name and different content keeps both: the
     * new one gets a name from [uniqueIn]. Then [beforeDelete] runs (the
     * caller switches folder there), and with [deleteOriginals] the originals
     * go. Nothing is deleted if anything failed. [progress] gets files done
     * and the total. Run it off the main thread.
     */
    fun transfer(
        from: File, to: File, deleteOriginals: Boolean = true, beforeDelete: () -> Unit = {},
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Outcome {
        val found = try { scan(from) } catch (e: Exception) { return Outcome(0, 0, 0, from.path) }
        val files = found.files
        var copied = 0
        var same = 0
        var kept = 0
        val renamed = LinkedHashMap<String, String>()
        val brought = ArrayList<String>()
        progress(0, files.size)
        for ((i, rel) in files.withIndex()) {
            try {
                val source = File(from, rel)
                var target = File(to, rel)
                var targetRel = rel
                target.parentFile?.mkdirs()
                if (target.exists()) {
                    if (target.sameContent(source)) {
                        same++
                        progress(i + 1, files.size)
                        continue
                    }
                    val dir = target.parentFile ?: to
                    val name = uniqueIn(dir, target.name)
                    target = File(dir, name)
                    targetRel = rel.substringBeforeLast('/', "").let { if (it.isEmpty()) name else "$it/$name" }
                    kept++
                    renamed[rel] = targetRel
                }
                source.copyTo(target, overwrite = false)
                if (target.length() != source.length()) return Outcome(copied, same, kept, rel, found.skipped)
                copied++
                brought += targetRel
            } catch (e: Exception) {
                return Outcome(copied, same, kept, rel, found.skipped)
            }
            progress(i + 1, files.size)
        }
        // A link inside the folder is made again pointing at the same file; where links can't be made the file is copied.
        for ((rel, targetRel) in found.links) {
            try {
                val link = File(to, rel)
                if (link.exists()) continue
                link.parentFile?.mkdirs()
                val up = "../".repeat(rel.count { it == '/' })
                if (!link.makeLink(up + (renamed[targetRel] ?: targetRel))) {
                    File(from, rel).copyTo(link, overwrite = false)
                    copied++
                    brought += rel
                }
            } catch (e: Exception) {
                return Outcome(copied, same, kept, rel, found.skipped)
            }
        }
        try {
            if (renamed.isNotEmpty()) repointRenamed(to, renamed, brought)
            beforeDelete()
        } catch (e: Exception) {
            return Outcome(copied, same, kept, to.path, found.skipped)
        }
        if (deleteOriginals) {
            for (rel in files) File(from, rel).delete()
            for (rel in found.links.keys) File(from, rel).delete()
            // Deepest first, and a folder with something left in it stays.
            for (rel in found.dirs.sortedByDescending { it.length }) File(from, rel).delete()
        }
        return Outcome(copied, same, kept, null, found.skipped, renamed, brought)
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
        fun patch(p: Patch) = names.patch(p)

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
            val own = rel in renamed.values
            val stem = file.nameWithoutExtension
            when {
                // A file that was renamed takes its new name inside too, so the next save is to its own file.
                rel.startsWith("songs/") && rel.endsWith(".json") ->
                    rewrite(file) { edit(it, SongStore::decode, SongStore::encode) { s -> song(s).let { m -> if (own) m.copy(name = stem) else m } } }
                rel.startsWith("sets/") && rel.endsWith(".${SetStore.EXTENSION}") ->
                    rewrite(file) { edit(it, SetStore::decode, SetStore::encode) { l -> set(l).let { m -> if (own) m.copy(name = stem) else m } } }
                rel.startsWith("patches/") && rel.endsWith(".json") ->
                    rewrite(file) {
                        edit(it, { t -> PatchStore.json.decodeFromString(Patch.serializer(), t) },
                            { p -> PatchStore.json.encodeToString(Patch.serializer(), p) }) { p -> patch(p).let { m -> if (own) m.copy(name = stem) else m } }
                    }
            }
        }
        // This device's own files: the open song, the queued one, the questions and the running set.
        rewrite(SongStore.sessionFile()) { edit(it, SongStore::decode, SongStore::encode, ::song) }
        rewrite(SongStore.queuedFile()) {
            edit(it, { t -> json.decodeFromString(QueuedSession.serializer(), t) },
                { q -> json.encodeToString(QueuedSession.serializer(), q) },
                { q -> q.copy(name = names.songName(q.name) ?: q.name, song = song(q.song)) })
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

        /** The new name of the song named [name], whose file was renamed, or null. File names are what was renamed, so the lookup is by the name's file form. */
        fun songName(name: String): String? = songNames[SongStore.safeName(name)]

        fun setName(name: String): String? = setNames[SongStore.safeName(name)]

        fun song(s: Song): Song {
            val moved = SongBundle.repoint(s, renamed)
            return songName(moved.name)?.let { moved.copy(name = it) } ?: moved
        }

        fun set(l: SetList): SetList =
            l.copy(name = setName(l.name) ?: l.name, songs = l.songs.map { e -> songName(e.song)?.let { e.copy(song = it) } ?: e })

        /** The patch with the paths its settings and inserts name moved to their new files. */
        fun patch(p: Patch): Patch = p.copy(
            settings = p.settings.mapValues { (_, v) -> SongBundle.repointValue(v, renamed) },
            inserts = p.inserts.map { SongBundle.repointSlot(it, renamed) },
        )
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
        queue.otherCopy?.let { q ->
            q.editor.rewrite(names::song)
            names.songName(q.name)?.let { q.name = it }
        }
        queue.set?.let { it.list = names.set(it.list) }
    }
}
