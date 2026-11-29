package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.*

/**
 * ⓘ (UI clean-up, D-128): a screen's or section's rules live behind one small glass `info` button instead of
 * caption text on the screen. The button (tooltip and TalkBack label = [title]) opens a glass dialog — Info tile,
 * [title], the [content] (usually [InfoParagraph]s) and Close. The same on Android, Windows and Linux.
 */
@Composable
fun GlassInfoButton(title: String, modifier: Modifier = Modifier, size: Dp = InfoButtonSize, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    GlassIconButton(AfIcons.Regular.Info, title, { open = true }, modifier, size = size)
    if (open) GlassDialog({ open = false }, AfIcons.Fill.Info, AutoFlowColors.Info, My.breakSyllables(title), Modifier.testTag("info-dialog")) {
        content()
        GlassDialogButtons(GlassDialogAction(My.breakSyllables(tr(UiText.CLOSE)), { open = false }, tag = "info-close"))
    }
}

/** The ⓘ button's visual size: smaller than a header icon button, so it sits beside a title without pushing it. */
val InfoButtonSize = 32.dp

/** One paragraph of an ⓘ dialog: an optional bold [heading] (e.g. the section it is about) over the [text]. */
@Composable
fun InfoParagraph(text: String, heading: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        heading?.let { AfText(My.breakSyllables(it), type = AfType.RowTitle) }
        AfText(My.breakSyllables(text), color = if (heading == null) AutoFlowColors.Text else AutoFlowColors.Muted, type = AfType.Body)
    }
}
