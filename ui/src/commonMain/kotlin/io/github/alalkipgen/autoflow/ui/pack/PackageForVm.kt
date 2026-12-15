package io.github.alalkipgen.autoflow.ui.pack

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.dubbing.VmStage
import io.github.alalkipgen.autoflow.core.link.LinkUrls
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogAction
import io.github.alalkipgen.autoflow.ui.components.GlassDialogButtons
import io.github.alalkipgen.autoflow.ui.components.GlassIconButton
import io.github.alalkipgen.autoflow.ui.components.GlassSwitchRow
import io.github.alalkipgen.autoflow.ui.components.GlassTextField
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * Package for VM in the Dubbing step bar, on every step: [plan] = the export choices now, [limitMs] = the project's
 * length limit, [doc] = its current lines. Nothing is shown when the app has no [LocalRenderPackages].
 */
@Composable
fun PackageForVmButton(plan: () -> RenderPlan, limitMs: () -> Long, doc: SubtitleDoc?) {
    val model = LocalRenderPackages.current?.takeIf { it.available } ?: return
    var shown by remember { mutableStateOf(false) }
    GlassIconButton(AfIcons.Regular.Box, tr(UiText.PACKAGE_VM), { shown = true }, Modifier.testTag("package-vm"), size = GlassShapes.IconButtonHeader)
    if (shown) PackageForVmDialog(model, plan, model.vmStage(limitMs(), doc)) { shown = false }
}

/**
 * A Config only package whose `render.json` names where the VM run starts ([stage]); the size shows once it is written,
 * then Share (phone) or Open folder (computer).
 */
@Composable
internal fun PackageForVmDialog(model: RenderPackageModel, plan: () -> RenderPlan, stage: VmStage?, onClose: () -> Unit) {
    val all by model.state.collectAsState()
    val open by model.projects.collectAsState()
    val s = all.takeIf { it.dir == open?.dir } ?: RenderPackageUi()
    val title = tr(UiText.PACKAGE_VM)
    GlassDialog(onClose, AfIcons.Fill.Box, AutoFlowColors.Info, My.breakSyllables(title), Modifier.testTag("package-vm-dialog")) {
        AfText(My.breakSyllables(tr(UiText.PACKAGE_VM_HINT)), muted = true)
        AfText(My.breakSyllables(tr(stageText(stage))), Modifier.testTag("package-vm-stage"))
        // Only voices the VM can run: My voice once the owner says the VM has his clip.
        var clip by remember { mutableStateOf(false) }
        if (model.vmMyVoice(stage)) GlassSwitchRow(My.breakSyllables(tr(UiText.PACKAGE_VM_MY_CLIP)), clip, { clip = it }, Modifier.testTag("package-vm-clip"))
        val voice = model.vmVoice(stage, clip)
        voice?.let { GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(it)), AutoFlowColors.Amber, textModifier = Modifier.testTag("package-vm-voice")) }
        // VM render: where the VM gets the video — the project's link, a link pasted here, or a file given with --source.
        var link by remember { mutableStateOf("") }
        val own = model.vmLink()
        val badLink = link.isNotBlank() && LinkUrls.classify(link) == null
        if (model.vmRenders(stage)) {
            if (own != null) AfText(My.breakSyllables(tr(UiText.PACKAGE_VM_FROM_LINK, "link" to own)).replace("/", "/\u200B"), Modifier.testTag("package-vm-link"))
            else {
                AfText(My.breakSyllables(tr(UiText.PACKAGE_VM_VIDEO_HOW)), muted = true)
                GlassTextField(link, { link = it }, tr(UiText.PACKAGE_VM_LINK_HINT), Modifier.fillMaxWidth().testTag("package-vm-link-field"))
                if (badLink) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.LINK_NOT_A_VIDEO)), AutoFlowColors.Amber,
                    textModifier = Modifier.testTag("package-vm-link-bad"))
            }
        }
        if (s.busy) AfText(My.breakSyllables(tr(UiText.PACKAGE_MAKING, "percent" to (s.progress * 100).toInt())), Modifier.testTag("package-vm-busy"))
        s.notice?.let {
            val text = My.breakSyllables(it.text(LocalUiLanguage.current)).replace("/", "/\u200B").replace("\\", "\\\u200B")
            GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, text, if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber,
                textModifier = Modifier.testTag("package-vm-notice"))
        }
        val done = s.zip != null && !s.busy
        val after = when {
            !done -> null
            model.sharesFiles -> GlassDialogAction(tr(UiText.SHARE), { model.share(title) }, icon = AfIcons.Regular.Share, tag = "package-vm-share")
            else -> GlassDialogAction(tr(UiText.OPEN_FOLDER), { model.openFolder() }, icon = AfIcons.Regular.Folder, tag = "package-vm-folder")
        }
        val make = GlassDialogAction(tr(UiText.PACKAGE_VM_MAKE), { model.packForVm(plan(), stage, link.takeIf { own == null }) }, if (done) ButtonKind.Secondary else ButtonKind.Primary,
            AfIcons.Regular.Box, enabled = !s.busy && voice == null && !badLink, tag = "package-vm-make")
        GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), onClose, tag = "package-vm-close"), *listOfNotNull(make, after).toTypedArray())
    }
}

internal fun stageText(stage: VmStage?): UiText = when (stage) {
    VmStage.TRANSCRIBE -> UiText.PACKAGE_VM_TRANSCRIBE
    VmStage.SPEAK -> UiText.PACKAGE_VM_SPEAK
    VmStage.RENDER -> UiText.PACKAGE_VM_RENDER
    null -> UiText.PACKAGE_VM_NOTHING
}
