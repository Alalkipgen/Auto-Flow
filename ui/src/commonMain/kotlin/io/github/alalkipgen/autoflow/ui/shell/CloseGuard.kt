package io.github.alalkipgen.autoflow.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogAction
import io.github.alalkipgen.autoflow.ui.components.GlassDialogButtons
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * Closing the computer app: while a render runs or waits ([rendering]) the window asks "Stop the render and close?"
 * ([CloseGuardDialog]); otherwise [exit] runs at once.
 */
class CloseGuard(private val rendering: () -> Boolean, private val exit: () -> Unit) {
    var asking by mutableStateOf(false)
        private set

    /** The window's close button. */
    fun request() {
        if (rendering()) asking = true else exit()
    }

    fun stopAndClose() {
        asking = false
        exit()
    }

    fun keepRendering() {
        asking = false
    }
}

/** The question of [guard], shown while it asks; Back and a tap outside keep rendering. */
@Composable
fun CloseGuardDialog(guard: CloseGuard) {
    if (!guard.asking) return
    GlassDialog(guard::keepRendering, AfIcons.Fill.Warn, AutoFlowColors.Amber, My.breakSyllables(tr(UiText.CLOSE_RENDER_TITLE))) {
        GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.CLOSE_RENDER_BODY)))
        GlassDialogButtons(
            GlassDialogAction(My.breakSyllables(tr(UiText.CLOSE_RENDER_KEEP)), guard::keepRendering, tag = "close-render-keep"),
            GlassDialogAction(My.breakSyllables(tr(UiText.CLOSE_RENDER_STOP)), guard::stopAndClose, ButtonKind.Danger,
                AfIcons.Regular.Close, tag = "close-render-stop"),
        )
    }
}
