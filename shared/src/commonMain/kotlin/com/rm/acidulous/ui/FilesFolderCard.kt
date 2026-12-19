package com.rm.acidulous.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.AppHost
import com.rm.acidulous.AppState
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.io.File
import com.rm.acidulous.io.absolutePath
import com.rm.acidulous.io.canonicalFile
import com.rm.acidulous.io.path
import com.rm.acidulous.model.FilesFolder
import com.rm.acidulous.rememberOpenFolder
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Settings steps for changing the files folder: pick a folder, ask what
 * to do if it already has files, move or merge, and say how it went. Held
 * above the settings pages, since a page is composed more than once.
 */
internal class FilesFlow(private val scope: CoroutineScope) {
    /** The folder picked that has files already, and whether it's the default one coming back. */
    var asking by mutableStateOf<Pair<File, Boolean>?>(null)
    /** What the progress window says, and whether the work is over. */
    var progress by mutableStateOf<Pair<String, Boolean>?>(null)

    /** Called with the folder from the picker. */
    fun picked(dir: File?) {
        dir ?: return
        choose(dir, toDefault = false)
    }

    /** The "change…" button: gets the storage permission first where it's needed, then opens [pick]. */
    fun change(pick: () -> Unit) {
        val host = AppHost.current
        if (host.filesAccess) pick() else host.askFilesAccess(pick)
    }

    /** The picked folder isn't on this device's own storage. */
    fun notLocal() {
        progress = AppStrings.getString(Res.string.files_not_local) to true
    }

    /** Back to the app's own folder. If it's already in use (the chosen one couldn't be at start), only the setting is cleared. */
    fun useDefault() {
        if (EngineAssets.chosenRoot() == null) {
            FilesFolder.switchTo(null)
            progress = AppStrings.getString(Res.string.files_now_using, EngineAssets.userRoot().absolutePath) to true
        } else {
            choose(EngineAssets.localRoot(), toDefault = true)
        }
    }

    private fun choose(dir: File, toDefault: Boolean) {
        if (SetRecorder.recording || FilesFolder.busy()) {
            progress = AppStrings.getString(Res.string.files_recording) to true
            return
        }
        scope.launch {
            val now = EngineAssets.userRoot()
            // Folder checks read the disk, so not on the main thread.
            val check = withContext(Dispatchers.Default) {
                when {
                    FilesFolder.overlaps(dir, now) -> 0
                    !FilesFolder.usable(dir) -> 1
                    FilesFolder.hasFiles(dir) -> 2
                    else -> 3
                }
            }
            when (check) {
                0 -> progress = AppStrings.getString(Res.string.files_inside) to true
                1 -> progress = AppStrings.getString(Res.string.files_cant_write, dir.absolutePath) to true
                2 -> asking = dir to toDefault
                else -> run(dir, toDefault, carry = true)
            }
        }
    }

    /**
     * Switches to [dir]. With [carry], this device's files are copied in
     * first (merged with what's there). They are only deleted from the old
     * folder when it's the app's own: a chosen folder may be shared with
     * other devices. The setting is saved after the copies are checked and
     * before anything is deleted, and saves wait until it's done.
     */
    fun run(dir: File, toDefault: Boolean, carry: Boolean) {
        asking = null
        val from = EngineAssets.userRoot()
        val fromOwn = from.canonicalFile.path == EngineAssets.localRoot().canonicalFile.path
        val target = if (toDefault) null else dir
        scope.launch {
            progress = "" to false
            val result = withContext(Dispatchers.Default) {
                com.rm.acidulous.util.locked(FilesFolder.lock) {
                    if (carry) {
                        FilesFolder.transfer(from, dir, deleteOriginals = fromOwn, beforeDelete = { FilesFolder.switchTo(target) }) { done, total ->
                            progress = AppStrings.getString(Res.string.files_moving, done, total) to false
                        }
                    } else {
                        FilesFolder.switchTo(target)
                        null
                    }
                }
            }
            val name = dir.absolutePath
            progress = when {
                result?.problem != null -> AppStrings.getString(Res.string.files_stopped, result.problem)
                else -> {
                    if (result != null) FilesFolder.repointOpen(result.renamed, AppState.editor, AppState.queue)
                    val skipped = result?.skipped?.size ?: 0
                    val line = if (result == null) AppStrings.getString(Res.string.files_now_using, name)
                    else AppStrings.getString(Res.string.files_done, name, result.copied, result.same, result.kept)
                    if (skipped > 0) line + " " + AppStrings.getString(Res.string.files_skipped, skipped) else line
                }
            } to true
        }
    }
}

/** The flow and its folder picker, which has to be made where it's composed. */
@Composable
internal fun rememberFilesFlow(): Pair<FilesFlow, () -> Unit> {
    val scope = rememberCoroutineScope()
    val flow = remember { FilesFlow(scope) }
    val pick = rememberOpenFolder { doc ->
        val dir = doc?.let { AppHost.current.filesFolderOf(it) }
        if (doc != null && dir == null) flow.notLocal() else flow.picked(dir)
    }
    return flow to pick
}

/** The windows of [flow]: what to do with a folder that has files, and the progress. */
@Composable
internal fun FilesFlowWindows(flow: FilesFlow) {
    flow.asking?.let { (dir, toDefault) ->
        PlainDialog(title = stringResource(Res.string.files_ask_title), onDismiss = { flow.asking = null }, spacing = 6.dp) {
            Text(dir.absolutePath, fontSize = 13.sp, color = Acid.colors.textDim)
            DialogRow(mark = "·", name = stringResource(Res.string.files_ask_merge)) { flow.run(dir, toDefault, carry = true) }
            DialogRow(mark = "·", name = stringResource(Res.string.files_ask_use)) { flow.run(dir, toDefault, carry = false) }
        }
    }
    flow.progress?.let { (text, over) ->
        PlainDialog(
            title = stringResource(Res.string.settings_files_folder),
            onDismiss = { if (over) flow.progress = null },
            dismissLabel = stringResource(Res.string.done),
        ) {
            Text(text, fontSize = 13.sp, color = Acid.colors.textHi)
        }
    }
}

/** The Settings card: the folder, cut at the start when long (tap for all of it), a button to change it, and one to go back to the default. */
@Composable
internal fun FilesFolderCard(pick: () -> Unit, flow: FilesFlow) {
    WindowCard(stringResource(Res.string.settings_files_folder)) {
        val path = EngineAssets.userRoot().absolutePath
        val shown = if (path.length > MAX_SHOWN) "…" + path.takeLast(MAX_SHOWN - 1) else path
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                shown, fontSize = 12.sp, color = Acid.colors.textHi, maxLines = 2,
                modifier = Modifier.weight(1f).clickable { flow.progress = path to true },
            )
            ButtonSquare("", stringResource(Res.string.settings_files_change), false) { flow.change(pick) }
            if (UiPrefs.filesFolder != null) ButtonSquare("", stringResource(Res.string.settings_files_default), false) { flow.useDefault() }
        }
    }
}

private const val MAX_SHOWN = 40
