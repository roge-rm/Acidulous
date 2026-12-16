package com.rm.acidulous.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rm.acidulous.AppHost
import com.rm.acidulous.Doc
import com.rm.acidulous.engine.EngineAssets
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.io.*
import com.rm.acidulous.model.SetRecording
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.ui.theme.AcidText
import com.rm.acidulous.util.fileStamp

/**
 * Recording the set: what's heard, after the set limiter, to one WAV in the
 * user folder's recordings, until stopped. The engine writes it on its own
 * thread and it runs through song changes, drops and stops. Main thread only.
 */
object SetRecorder {
    /** The file being written, or null when not recording. */
    var file by mutableStateOf<File?>(null)
        private set

    /** The last recording, for the notice after a stop, or why it couldn't start. */
    var notice by mutableStateOf<Notice?>(null)

    val recording: Boolean get() = file != null

    sealed class Notice {
        data class Done(val file: File, val seconds: Float, val peak: Float, val bits: Int, val gap: Boolean) : Notice()
        data class Failed(val error: String) : Notice()
    }

    fun folder(): File = File(EngineAssets.userRoot(), SetRecording.FOLDER).apply { mkdirs() }

    fun start() {
        if (recording) return
        val dir = folder()
        val name = SetRecording.fileName(fileStamp(com.rm.acidulous.util.System.currentTimeMillis())) { File(dir, it).exists() }
        val target = File(dir, name)
        val error = NativeEngine.startSetRecording(target.absolutePath)
        if (error.isNotEmpty()) {
            notice = Notice.Failed(error)
            return
        }
        file = target
    }

    fun stop() {
        val f = file ?: return
        NativeEngine.stopSetRecording()
        file = null
        val frames = NativeEngine.setRecordedFrames
        notice = Notice.Done(f, frames / 48000f, NativeEngine.setRecordedPeak, UiPrefs.recordBits, NativeEngine.setRecordingGap)
    }

    fun toggle() = if (recording) stop() else start()

    /**
     * Puts right the header of any set recording left short by an app that
     * was killed while recording. Call at start, before anything records,
     * off the main thread. The file being recorded now is left alone.
     */
    fun repairAll() {
        val files = File(EngineAssets.userRoot(), SetRecording.FOLDER).listFiles { SetRecording.isSetFile(it.name) } ?: return
        val now = file?.name
        for (f in files) {
            if (f.name == now) continue
            try {
                SetRecording.repairedHeader(f.readHead(SetRecording.HEADER), f.length())?.let { f.writeAt(0, it) }
            } catch (_: Exception) {
                // A file that can't be read or written stays as it is.
            }
        }
    }

    /** The share sheet with the recording. On a desktop, its folder, without copying an hour of audio. */
    fun share(f: File) {
        if (AppHost.current.onDesktop) AppHost.current.share(listOf(Doc(f)), "audio/wav", f.name)
        else AppHost.current.shareFile(f, "audio/wav", f.name)
    }
}

/** The record button for the set, with its running time while it records. */
@Composable
fun SetRecordButton(modifier: Modifier = Modifier) {
    val c = Acid.colors
    val on = SetRecorder.recording
    var frames by remember { mutableLongStateOf(0L) }
    LaunchedEffect(on) {
        frames = 0L
        while (on) {
            frames = NativeEngine.setRecordedFrames
            kotlinx.coroutines.delay(250)
        }
    }
    val said = stringResource(if (on) Res.string.set_record_stop else Res.string.set_record)
    Row(
        modifier.clip(RoundedCornerShape(4.dp))
            .background(if (on) c.red.copy(alpha = 0.25f) else c.raised)
            .clickable(role = Role.Button, onClickLabel = said) { SetRecorder.toggle() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) c.red else c.textDim))
        Text(
            if (on) SetRecording.clock(frames) else stringResource(Res.string.set_record_short),
            color = if (on) c.red else c.textMid, fontSize = AcidText.label, maxLines = 1,
            fontFamily = if (on) FontFamily.Monospace else null,
        )
    }
}

/** What a set recording made, or why it couldn't start. Shown on whichever screen is up. */
@Composable
fun SetRecordingNotice() {
    when (val n = SetRecorder.notice) {
        null -> Unit
        is SetRecorder.Notice.Failed -> PlainDialog(
            title = stringResource(Res.string.set_record),
            onDismiss = { SetRecorder.notice = null },
            dismissLabel = stringResource(Res.string.done),
        ) {
            Text(stringResource(Res.string.set_record_failed, n.error), color = Acid.colors.red, fontSize = AcidText.body)
        }
        is SetRecorder.Notice.Done -> PlainDialog(
            title = stringResource(Res.string.set_recorded),
            onDismiss = { SetRecorder.notice = null },
            dismissLabel = stringResource(Res.string.done),
            confirmLabel = stringResource(Res.string.export_share),
            onConfirm = { SetRecorder.share(n.file) },
            spacing = 8.dp,
        ) {
            Readout(n.file.name, good = true)
            Readout(
                stringResource(
                    Res.string.export_done, n.seconds, "wav",
                    if (n.bits == 32) stringResource(Res.string.export_bit_float) else stringResource(Res.string.export_bit, n.bits),
                    n.peak,
                ),
            )
            if (n.gap) Text(stringResource(Res.string.set_record_gap), color = Acid.colors.red, fontSize = AcidText.body)
        }
    }
}
