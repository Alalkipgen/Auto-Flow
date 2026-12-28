package io.github.alalkipgen.autoflow.ui.link

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogSurface
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.GlassProgress
import io.github.alalkipgen.autoflow.ui.components.GlassSwitchRow
import io.github.alalkipgen.autoflow.ui.components.GlassTextField
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.ondevice.sizeText
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The link dialog (docs/specs/link-import.md), mounted once for the whole app: a link field, the rights switch,
 * **Look up** and **Pick a file**; then the found quality and size with **Download**, the download's progress, or why
 * it failed with the advice to download it another way and import the file.
 */
@Composable
fun LinkDialog(host: LinkDialogHost) {
    DisposableEffect(host) { host.attach(); onDispose { host.detach() } }
    val s = host.state.collectAsState().value ?: return
    GlassDialog(host::cancel) { LinkSurface(s, host) }
}

@Composable
internal fun LinkSurface(s: LinkDialogState, host: LinkDialogHost) {
    val busy = s.step == LinkStep.Looking || s.step is LinkStep.Downloading
    GlassDialogSurface(AfIcons.Regular.Globe, AutoFlowColors.Cyan, My.breakSyllables(s.title), Modifier.testTag("link-dialog"),
        subtitle = My.breakSyllables(tr(UiText.LINK_HINT)), footer = {
            when (val step = s.step) {
                is LinkStep.Found -> GlassButton(tr(UiText.LINK_DOWNLOAD), host::download, Modifier.fillMaxWidth().testTag("link-download"),
                    kind = ButtonKind.Primary, icon = AfIcons.Regular.DownloadSimple)
                is LinkStep.Failed -> GlassButton(tr(UiText.LINK_TRY_AGAIN), host::look, Modifier.fillMaxWidth().testTag("link-again"),
                    kind = ButtonKind.Primary, enabled = s.canLook && step.reason != LinkFailure.STOPPED)
                LinkStep.Enter -> GlassButton(tr(UiText.LINK_LOOK), host::look, Modifier.fillMaxWidth().testTag("link-look"),
                    kind = ButtonKind.Primary, enabled = s.canLook)
                else -> Unit
            }
            if (!busy) GlassButton(tr(UiText.LINK_PICK_FILE), host::pickFile, Modifier.fillMaxWidth().testTag("link-pick-file"),
                icon = AfIcons.Regular.FolderOpen)
            GlassButton(tr(UiText.CANCEL), host::cancel, Modifier.fillMaxWidth().testTag("link-cancel"), kind = ButtonKind.Text)
        }) {
        GlassTextField(s.text, host::edit, tr(UiText.LINK_FIELD), Modifier.fillMaxWidth().testTag("link-field"))
        GlassSwitchRow(My.breakSyllables(tr(UiText.LINK_RIGHTS)), s.rights, host::rights, Modifier.testTag("link-rights"), enabled = !busy)
        when (val step = s.step) {
            LinkStep.Enter -> Unit
            LinkStep.Looking -> {
                AfText(tr(UiText.LINK_LOOKING), Modifier.testTag("link-looking"), muted = true)
                GlassProgress(null)
            }
            is LinkStep.Found -> {
                step.look.found.title?.takeIf { it.isNotBlank() }?.let { AfText(it, Modifier.testTag("link-title"), bold = true, maxLines = 2, ellipsis = true) }
                val choice = step.choice
                val choices = step.look.found.choices
                if (choices.size > 1) WrapRow(Modifier.testTag("link-qualities")) {
                    choices.forEach { c ->
                        GlassFilterChip(quality(c), c.offer.height == choice.offer.height, { host.quality(c) },
                            Modifier.testTag("link-quality-${quality(c)}"))
                    }
                }
                val size = choice.bytes?.let(::sizeText) ?: tr(UiText.LINK_SIZE_UNKNOWN)
                AfText(tr(UiText.LINK_FOUND, "quality" to quality(choice), "size" to size), Modifier.testTag("link-found"))
            }
            is LinkStep.Downloading -> {
                val finishing = step.total > 0 && step.done >= step.total
                val text = when {
                    finishing -> tr(UiText.LINK_FINISHING)
                    step.total > 0 -> tr(UiText.LINK_DOWNLOADING, "percent" to (step.done * 100 / step.total))
                    else -> tr(UiText.LINK_DOWNLOADED_SO_FAR, "size" to sizeText(step.done))
                }
                AfText(My.breakSyllables(text), Modifier.testTag("link-downloading"), muted = true)
                GlassProgress(if (step.total > 0 && !finishing) (step.done.toFloat() / step.total).coerceIn(0f, 1f) else null)
            }
            is LinkStep.Failed -> {
                val language = LocalUiLanguage.current
                val site = step.status?.let { if (language == UiLanguage.BURMESE) it.messageMy.ifBlank { it.messageEn } else it.messageEn.ifBlank { it.messageMy } }
                val reason = step.needBytes?.let { tr(UiText.LINK_NEEDS_SPACE, "size" to sizeText(it)) } ?: tr(failureText(step.reason))
                GlassCallout(AfIcons.Regular.Info, My.breakSyllables(listOfNotNull(reason, site?.takeIf { it.isNotBlank() }).joinToString("\n")),
                    AutoFlowColors.Amber, Modifier.testTag("link-failed"))
                if (step.reason != LinkFailure.NOT_A_VIDEO) AfText(My.breakSyllables(tr(UiText.LINK_OTHER_WAY)), Modifier.testTag("link-other-way"),
                    muted = true, type = AfType.Caption)
            }
        }
    }
}

private fun quality(choice: LinkChoice): String = choice.offer.height?.let { "${it}p" } ?: choice.container.uppercase()

/** Why a link failed, as the dialog says it. */
fun failureText(reason: LinkFailure): UiText = when (reason) {
    LinkFailure.NOT_A_VIDEO -> UiText.LINK_NOT_A_VIDEO
    LinkFailure.PRIVATE -> UiText.LINK_PRIVATE
    LinkFailure.SIGN_IN -> UiText.LINK_SIGN_IN
    LinkFailure.REGION -> UiText.LINK_REGION
    LinkFailure.NO_FILE -> UiText.LINK_NO_FILE
    LinkFailure.STOPPED -> UiText.LINK_STOPPED
    LinkFailure.CHANGED -> UiText.LINK_CHANGED
    LinkFailure.NETWORK -> UiText.LINK_NETWORK
    LinkFailure.NO_SPACE -> UiText.LINK_NO_SPACE
}
