package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/** Translate with a chat app, where the app has a file share or picker; null hides the way. */
val LocalChatTranslate = staticCompositionLocalOf<ChatTranslateModel?> { null }

/**
 * Translate with a chat app under the Translate panel: while the project waits, a card with Import file, Paste the
 * answer (a box + Check), Share (Open folder on the desktop), Copy instructions (with or without the lines) and Cancel;
 * the Fill confirm lists the lines that stay; how it ended = a callout (green done, red refused naming the cue, amber the
 * rest), then Export the lines left while some have no Burmese.
 */
@Composable
internal fun ChatTranslatePanel(model: ChatTranslateModel, dir: String) {
    val all by model.state.collectAsState()
    val open by model.opened.collectAsState()
    val s = all.takeIf { it.dir == dir } ?: ChatTranslateUi()
    val waiting = open?.takeIf { it.dir == dir }?.let { model.waiting(it.project) }
    s.confirm?.let { ChatConfirmDialog(model, it) }
    if (waiting != null) GlassCard(Modifier.testTag("chat-waiting")) {
        GlassCardHeader(My.breakSyllables(tr(UiText.CHAT_WAY)), { GlassRowTile(AfIcons.Fill.Translate, AutoFlowColors.Purple) })
        AfText(My.breakSyllables(tr(UiText.CHAT_WAITING)), Modifier.testTag("chat-waiting-text"))
        // A long film goes out in parts: how many lines this one has and how many come after.
        val counts = remember(dir, waiting) { model.counts(dir, waiting) }
        counts?.takeIf { it.second > it.first }?.let { (n, all) ->
            AfText(My.breakSyllables(tr(UiText.CHAT_PART, "n" to n, "more" to all - n)), Modifier.testTag("chat-part"), muted = true)
        }
        s.path?.takeIf { !model.sharesFiles }?.let { GlassPathBox(it, Modifier.testTag("chat-path")) }
        val paste = s.paste
        if (paste != null) {
            AfTextField(paste, { model.paste(it) }, tr(UiText.CHAT_PASTE_HINT), Modifier.fillMaxWidth().testTag("chat-paste-box"), lines = 6, glass = true)
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.CHAT_CHECK)), { model.checkPaste() }, Modifier.testTag("chat-paste-check"),
                    kind = ButtonKind.Primary, enabled = paste.isNotBlank(), icon = AfIcons.Regular.Check)
                GlassButton(My.breakSyllables(tr(UiText.BACK)), { model.paste(null) }, Modifier.testTag("chat-paste-back"), icon = AfIcons.Regular.Back)
            }
        } else WrapRow {
            GlassButton(My.breakSyllables(tr(UiText.CHAT_IMPORT_FILE)), { model.pickFile() }, Modifier.testTag("chat-import"),
                kind = ButtonKind.Primary, icon = AfIcons.Regular.Upload)
            GlassButton(My.breakSyllables(tr(UiText.CHAT_PASTE)), { model.paste("") }, Modifier.testTag("chat-paste"), icon = AfIcons.Regular.Paperclip)
            if (model.sharesFiles) GlassButton(My.breakSyllables(tr(UiText.SHARE)), { model.share() }, Modifier.testTag("chat-share"), icon = AfIcons.Regular.Share)
            else GlassButton(My.breakSyllables(tr(UiText.OPEN_FOLDER)), { model.openFolder() }, Modifier.testTag("chat-open-folder"), icon = AfIcons.Regular.FolderOpen)
            GlassButton(My.breakSyllables(tr(UiText.CHAT_COPY_BRIEF)), { model.copyInstructions(false) }, Modifier.testTag("chat-copy"), icon = AfIcons.Regular.Copy)
            GlassButton(My.breakSyllables(tr(UiText.CHAT_COPY_ALL)), { model.copyInstructions(true) }, Modifier.testTag("chat-copy-all"), icon = AfIcons.Regular.Copy)
            GlassButton(My.breakSyllables(tr(UiText.CANCEL)), { model.cancel() }, Modifier.testTag("chat-cancel"), icon = AfIcons.Regular.Close)
        }
    }
    s.notice?.let {
        val refused = it.key == UiText.CHAT_REFUSED
        GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else if (refused) AfIcons.Fill.XCircle else AfIcons.Fill.Warn,
            My.breakSyllables(it.text(LocalUiLanguage.current)),
            if (s.ok) AutoFlowColors.Green else if (refused) AutoFlowColors.Failed else AutoFlowColors.Amber, textModifier = Modifier.testTag("chat-notice"))
    }
    // After Fill: the lines still without Burmese (bad ones, or the next part) go out the same way.
    if (waiting == null && s.left > 0 && s.again != null) GlassButton(My.breakSyllables(tr(UiText.CHAT_EXPORT_LEFT, "n" to s.left)), { model.exportLeft() },
        Modifier.testTag("chat-export-left"), kind = ButtonKind.Primary, icon = AfIcons.Regular.Export, small = true)
}

/** Fill: how many lines can be filled, the ones that stay (cue and problem), Back + Fill N lines. */
@Composable
private fun ChatConfirmDialog(model: ChatTranslateModel, c: ChatConfirm) {
    val language = LocalUiLanguage.current
    GlassDialog({ model.back() }, AfIcons.Fill.Translate, AutoFlowColors.Purple, My.breakSyllables(tr(UiText.CHAT_WAY)), Modifier.testTag("chat-confirm")) {
        AfText(My.breakSyllables(tr(UiText.CHAT_CONFIRM, "good" to c.good.size, "n" to c.good.size + c.bad.size)), Modifier.testTag("chat-confirm-facts"))
        if (c.bad.isNotEmpty()) {
            AfText(My.breakSyllables(tr(UiText.CHAT_CONFIRM_REST)), muted = true)
            c.bad.forEach { i ->
                AfText(My.breakSyllables("• " + ChatTranslateModel.issue(i).text(language).replaceFirstChar { it.uppercase() }),
                    Modifier.testTag("chat-bad-${i.cue}"))
            }
        }
        GlassDialogButtons(GlassDialogAction(My.breakSyllables(tr(UiText.BACK)), { model.back() }, icon = AfIcons.Regular.Back, tag = "chat-back"),
            GlassDialogAction(My.breakSyllables(tr(UiText.CHAT_FILL, "n" to c.good.size)), { model.fill() }, ButtonKind.Primary, AfIcons.Regular.Check,
                tag = "chat-fill"))
    }
}
