package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.audio.LevelMeter
import io.github.alalkipgen.autoflow.core.audio.TimingView
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.media.audio.PauseFinder
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * The sound levels behind the timing strip (P11-13, D-160): one window of [file] read as mono [PauseFinder.RATE] Hz PCM
 * into one scratch file of [workDir] → [LevelMeter], one read at a time, the last [KEEP] windows kept in memory (a
 * nudge inside the same whole seconds reads nothing). Null = no ffmpeg, no file, no sound there, or the read failed.
 */
class TimingStrips(private val fs: FileSystem, private val media: MediaTools?, private val workDir: String,
    private val read: (suspend (file: String, window: TimingView.Window) -> FloatArray?)? = null) {
    private data class Key(val file: String, val bytes: Long, val window: TimingView.Window)
    private val mutex = Mutex()
    private val kept = LinkedHashMap<Key, FloatArray?>()

    suspend fun view(file: String, window: TimingView.Window, lines: List<TimingView.Line>): TimingView.View? {
        if (window.lengthMs <= 0) return null
        val levels = mutex.withLock {
            val bytes = runCatching { if (fs.exists(file)) fs.size(file) else -1L }.getOrDefault(-1L)
            if (bytes <= 0) return null
            val key = Key(file, bytes, window)
            if (key in kept) kept[key] else (try { (read ?: ::decode)(file, window) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }).also { kept[key] = it; if (kept.size > KEEP) kept.remove(kept.keys.first()) }
        } ?: return null
        return TimingView.view(window, levels, TimingView.DISPLAY.frameMs, lines)
    }

    private suspend fun decode(file: String, window: TimingView.Window): FloatArray? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        fs.createDirectories(workDir)
        val scratch = joinPath(workDir, SCRATCH)
        fs.writeDurably(scratch, ByteArray(0)) // no output must never show the last window again
        val r = runner.run(listOf(ffmpeg) + AudioMeasure.pcmArgs(file, scratch, (window.startMs / 1000).toInt(),
            ((window.lengthMs + 999) / 1000).toInt(), PauseFinder.RATE), workDir, TIMEOUT_MS, false) {}
        if (r !is ToolExec.Done || r.timedOut || r.exitCode != 0) return null
        val bytes = fs.read(scratch).takeIf { it.size >= 2 } ?: return null
        return LevelMeter(PauseFinder.RATE, TimingView.DISPLAY.frameMs).apply { feed(bytes) }.levels()
    }

    companion object {
        const val KEEP = 24
        const val SCRATCH = "timing-levels.pcm"
        private const val TIMEOUT_MS = 30_000L
    }
}

/** Provided while flag `quality.timingByEye` is on; null hides every timing strip. */
val LocalTimingStrips = staticCompositionLocalOf<TimingStrips?> { null }

/**
 * Timing by eye (P11-13): under a line's times, the sound around it — level bars, the measured speech in green, this
 * line purple, its neighbours as thin marks — so a start or end that misses the speech shows without listening.
 * Read-only: no tap, no drag, no playback. Hidden while the flag is off or there is no [file].
 */
@Composable
internal fun TimingStrip(file: String?, line: TimingView.Line, others: List<TimingView.Line> = emptyList(), totalMs: Long? = null,
    modifier: Modifier = Modifier) {
    val strips = LocalTimingStrips.current ?: return
    if (file == null) return
    val window = TimingView.window(line.startMs, line.endMs, totalMs)
    val lines = listOf(line.copy(current = true)) + others.map { it.copy(current = false) }
    var loading by remember(file, window) { mutableStateOf(true) }
    val view by produceState<TimingView.View?>(null, file, window, lines) {
        try { value = strips.view(file, window, lines) } finally { loading = false }
    }
    val v = view
    val language = LocalUiLanguage.current
    Column(modifier.fillMaxWidth().testTag("timing-strip"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AfText(tr(UiText.TIMING_STRIP), bold = true, size = 12.sp)
        if (v == null || v.floorDb == null) {
            AfText(tr(if (loading) UiText.TIMING_LOADING else UiText.TIMING_UNAVAILABLE), Modifier.testTag("timing-strip-caption"), muted = true, size = 12.sp)
            return@Column
        }
        val notes = timingNotes(v, language)
        Canvas(Modifier.fillMaxWidth().height(48.dp).testTag("timing-strip-ready").semantics {
            contentDescription = (listOf(UiText.TIMING_LEGEND.text(language)) + notes).joinToString(" · ")
        }) {
            val w = size.width
            val h = size.height
            fun x(ms: Long) = v.window.at(ms) * w
            v.lines.filter { it.current }.forEach { drawRect(AutoFlowColors.Purple.copy(alpha = .16f), Offset(x(it.startMs), 0f), Size(x(it.endMs) - x(it.startMs), h)) }
            v.speech.forEach { drawRect(AutoFlowColors.Green.copy(alpha = .55f), Offset(x(it.startMs), h - 6.dp.toPx()), Size(x(it.endMs) - x(it.startMs), 6.dp.toPx())) }
            val bar = w / v.bars.size.coerceAtLeast(1)
            v.bars.forEachIndexed { i, level ->
                val top = (h - 8.dp.toPx()) * level
                if (top > 0f) drawLine(AutoFlowColors.Muted, Offset((i + .5f) * bar, (h - 8.dp.toPx()) - top), Offset((i + .5f) * bar, h - 8.dp.toPx()),
                    minOf(2.dp.toPx(), bar * .7f))
            }
            v.lines.forEach { l ->
                val colour = if (l.current) AutoFlowColors.Purple else AutoFlowColors.Line
                val stroke = if (l.current) 2.dp.toPx() else 1.dp.toPx()
                listOf(l.startMs, l.endMs).filter { it in v.window.startMs..v.window.endMs }.forEach { drawLine(colour, Offset(x(it), 0f), Offset(x(it), h), stroke) }
            }
        }
        AfText(My.breakSyllables(tr(UiText.TIMING_LEGEND)), Modifier.testTag("timing-strip-caption"), muted = true, size = 12.sp)
        notes.forEachIndexed { i, n -> AfText(My.breakSyllables(n), Modifier.testTag("timing-strip-note-$i"), color = AutoFlowColors.WarningText, size = 12.sp) }
    }
}

/** The notes under the strip: no speech under the line, or a start / end at least [TimingView.NOTE_MS] off the speech. */
internal fun timingNotes(v: TimingView.View, language: UiLanguage): List<String> {
    fun s(ms: Long) = (abs(ms) / 100) / 10.0
    if (v.lines.none { it.current }) return emptyList()
    val start = v.startOffsetMs
    val end = v.endOffsetMs
    if (start == null && end == null) return listOf(UiText.TIMING_NO_SOUND.text(language))
    return listOfNotNull(
        start?.takeIf { abs(it) >= TimingView.NOTE_MS }?.let { (if (it > 0) UiText.TIMING_START_LATE else UiText.TIMING_START_EARLY).text(language, "s" to s(it)) },
        end?.takeIf { abs(it) >= TimingView.NOTE_MS }?.let { (if (it > 0) UiText.TIMING_END_LATE else UiText.TIMING_END_EARLY).text(language, "s" to s(it)) },
    )
}
