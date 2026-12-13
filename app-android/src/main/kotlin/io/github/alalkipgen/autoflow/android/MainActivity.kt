package io.github.alalkipgen.autoflow.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.android.selftest.SelfTestActivity
import io.github.alalkipgen.autoflow.platform.AndroidFilePicker
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.inbox.SharedInbox
import io.github.alalkipgen.autoflow.ui.shell.App
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val filePicker: AndroidFilePicker by inject()
    private val sharedInbox: SharedInbox by inject()
    private val voiceRecorder: io.github.alalkipgen.autoflow.platform.AndroidVoiceRecorder by inject()
    private val openRequests: io.github.alalkipgen.autoflow.ui.quick.ProjectOpenRequests by inject()
    /** False when the app's wiring failed at start-up: nothing above may be injected, only the crash screen shows. */
    private var wired = false

    // Microphone permission for Movie Recap narration
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        voiceRecorder.onPermissionResult(granted)
    }

    // Single-file picker (image / video / audio import; several type filters at once)
    private val singlePick = registerForActivityResult(PickContent(multiple = false)) { uris ->
        filePicker.onResult(uris)
    }

    // Multi-file picker (fonts)
    private val multiPick = registerForActivityResult(PickContent(multiple = true)) { uris ->
        filePicker.onResult(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The crash report needs no wiring, so it is read before anything is injected.
        wired = AutoFlowApp.isWired(this)
        val start = StartScreen.of(CrashLog.pending(this), wired)
        if (wired) {
            // Wire the exit hook so the UI dialog can finish the activity.
            getKoin().declare<io.github.alalkipgen.autoflow.platform.AppExit>(
                io.github.alalkipgen.autoflow.platform.AppExit { finishAffinity() }
            )
            // Wire the picker launcher into AndroidFilePicker
            filePicker.launchPickIntent = { _, extensions, multiple ->
                // audio/* for a song, video/* for a movie, both for Clean up sound, */* for zip / srt / fonts.
                val mime = io.github.alalkipgen.autoflow.core.io.MediaTypes.pickerFilters(extensions)
                if (multiple) multiPick.launch(mime) else singlePick.launch(mime)
            }
            voiceRecorder.requestPermission = { micPermission.launch(android.Manifest.permission.RECORD_AUDIO) }
            // A share from another app (share sheet → Inbox) or a Quick run's notification; a restored activity already took its intent.
            if (savedInstanceState == null) takeIntent(intent)
        }
        setContent {
            var screen by remember { mutableStateOf(start) }
            Box(Modifier.fillMaxSize().background(AutoFlowColors.Background).safeDrawingPadding()) {
                when (val s = screen) {
                    StartScreen.App -> App(backHandler = { enabled, onBack -> BackHandler(enabled, onBack) })
                    is StartScreen.Crash -> CrashScreen(s) { CrashLog.clear(this@MainActivity); screen = StartScreen.App }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (wired) takeIntent(intent)
    }

    private fun takeIntent(intent: Intent?) {
        // Both are read: one intent can carry shared files and a project to open.
        val shared = SharedReceiver.handle(this, intent, sharedInbox)
        // A shared link opens the link dialog (link import).
        val linked = SharedReceiver.handleLink(intent, sharedInbox, getKoin().getOrNull<io.github.alalkipgen.autoflow.ui.link.LinkDialogHost>())
        val opened = AndroidQuickPresence.takeOpen(intent, openRequests)
        if (shared || linked || opened) setIntent(Intent(this, MainActivity::class.java))
    }

    /**
     * Shown once after a crash: the owner copies or shares the text back (there is no adb on the phone). When the
     * wiring failed at start-up it stays (the app cannot open) and says so, in English then (no settings to read).
     */
    @Composable
    private fun CrashScreen(crash: StartScreen.Crash, onDismiss: () -> Unit) {
        val text = crash.report.orEmpty()
        CompositionLocalProvider(LocalUiLanguage provides remember { AndroidLanguage.current() }) { CrashContent(crash, text, onDismiss) }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun CrashContent(crash: StartScreen.Crash, text: String, onDismiss: () -> Unit) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AfText(tr(UiText.CRASH_TITLE), size = 18.sp, bold = true)
            if (crash.canDismiss) AfText(tr(UiText.CRASH_HINT), muted = true)
            else AfText(tr(UiText.APP_NOT_STARTED), muted = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (crash.report != null) {
                    AfButton(tr(UiText.COPY_REPORT), { Share.copy(this@MainActivity, "Auto Flow crash", text) }, kind = ButtonKind.Primary)
                    AfButton(tr(UiText.SHARE_REPORT), { Share.send(this@MainActivity, "Auto Flow crash report", text) })
                }
                AfButton(tr(UiText.OPEN_SELF_TEST), { SelfTestActivity.open(this@MainActivity) })
                if (crash.canDismiss) AfButton(tr(UiText.DISMISS), onDismiss)
            }
            if (crash.report != null) AfText(text, mono = true, size = 11.sp)
        }
    }
}
