package io.github.alalkipgen.autoflow.ui.pack

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.components.CardTile
import io.github.alalkipgen.autoflow.ui.components.JobCard
import io.github.alalkipgen.autoflow.ui.components.StudioStatus
import io.github.alalkipgen.autoflow.ui.components.SectionCard
import io.github.alalkipgen.autoflow.ui.components.InfoParagraph
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogAction
import io.github.alalkipgen.autoflow.ui.components.GlassDialogButtons
import io.github.alalkipgen.autoflow.ui.projects.PackageOver
import io.github.alalkipgen.autoflow.ui.projects.PackageVideos
import androidx.compose.ui.unit.sp

/**
 * "Render package" on every export screen — only the files the render needs, in one zip, to open in
 * Auto Flow elsewhere or to render on a Linux server (`AutoFlow --render <zip>`). [plan] = this screen's choices now,
 * for the open project.
 * Nothing is shown when the app has no [LocalRenderPackages].
 */
@Composable
fun RenderPackageCard(plan: () -> RenderPlan, modifier: Modifier = Modifier, tile: CardTile? = null) {
    val model = LocalRenderPackages.current?.takeIf { it.available } ?: return
    val all by model.state.collectAsState()
    val open by model.projects.collectAsState()
    val s = all.takeIf { it.dir == open?.dir } ?: RenderPackageUi()
    RenderPackageContent(s, model.sharesFiles, { model.pack(plan(), configOnly = it) }, { model.share(it) }, { model.openFolder() }, modifier, tile)
}

/**
 * The Render package card in state [s]: Make and Config only ([onPack] `true`, without the videos — the card says it is not
 * a backup); on a phone ([sharesFiles]) Share, on a computer Open folder. [tile] = the glass
 * card of the Movie Recap Export step (23 · 5–8): the hint as a Muted info row, a small Make button
 * (`package`), the packing job as the glass job card, the result as a green / amber callout (a long path wraps at its
 * separators), small Share (`share-network`) / Open folder (`folder-simple`).
 */
@Composable
internal fun RenderPackageContent(s: RenderPackageUi, sharesFiles: Boolean, onPack: (Boolean) -> Unit, onShare: (String) -> Unit,
    onOpenFolder: () -> Unit, modifier: Modifier = Modifier, tile: CardTile? = null, initiallyExpanded: Boolean = false) {
    // UI clean-up 5: what a package is and where it opens lives behind the section's ⓘ.
    SectionCard(tr(UiText.PACKAGE_TITLE), modifier.testTag("render-package"), initiallyExpanded = initiallyExpanded, tile = tile,
        info = { InfoParagraph(tr(UiText.PACKAGE_HINT)) }, infoTag = "render-package-info") {
        val title = tr(UiText.PACKAGE_TITLE)
        if (tile != null) {
            if (s.busy) JobCard(title, StudioStatus.RUNNING, tr(UiText.PACKAGE_MAKING, "percent" to (s.progress * 100).toInt()),
                Modifier.testTag("render-package-busy"), progress = s.progress, tile = tile)
            else WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.PACKAGE_MAKE)), { onPack(false) }, Modifier.testTag("render-package-make"), icon = AfIcons.Regular.Box, small = true)
                GlassButton(My.breakSyllables(tr(UiText.PACKAGE_CONFIG_ONLY)), { onPack(true) }, Modifier.testTag("render-package-config"), small = true)
            }
            AfText(My.breakSyllables(tr(UiText.PACKAGE_CONFIG_NOTE)), Modifier.testTag("render-package-config-note"), muted = true, size = 12.sp)
            s.notice?.let {
                val text = My.breakSyllables(it.text(LocalUiLanguage.current)).replace("/", "/\u200B").replace("\\", "\\\u200B")
                if (s.ok) GlassCallout(AfIcons.Fill.CheckCircle, text, AutoFlowColors.Green, textModifier = Modifier.testTag("render-package-notice"))
                else GlassCallout(AfIcons.Fill.Warn, text, AutoFlowColors.Amber, textModifier = Modifier.testTag("render-package-notice"))
            }
            if (s.zip != null && !s.busy) {
                if (sharesFiles) GlassButton(My.breakSyllables(tr(UiText.SHARE)), { onShare(title) }, Modifier.testTag("render-package-share"),
                    icon = AfIcons.Regular.Share, small = true)
                else GlassButton(My.breakSyllables(tr(UiText.OPEN_FOLDER)), onOpenFolder, Modifier.testTag("render-package-folder"),
                    icon = AfIcons.Regular.Folder, small = true)
            }
            return@SectionCard
        }
        if (s.busy) JobCard(title, StudioStatus.RUNNING,
            My.breakSyllables(tr(UiText.PACKAGE_MAKING, "percent" to (s.progress * 100).toInt())), Modifier.testTag("render-package-busy"),
            progress = s.progress)
        else WrapRow {
            AfButton(My.breakSyllables(tr(UiText.PACKAGE_MAKE)), { onPack(false) }, Modifier.testTag("render-package-make"))
            AfButton(My.breakSyllables(tr(UiText.PACKAGE_CONFIG_ONLY)), { onPack(true) }, Modifier.testTag("render-package-config"))
        }
        AfText(My.breakSyllables(tr(UiText.PACKAGE_CONFIG_NOTE)), Modifier.testTag("render-package-config-note"), muted = true, size = 12.sp)
        s.notice?.let { AfText(My.breakSyllables(it.text(LocalUiLanguage.current)), Modifier.testTag("render-package-notice"),
            color = if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber) }
        if (s.zip != null && !s.busy) WrapRow {
            if (sharesFiles) AfButton(My.breakSyllables(tr(UiText.SHARE)), { onShare(title) }, Modifier.testTag("render-package-share"))
            else AfButton(My.breakSyllables(tr(UiText.OPEN_FOLDER)), onOpenFolder, Modifier.testTag("render-package-folder"))
        }
    }
}

