package io.github.alalkipgen.autoflow.android.selftest

import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.settings.LanguageCard
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.BuildConfig
import io.github.alalkipgen.autoflow.android.render.Battery
import io.github.alalkipgen.autoflow.android.Share
import io.github.alalkipgen.autoflow.android.selftest.SelfTestState.Status
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfCard
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.settings.SettingsModel
import org.koin.android.ext.android.inject
import java.io.File

/** Self-test screen (Settings → About → long-press the version). */
class SelfTestActivity : ComponentActivity() {
    private val settingsStore: io.github.alalkipgen.autoflow.ui.settings.SettingsStore by inject()
    private val settingsModel: SettingsModel by inject()
    /** Self-test must open from the crash screen even when the app's wiring failed: then it runs in English. */
    private val wired by lazy { io.github.alalkipgen.autoflow.android.AutoFlowApp.isWired(this) }
    private val settings: kotlinx.coroutines.flow.StateFlow<io.github.alalkipgen.autoflow.ui.settings.AppSettings> by lazy {
        if (wired) settingsStore.state else kotlinx.coroutines.flow.MutableStateFlow(io.github.alalkipgen.autoflow.ui.settings.AppSettings())
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Show the last report after the app was closed (the service may have finished in the background).
        val saved = File(File(getExternalFilesDir(null) ?: filesDir, "selftest"), SelfTestRunner.REPORT)
        runCatching { saved.takeIf { it.isFile }?.readText() }.getOrNull()?.let(SelfTestState::showSaved)
        // A render-job check queued before the app process was restarted: follow it again.
        SelfTestJob.resume(this)
        setContent { io.github.alalkipgen.autoflow.ui.i18n.AppLanguage(settings) { Screen() } }
    }

    private fun run(media3Only: Boolean) {
        askNotificationsOnce()
        SelfTestService.start(this, media3Only)
    }

    /** Render queue check: one real render through the WorkManager queue, started while this screen is visible. */
    private fun runJob() {
        if (Battery.read(this).lowWarning) {
            android.app.AlertDialog.Builder(this)
                .setMessage(UiText.BATTERY_LOW_RENDER.text(UiLanguage.fromCode(settings.value.uiLanguage)))
                .setNegativeButton(UiText.CANCEL.text(UiLanguage.fromCode(settings.value.uiLanguage)), null)
                .setPositiveButton(UiText.RENDER.text(UiLanguage.fromCode(settings.value.uiLanguage))) { _, _ -> startJob() }
                .show()
        } else startJob()
    }

    /** "My voice: 10 minutes": long and a 2.2 GB download, so it asks first. */
    private fun runClone() {
        val lang = UiLanguage.fromCode(settings.value.uiLanguage)
        android.app.AlertDialog.Builder(this)
            .setTitle(UiText.SELFTEST_CLONE.text(lang))
            .setMessage(UiText.SELFTEST_CLONE_CONFIRM.text(lang))
            .setNegativeButton(UiText.CANCEL.text(lang), null)
            .setPositiveButton(UiText.START.text(lang)) { _, _ ->
                askNotificationsOnce()
                SelfTestService.startClone(this)
            }
            .show()
    }

    private fun startJob() {
        askNotificationsOnce()
        SelfTestJob.start(this)
    }

    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Screen() {
        val ui by SelfTestState.ui.collectAsState()
        Column(
            Modifier.fillMaxSize().background(AutoFlowColors.Background).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AfText(tr(UiText.SELF_TEST), size = 18.sp, bold = true)
            AfText("Auto Flow ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA}) · signing ${BuildConfig.SIGNING}", muted = true, size = 12.sp)
            AfText(
                tr(UiText.SELFTEST_HINT),
                muted = true,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val idle = !ui.running && !ui.jobRunning
                AfButton(tr(UiText.SELFTEST_RUN_ALL), { run(media3Only = false) }, kind = ButtonKind.Primary, enabled = idle)
                AfButton(tr(UiText.SELFTEST_RENDER_JOB), { runJob() }, kind = ButtonKind.Primary, enabled = idle)
                AfButton(tr(UiText.SELFTEST_MEDIA3), { run(media3Only = true) }, enabled = idle)
                AfButton(tr(UiText.SELFTEST_CLONE), { runClone() }, enabled = idle && wired)
                AfButton(
                    tr(UiText.CANCEL),
                    { if (ui.jobRunning) SelfTestJob.cancel() else SelfTestService.cancel(this@SelfTestActivity) },
                    kind = ButtonKind.Danger,
                    enabled = !idle,
                )
            }
            if (wired) LanguageCard(settingsModel)
            if (ui.progress.isNotEmpty()) AfText(ui.progress, color = AutoFlowColors.Cyan)
            if (ui.steps.isNotEmpty()) {
                AfCard(tr(UiText.STEPS)) {
                    ui.steps.forEach { s ->
                        val (mark, color) = when (s.status) {
                            Status.RUNNING -> "…" to AutoFlowColors.Cyan
                            Status.OK -> "✓" to AutoFlowColors.Text
                            Status.FAILED -> "✗" to AutoFlowColors.Amber
                            Status.SKIPPED -> "–" to AutoFlowColors.Muted
                        }
                        AfText("$mark ${s.label}" + if (s.detail.isNotEmpty()) " — ${s.detail}" else "", color = color)
                    }
                }
            }
            if (ui.frames.isNotEmpty()) {
                var big by remember { mutableStateOf<String?>(null) }
                AfCard(tr(UiText.SELFTEST_FRAMES)) {
                    big?.let { path -> Frame(SelfTestState.Frame("", path), Modifier.fillMaxWidth()) { big = null } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ui.frames.forEach { f -> Frame(f, Modifier.width(100.dp)) { big = f.path } }
                    }
                }
            }
            ui.report?.let { report ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AfButton(tr(UiText.COPY_REPORT), { Share.copy(this@SelfTestActivity, "Auto Flow self-test", report) }, kind = ButtonKind.Primary)
                    AfButton(tr(UiText.SHARE_REPORT), { Share.send(this@SelfTestActivity, "Auto Flow self-test report", report) })
                }
                SelectionContainer { AfText(report, mono = true, size = 11.sp) }
            }
        }
    }

    @Composable
    private fun Frame(frame: SelfTestState.Frame, modifier: Modifier, onClick: () -> Unit) {
        val bitmap = remember(frame.path) { SelfTestRunner.thumbnail(frame.path)?.asImageBitmap() }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (bitmap != null) {
                Image(bitmap, frame.label.ifEmpty { tr(UiText.FRAME) }, modifier.clickable(onClick = onClick), contentScale = ContentScale.FillWidth)
            } else {
                AfText(tr(UiText.NO_IMAGE), muted = true)
            }
            if (frame.label.isNotEmpty()) AfText(frame.label, muted = true, size = 10.sp)
        }
    }

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, SelfTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
