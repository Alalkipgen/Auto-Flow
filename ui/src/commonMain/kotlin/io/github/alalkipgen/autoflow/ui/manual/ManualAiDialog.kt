package io.github.alalkipgen.autoflow.ui.manual

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.manual.ManualDesk
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * N-14b (D-182; C-5, D-198: always on; Settings → AI → text: Manual): opens when a text step waits on the [desk]. The
 * request to copy into any chatbot, a field for its JSON answer, **Check and save** (kept only when it is one JSON
 * value; the step checks it like an API answer when it runs again), **Clear pasted answers** (a step whose answers keep
 * failing starts over) and Close (the answers stay; the step asks again when it runs again). Nothing is sent from the
 * app: no WebView, no automation of chatbot sites (D-137). [copy] = the host clipboard; false when it failed.
 */
@Composable
fun ManualAiDialog(desk: ManualDesk, copy: (String) -> Boolean) {
    val request = desk.pending.collectAsState().value ?: return
    GlassDialog(desk::dismiss) { ManualAiSurface(request, desk, copy) }
}

@Composable
internal fun ManualAiSurface(request: String, desk: ManualDesk, copy: (String) -> Boolean) {
    var answer by remember(request) { mutableStateOf("") }
    var notJson by remember(request) { mutableStateOf(false) }
    var copied by remember(request) { mutableStateOf(false) }
    GlassDialogSurface(AfIcons.Regular.Copy, AutoFlowColors.Cyan, My.breakSyllables(tr(UiText.MANUAL_AI_TITLE)), Modifier.testTag("manual-ai-dialog"),
        subtitle = My.breakSyllables(tr(UiText.MANUAL_AI_INTRO)), footer = {
            GlassButton(tr(UiText.MANUAL_AI_SAVE), { notJson = desk.paste(answer) is ManualDesk.Paste.NotJson },
                Modifier.fillMaxWidth().testTag("manual-ai-save"), kind = ButtonKind.Primary, enabled = answer.isNotBlank())
            GlassButton(tr(UiText.MANUAL_AI_CLEAR), desk::forget, Modifier.fillMaxWidth().testTag("manual-ai-clear"), icon = AfIcons.Regular.Trash)
            GlassButton(tr(UiText.CLOSE), desk::dismiss, Modifier.fillMaxWidth().testTag("manual-ai-close"), kind = ButtonKind.Text)
        }) {
        GlassJsonBox(request, Modifier.testTag("manual-ai-request"))
        GlassButton(tr(if (copied) UiText.MANUAL_AI_COPIED else UiText.MANUAL_AI_COPY), { copied = copy(request) },
            Modifier.fillMaxWidth().testTag("manual-ai-copy"), icon = AfIcons.Regular.Copy)
        AfTextField(answer, { answer = it; notJson = false }, tr(UiText.MANUAL_AI_PASTE), Modifier.fillMaxWidth().testTag("manual-ai-answer"),
            lines = 4, glass = true, error = notJson)
        if (notJson) AfText(My.breakSyllables(tr(UiText.MANUAL_AI_NOT_JSON)), Modifier.testTag("manual-ai-not-json"), color = AutoFlowColors.Amber,
            type = AfType.Caption)
    }
}
