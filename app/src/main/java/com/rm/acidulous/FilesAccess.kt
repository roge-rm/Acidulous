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
 * their volume id.
 */
fun treeToPath(context: Context, uri: Uri): File? {
    if (!DocumentsContract.isTreeUri(uri) || uri.authority != "com.android.externalstorage.documents") return null
    val id = DocumentsContract.getTreeDocumentId(uri)
    val volume = id.substringBefore(':')
    val sub = id.substringAfter(':', "")
    val root = if (volume == "primary") Environment.getExternalStorageDirectory() else {
        val manager = context.getSystemService(StorageManager::class.java)
        val found = if (Build.VERSION.SDK_INT >= 30) manager.storageVolumes.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.directory else null
        found ?: File("/storage/$volume").takeIf { it.isDirectory }
    } ?: return null
    return if (sub.isEmpty()) root else File(root, sub)
}