/**
 * Open package of a Config only package: the videos it left out (size and length each), why the last choice was
 * refused, and Choose videos / Cancel. Nothing is unpacked until every video is found.
 */
@Composable
fun PackageVideosDialog(v: PackageVideos, onChoose: () -> Unit, onCancel: () -> Unit) {
    val language = LocalUiLanguage.current
    GlassDialog(onCancel, AfIcons.Fill.FilmStrip, AutoFlowColors.Info, My.breakSyllables(tr(UiText.PACKAGE_VIDEOS_TITLE)),
        Modifier.testTag("package-videos")) {
        AfText(My.breakSyllables(tr(UiText.PACKAGE_VIDEOS_TEXT)), muted = true)
        v.wanted.forEach { AfText(My.breakSyllables(ConfigOnly.row(it).text(language)), Modifier.testTag("package-video-row")) }
        v.problem?.let { GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(it.text(language)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("package-videos-problem")) }
        GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), onCancel, enabled = !v.busy, tag = "package-videos-cancel"),
            GlassDialogAction(tr(UiText.PACKAGE_CHOOSE_VIDEOS), onChoose, ButtonKind.Primary, AfIcons.Regular.FilmStrip, enabled = !v.busy,
                tag = "package-videos-choose"))
    }
}

/**
 * Open package over project: the package's project is already here. Replace it (its video and artifacts stay) or open
 * the package as a copy; when the project here changed after packing, that is said and Open as copy is the main button.
 * A package made by another app version (a VM's return) says so.
 */
@Composable
fun PackageOverDialog(o: PackageOver, onReplace: () -> Unit, onCopy: () -> Unit, onCancel: () -> Unit) {
    val language = LocalUiLanguage.current
    GlassDialog(onCancel, AfIcons.Fill.FilmStrip, AutoFlowColors.Info, My.breakSyllables(tr(UiText.PACKAGE_OVER_TITLE)),
        Modifier.testTag("package-over")) {
        AfText(My.breakSyllables(UiNotice(UiText.PACKAGE_OVER_TEXT, "name" to o.name).text(language)), muted = true)
        if (o.changed) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.PACKAGE_OVER_CHANGED)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("package-over-changed"))
        o.otherApp?.let { GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(UiNotice(UiText.PACKAGE_OTHER_APP, "app" to it).text(language)),
            AutoFlowColors.Amber, textModifier = Modifier.testTag("package-over-app")) }
        o.problem?.let { GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(it.text(language)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("package-over-problem")) }
        val replace = GlassDialogAction(tr(UiText.PACKAGE_REPLACE), onReplace, if (o.changed) ButtonKind.Secondary else ButtonKind.Primary,
            tag = "package-over-replace")
        val copy = GlassDialogAction(tr(UiText.PACKAGE_OPEN_COPY), onCopy, if (o.changed) ButtonKind.Primary else ButtonKind.Secondary,
            tag = "package-over-copy")
        GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), onCancel, tag = "package-over-cancel"),
            *(if (o.changed) arrayOf(replace, copy) else arrayOf(copy, replace)))
    }
}
