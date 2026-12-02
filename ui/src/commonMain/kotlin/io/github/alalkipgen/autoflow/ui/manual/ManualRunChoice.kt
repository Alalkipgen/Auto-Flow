package io.github.alalkipgen.autoflow.ui.manual

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.GlassSwitchRow
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr

/**
 * C-5 (D-198): Manual AI can be offered — the Manual AI dialog is mounted ([ManualAiDialog]) — and whether Settings → AI
 * already sends every text step to Manual ([always]). Null = not offered (no desk).
 */
data class ManualAiOffer(val always: Boolean)

val LocalManualAi = staticCompositionLocalOf<ManualAiOffer?> { null }

/** True when this card may offer Manual AI for its run: offered, and Settings does not send everything to Manual already. */
@Composable
internal fun manualRunOffered(): Boolean = LocalManualAi.current?.always == false

/**
 * C-5: on a text AI confirm card, "Manual AI: copy each request, paste the answer — free" for this run only (the
 * Settings service stays). On: what happens next. With Manual in Settings: one muted line instead (nothing is sent).
 */
@Composable
internal fun ManualRunSwitch(on: Boolean, onChange: (Boolean) -> Unit, tag: String) {
    val offer = LocalManualAi.current ?: return
    if (offer.always) {
        AfText(My.breakSyllables(tr(UiText.MANUAL_RUN_SETTINGS)), Modifier.testTag("$tag-settings"), muted = true, size = 12.sp)
        return
    }
    GlassSwitchRow(My.breakSyllables(tr(UiText.MANUAL_RUN)), on, onChange,
        Modifier.testTag(tag).semantics { stateDescription = if (on) "on" else "off" })
    if (on) AfText(My.breakSyllables(tr(UiText.MANUAL_RUN_HINT)), Modifier.testTag("$tag-hint"), muted = true, size = 12.sp)
}
