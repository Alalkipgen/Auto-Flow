package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.media.render.RenderResult
import io.github.alalkipgen.autoflow.media.render.SyncCheck
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/** Sync check: the warning under a finished export whose record says the picture and the sound may be out of step. */
internal object SyncWarnings {
    /** The warning for [check]; null when it passed or there was none. */
    fun notice(check: SyncCheck?): UiNotice? = check?.takeIf { it.warns }?.let { c ->
        // The ends right and only a drift probe off: say how far inside, not the (right) counts.
        if (c.endsOk) return@let UiNotice(UiText.SYNC_CHECK_DRIFT, "driftMs" to (c.maxDriftMs ?: 0L))
        UiNotice(UiText.SYNC_CHECK_WARN, "frames" to c.frames, "expected" to c.expectedFrames, "audio" to sec(c.audioMs ?: c.totalMs),
            "total" to sec(c.totalMs), "diffMs" to (c.startDiffMs ?: 0L))
    }

    /** The warning recorded beside the finished video at [output]; null without one. */
    fun read(fs: FileSystem, output: String): UiNotice? = notice(runCatching { RenderResult.read(fs, output) }.getOrNull()?.syncCheck)

    private fun sec(ms: Long): String = "${ms / 1000}.${(ms % 1000 / 100)}"
}

/** [notice] as an amber callout ([glass]) or an amber line; nothing when null. */
@Composable
internal fun SyncWarning(notice: UiNotice?, tag: String, glass: Boolean = true) {
    val text = notice?.text(LocalUiLanguage.current) ?: return
    if (glass) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(text), AutoFlowColors.Amber, textModifier = Modifier.testTag(tag))
    else AfText(text, Modifier.testTag(tag), color = AutoFlowColors.Amber)
}
