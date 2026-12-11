package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.GlassCardHeader
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.components.SoftTile
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * Settings → Models → On-device models: each pinned model with its size and state; a downloaded (or partly
 * downloaded) one has Remove, which asks once more with its size before the folder is deleted.
 */
@Composable
fun OnDeviceModelsSettingsCard(manager: OnDeviceModelsManager, modifier: Modifier = Modifier) {
    LaunchedEffect(manager) { manager.refresh() }
    val rows by manager.rows.collectAsState()
    var asking by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    GlassCard(modifier.fillMaxWidth().testTag("settings-on-device-models"), gap = 10.dp) {
        GlassCardHeader(My.breakSyllables(tr(UiText.OD_MANAGE_TITLE)), { SoftTile(AfIcons.Fill.Cpu, AutoFlowColors.Purple, size = 30.dp) })
        GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.OD_MANAGE_HINT, "size" to sizeText(manager.usedBytes))), caption = true,
            textModifier = Modifier.testTag("on-device-used"))
        failed?.let { GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.OD_MANAGE_FAILED, "name" to it)), AutoFlowColors.Failed,
            textModifier = Modifier.testTag("on-device-remove-failed")) }
        rows.forEach { row ->
            val m = row.model
            val size = sizeText(m.bytes)
            Row(Modifier.fillMaxWidth().testTag("on-device-row-${m.id}"), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    AfText(m.name.ifBlank { m.id })
                    AfText(My.breakSyllables(tr(when (row.state) {
                        ModelState.READY -> UiText.OD_MANAGE_READY
                        ModelState.PARTIAL -> UiText.OD_MANAGE_PARTIAL
                        ModelState.MISSING -> UiText.OD_MANAGE_MISSING
                    }, "size" to size)), Modifier.testTag("on-device-state-${m.id}"), color = AutoFlowColors.Muted)
                }
                if (row.state != ModelState.MISSING) {
                    val sure = asking == m.id
                    GlassButton(tr(if (sure) UiText.OD_MANAGE_SURE else UiText.REMOVE, "size" to size), {
                        if (!sure) { asking = m.id; failed = null } else {
                            asking = null
                            failed = if (manager.remove(m)) null else m.name.ifBlank { m.id }
                        }
                    }, Modifier.testTag("on-device-remove-${m.id}"), kind = if (sure) ButtonKind.Primary else ButtonKind.Secondary,
                        icon = AfIcons.Regular.Trash, small = true)
                }
            }
        }
    }
}
