package com.rm.acidulous.model

import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.io.*
import kotlinx.serialization.Serializable

/**
 * One song in a set: the song file's name (linked, not copied), how it comes
 * in after the song before it, and semitones the set plays it moved by (drum
 * machines stay as they are; the song itself isn't changed). [id] tells two rows of the same song apart.
 */
@Serializable
data class SetEntry(
    val song: String,
    val change: ChangeSettings = ChangeSettings(),
    val transpose: Int = 0,
    val id: String = newId("e"),
) {
    companion object {
        const val TRANSPOSE_MAX = 12
    }
}

/** A set list, kept as a `.acset` file in the sets folder. */
@Serializable
data class SetList(
    val name: String,
    val songs: List<SetEntry> = emptyList(),
    val version: Int = VERSION,
) {
    fun indexOf(entryId: String?): Int = songs.indexOfFirst { it.id == entryId }

    companion object {
        const val VERSION = 1
    }
}

/** The set being played as kept in the session: the list, the row of the open song and the transpose it plays at. */
@Serializable
data class SetSession(val list: SetList, val current: String?, val transpose: Int = 0)

/** Set lists, one `.acset` file each in "sets" beside the songs folder. Named as songs are. */
object SetStore {
    const val EXTENSION = "acset"

    fun encode(set: SetList): String = SongStore.json.encodeToString(SetList.serializer(), set)
    fun decode(text: String): SetList = SongStore.json.decodeFromString(SetList.serializer(), text)

    fun directory(): File = File(EngineAssets.userRoot(), "sets").apply { mkdirs() }

    fun fileFor(name: String): File = File(directory(), "${SongStore.safeName(name)}.$EXTENSION")

    fun save(set: SetList): File = com.rm.acidulous.util.locked(FilesFolder.lock) {
        fileFor(set.name).also { it.writeTextSafely(encode(set)) }
    }

    fun load(name: String): SetList = decode(fileFor(name).readText())

    fun exists(name: String): Boolean = fileFor(name).isFile

    fun delete(name: String): Boolean = fileFor(name).delete()

    fun list(): List<String> =
        directory().listFiles { f -> f.extension == EXTENSION }
            ?.map { it.nameWithoutExtension }
            ?.sorted()
            ?: emptyList()

    fun freeName(wanted: String): String = SongStore.freeName(wanted, ::exists)

    /**
     * Saves [set] under [name] and removes the file it had under its old
     * name, if that's a different file. A case-only rename moves the old
     * file aside first, for a disk that ignores case.
     */
    fun rename(set: SetList, name: String): SetList {
        val old = set.name
        val oldFile = fileFor(old)
        val renamed = set.copy(name = name)
        if (oldFile.isFile && old != name && old.equals(name, ignoreCase = true)) {
            val aside = File(directory(), "${SongStore.safeName(old)}.renaming")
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
     * Song file [old] was renamed [new]: every set that names it follows,
     * a case-only rename too. Sets that can't be read are left alone.
     */
    fun renameSong(old: String, new: String) {
        if (old == new) return
        for (name in list()) {
            val set = runCatching { load(name) }.getOrNull() ?: continue
            if (set.songs.none { it.song == old }) continue
            runCatching { save(set.copy(songs = set.songs.map { if (it.song == old) it.copy(song = new) else it })) }
        }
    }

    /** The set being played, kept beside the session so a restart comes back mid-set. */
    fun sessionFile(): File = File(EngineAssets.localRoot(), "set.json")

    /** Writes the set being played, or removes the file with none. */
    fun saveSession(s: SetSession?) {
        if (s == null) sessionFile().delete()
        else sessionFile().writeTextSafely(SongStore.json.encodeToString(SetSession.serializer(), s))
    }

    fun loadSession(): SetSession? = sessionFile().takeIf { it.isFile }?.let { f ->
        runCatching { SongStore.json.decodeFromString(SetSession.serializer(), f.readText()) }.getOrNull()
    }
}

