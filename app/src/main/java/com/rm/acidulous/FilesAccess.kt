package com.rm.acidulous

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import java.io.File

/** Whether the app may use folders on shared storage: all files access from Android 11, the storage permission before. */
fun hasFilesAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** Whether [dir] is inside one of the app's own folders, which need no permission. */
fun isAppOwn(context: Context, dir: File): Boolean {
    val path = runCatching { dir.canonicalPath }.getOrDefault(dir.path)
    val own = listOfNotNull(context.filesDir, context.cacheDir, context.getExternalFilesDir(null))
    return own.any { path.startsWith(runCatching { it.canonicalPath }.getOrDefault(it.path)) }
}

/**
 * The real folder behind a tree [uri] from the folder picker, or null when it
 * isn't on storage of this device (Drive and other providers hand out
 * documents that aren't files). Internal storage and cards are found by
 * their volume id. File managers in the picker (MiXplorer and the like) use
 * the same "volume:path" ids, so they're taken when the folder is there.
 */
fun treeToPath(context: Context, uri: Uri): File? {
    if (!DocumentsContract.isTreeUri(uri)) return null
    val system = uri.authority == "com.android.externalstorage.documents"
    val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    if (':' !in id) return null
    val volume = id.substringBefore(':')
    val sub = id.substringAfter(':', "").trim('/')
    val root = if (volume == "primary") Environment.getExternalStorageDirectory() else {
        if (volume.isEmpty() || '/' in volume) return null
        val manager = context.getSystemService(StorageManager::class.java)
        val found = if (Build.VERSION.SDK_INT >= 30) manager.storageVolumes.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.directory else null
        found ?: File("/storage/$volume").takeIf { it.isDirectory }
    } ?: return null
    val dir = if (sub.isEmpty()) root else File(root, sub)
    return if (system || dir.isDirectory) dir else null
}
