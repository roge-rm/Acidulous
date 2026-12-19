package com.rm.acidulous.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.AppHost
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.io.File
import com.rm.acidulous.io.absolutePath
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

    fun useDefault() = choose(EngineAssets.localRoot(), toDefault = true)

    private fun choose(dir: File, toDefault: Boolean) {
        val now = EngineAssets.userRoot()
        if (FilesFolder.overlaps(dir, now)) {
            progress = AppStrings.getString(Res.string.files_inside) to true
        } else if (!FilesFolder.usable(dir)) {
            progress = AppStrings.getString(Res.string.files_cant_write, dir.absolutePath) to true
        } else if (FilesFolder.hasFiles(dir)) {
            asking = dir to toDefault
        } else {
            run(dir, toDefault, carry = true)
        }
    }

    /** Switches to [dir]. With [carry], this device's files go in first (merged with what's there). */
    fun run(dir: File, toDefault: Boolean, carry: Boolean) {
        asking = null
        val from = EngineAssets.userRoot()
        scope.launch {
            progress = "" to false
            val result = if (!carry) null else withContext(Dispatchers.Default) {
                FilesFolder.transfer(from, dir) { done, total ->
                    progress = AppStrings.getString(Res.string.files_moving, done, total) to false
                }
            }
            val name = dir.absolutePath
            progress = when {
                result?.problem != null -> AppStrings.getString(Res.string.files_stopped, result.problem)
                else -> {
                    FilesFolder.switchTo(if (toDefault) null else dir)
                    if (result == null) AppStrings.getString(Res.string.files_now_using, name)
                    else AppStrings.getString(Res.string.files_done, name, result.copied, result.same, result.kept)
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
    val pick = rememberOpenFolder { doc -> flow.picked(doc?.let { AppHost.current.filesFolderOf(it) }) }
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

/** The Settings card: where the files are, a button to change it, and one to go back to the default. */
@Composable
internal fun FilesFolderCard(pick: () -> Unit, flow: FilesFlow) {
    WindowCard(stringResource(Res.string.settings_files_folder)) {
        Text(EngineAssets.userRoot().absolutePath, fontSize = 12.sp, color = Acid.colors.textHi)
        val custom = UiPrefs.filesFolder != null
        val labels = listOf(stringResource(Res.string.settings_files_change)) +
            if (custom) listOf(stringResource(Res.string.settings_files_default)) else emptyList()
        SwitchGrid("", labels, -1, columns = labels.size) { if (it == 0) pick() else flow.useDefault() }
    }
}
