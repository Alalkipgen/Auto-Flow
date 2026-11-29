package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr

/** One target-length chip: its label, whether it is chosen, its click and its modifier (the test tag). */
internal typealias TargetChip = @Composable (label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) -> Unit

/**
 * Target length (D-129): the preset chips ([Recap.TARGETS_MS], tags `<tagPrefix>-<ms>`) plus Custom (`<tagPrefix>-custom`),
 * which opens a whole-minutes field (`<tagPrefix>-minutes`, number pad) with no practical upper limit
 * (1 … [Recap.MAX_CUSTOM_MINUTES]). A valid value is applied as it is typed; an empty or 0 field turns amber and keeps
 * the last target. A saved target that is not a preset opens with Custom chosen. [key] resets the choice (the project).
 */
@Composable
internal fun TargetLengthPicker(targetMs: Long, onTarget: (Long) -> Unit, tagPrefix: String, chip: TargetChip,
    modifier: Modifier = Modifier, enabled: Boolean = true, glass: Boolean = true, key: Any? = null) {
    var custom by remember(key) { mutableStateOf(targetMs !in Recap.TARGETS_MS) }
    var minutes by remember(key) { mutableStateOf((targetMs / 60_000).toString()) }
    var focusAsk by remember(key) { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WrapRow {
            Recap.TARGETS_MS.forEach { target ->
                chip(tr(UiText.TARGET_MINUTES, "t60000" to target / 60_000), !custom && targetMs == target,
                    { if (enabled) { custom = false; minutes = (target / 60_000).toString(); onTarget(target) } },
                    Modifier.testTag("$tagPrefix-$target"))
            }
            chip(tr(UiText.TARGET_CUSTOM), custom, {
                if (enabled && !custom) { custom = true; minutes = (targetMs / 60_000).toString(); focusAsk++ }
            }, Modifier.testTag("$tagPrefix-custom"))
        }
        if (custom) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfTextField(minutes, { typed ->
                minutes = Recap.minutesDigits(typed)
                Recap.customTargetMs(minutes)?.let(onTarget)
            }, tr(UiText.TARGET_CUSTOM_MINUTES), Modifier.width(104.dp).focusRequester(focus).testTag("$tagPrefix-minutes"),
                mono = false, enabled = enabled, glass = glass, error = Recap.customTargetMs(minutes) == null, number = true,
                showPlaceholder = false)
            AfText(tr(UiText.TARGET_MINUTES_UNIT))
        }
    }
    LaunchedEffect(focusAsk) { if (focusAsk > 0) runCatching { focus.requestFocus() } }
}
