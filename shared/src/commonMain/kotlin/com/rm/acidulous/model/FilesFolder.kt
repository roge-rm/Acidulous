package com.rm.acidulous.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.engine.EngineSync
import com.rm.acidulous.engine.uniqueIn
import com.rm.acidulous.io.*
import com.rm.acidulous.ui.UiPrefs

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

    /** Whether [dir] is a folder (made if it's missing) that files can be written in. */
    fun usable(dir: File): Boolean {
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
    class Outcome(val copied: Int, val same: Int, val kept: Int, val problem: String? = null)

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
                }
                source.copyTo(target, overwrite = false)
                if (target.length() != source.length()) return Outcome(copied, same, kept, rel)
                copied++
            } catch (e: Exception) {
                return Outcome(copied, same, kept, rel)
            }
            progress(i + 1, files.size)
        }
        for (rel in files) File(from, rel).delete()
        // Deepest first, and a folder with something left in it stays.
        for (rel in dirs.sortedByDescending { it.length }) File(from, rel).delete()
        return Outcome(copied, same, kept)
    }
}
