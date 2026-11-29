package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors

/**
 * The Brand Kit card at the top of Style (D-112, specs/dubbing.md §2): each Library Brand Kit with what it sets here
 * (caption style, watermark or logo image) and **Apply** — one tap sets them on this dub — then **Save this look as a
 * Brand Kit…** (the caption style and the watermark, with its width), shared with Movie Recap. The Music Video uses it
 * too (P10-10, [tag] "mv": the lyric style and its watermark).
 */
@Composable
internal fun DubBrandKitCard(model: BrandEditor, open: OpenProject, idle: Boolean, notice: UiNotice?, ok: Boolean, tag: String = "dub",
    hint: UiText = UiText.DUB_KIT_HINT, none: UiText = UiText.DUB_KIT_NONE) {
    val lib = model.libraryState?.collectAsState()?.value
    val kits = remember(lib, open.project, notice) { model.kits() }
    var name by remember(open.dir) { mutableStateOf("") }
    TileCard(My.breakSyllables(tr(UiText.DUB_KIT_CARD)), CardTile(AfIcons.Fill.Palette, GlassColors.RecapLavender), Modifier.testTag("$tag-style-kit")) {
        AfText(My.breakSyllables(tr(if (kits.isEmpty()) none else hint)), muted = true, type = AfType.Caption)
        kits.forEach { k ->
            Row(Modifier.fillMaxWidth().testTag("$tag-kit-${k.id}"), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftTile(AfIcons.Fill.Palette, GlassColors.RecapLavender, size = 30.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AfText(My.breakSyllables(k.name), type = AfType.Body)
                    val has = listOfNotNull(tr(UiText.DUB_KIT_HAS_CAPTIONS).takeIf { k.captions },
                        tr(if (k.logo) UiText.DUB_KIT_HAS_LOGO else UiText.DUB_KIT_HAS_WATERMARK).takeIf { k.image })
                    AfText(My.breakSyllables(if (has.isEmpty()) tr(UiText.DUB_KIT_HAS_NOTHING) else has.joinToString(" · ")),
                        Modifier.testTag("$tag-kit-has-${k.id}"), muted = true, type = AfType.Caption)
                }
                GlassButton(My.breakSyllables(tr(UiText.DUB_KIT_APPLY)), { if (idle) model.applyKit(k.id) }, Modifier.testTag("$tag-kit-apply-${k.id}"),
                    kind = ButtonKind.Primary, enabled = idle && (k.captions || k.image), icon = AfIcons.Regular.Check, small = true)
            }
        }
        GlassHairline()
        if (name.isEmpty()) WrapRow {
            GlassButton(My.breakSyllables(tr(UiText.DUB_KIT_SAVE)), { name = open.project.name.ifBlank { "Dub" } },
                Modifier.testTag("$tag-kit-save"), enabled = idle, icon = AfIcons.Regular.FloppyDisk, small = true)
        } else InsetOptions(Modifier.testTag("$tag-kit-save-form")) {
            DubOptionLabel(tr(UiText.BRAND_KIT_NAME))
            AfTextField(name, { name = it }, tr(UiText.BRAND_KIT_NAME), Modifier.fillMaxWidth().testTag("$tag-kit-save-name"), mono = false, glass = true)
            AfText(My.breakSyllables(tr(UiText.DUB_KIT_SAVE_HINT)), muted = true, type = AfType.Caption)
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.SAVE_TO_LIBRARY)), { if (name.isNotBlank()) { model.saveKit(name.trim()); name = "" } },
                    Modifier.testTag("$tag-kit-save-confirm"), kind = ButtonKind.Primary, enabled = idle && name.isNotBlank(), icon = AfIcons.Regular.Book)
                GlassButton(tr(UiText.CANCEL), { name = "" }, Modifier.testTag("$tag-kit-save-cancel"))
            }
        }
        notice?.let {
            val tone = if (ok) AutoFlowColors.Green else AutoFlowColors.Amber
            GlassCallout(if (ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)), tone,
                textModifier = Modifier.testTag("$tag-kit-notice"))
        }
    }
}
