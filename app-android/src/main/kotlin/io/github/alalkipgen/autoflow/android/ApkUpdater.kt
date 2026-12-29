package io.github.alalkipgen.autoflow.android

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.ui.settings.AppUpdater
import io.github.alalkipgen.autoflow.ui.settings.UpdateAsset
import io.github.alalkipgen.autoflow.ui.settings.UpdateCheck
import io.github.alalkipgen.autoflow.ui.settings.UpdateFailure
import io.github.alalkipgen.autoflow.ui.settings.UpdateProgress
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * One-tap update on Android: the release's package is downloaded into `cacheDir/update` (going on from a part, checked
 * by size and SHA-256 by [files]), then checked again here — this app's package name, a newer version and the same
 * signer as the installed app — and committed to a [PackageInstaller] session; Android asks the user to confirm and
 * [UpdateStatusReceiver] reports back. Nothing else is installed: a package failing any check is deleted.
 */
class ApkUpdater(
    private val app: Application,
    private val files: ModelFiles,
    /** This build's version name, e.g. `1.1.0`. */
    private val current: String,
) : AppUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateProgress>(UpdateProgress.Idle)
    override val state: StateFlow<UpdateProgress> = _state.asStateFlow()
    private var job: Job? = null
    private val dir = File(app.cacheDir, "update")

    init {
        // A package for this version or an older one is left from an earlier update (or a part of one): remove it.
        scope.launch { dir.listFiles()?.filter { !forNewer(it.name) }?.forEach { it.delete() } }
    }

    override fun start(version: String, apk: UpdateAsset) {
        if (job?.isActive == true) return
        if (!UpdateCheck.newer("v$version", current)) return
        job = scope.launch {
            val target = File(dir, "autoflow-$version.apk")
            if (!target.isFile || target.length() != apk.bytes || sha256(target) != apk.sha256.lowercase()) {
                _state.value = UpdateProgress.Downloading(0, apk.bytes)
                when (files.download(apk.url, target.path, apk.bytes, apk.sha256) { _state.value = UpdateProgress.Downloading(it, apk.bytes) }) {
                    ModelFetch.Done -> Unit
                    is ModelFetch.Failed -> { _state.value = UpdateProgress.Failed(UpdateFailure.NETWORK); return@launch }
                    is ModelFetch.WrongFile -> { _state.value = UpdateProgress.Failed(UpdateFailure.WRONG_FILE); return@launch }
                }
            }
            _state.value = UpdateProgress.Checking
            if (!sameApp(target, version)) {
                target.delete()
                _state.value = UpdateProgress.Failed(UpdateFailure.WRONG_FILE)
                return@launch
            }
            // Android 8+: the user allows Auto Flow to install apps once, in Settings; then taps Update again.
            if (!app.packageManager.canRequestPackageInstalls()) {
                _state.value = UpdateProgress.NeedsPermission
                runCatching {
                    app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                return@launch
            }
            _state.value = if (install(target)) UpdateProgress.Installing else UpdateProgress.Failed(UpdateFailure.INSTALL)
        }
    }

    /** What Android's installer said ([UpdateStatusReceiver]). */
    internal fun onStatus(context: Context, status: Int, confirm: Intent?) {
        when (status) {
            // Without the confirm screen nothing can go on: say so instead of showing Installing for ever.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> if (confirm == null) {
                _state.value = UpdateProgress.Failed(UpdateFailure.INSTALL)
            } else {
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { _state.value = UpdateProgress.Failed(UpdateFailure.INSTALL) }
            }
            // On success Android replaces and stops this app; it opens updated.
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateProgress.Idle
            else -> _state.value = UpdateProgress.Failed(UpdateFailure.INSTALL)
        }
    }

    private fun install(apk: File): Boolean = runCatching {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        abandonUnlessCommitted({ installer.abandonSession(id) }) { committed ->
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Mutable: the installer adds the status and the confirm screen's intent to it.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val status = PendingIntent.getBroadcast(app, id, Intent(app, UpdateStatusReceiver::class.java).setPackage(app.packageName), flags)
                session.commit(status.intentSender)
                committed()
            }
        }
        true
    }.getOrDefault(false)

    /** [apk] is this app (same package name), newer than this build and [version], and signed by the same key. */
    private fun sameApp(apk: File, version: String): Boolean = runCatching {
        val pm = app.packageManager
        val archive = archiveInfo(pm, apk.path) ?: return false
        val installed = installedInfo(pm, app.packageName) ?: return false
        archive.packageName == app.packageName && archive.versionName == version && UpdateCheck.newer("v$version", current) &&
            signers(archive).let { it.isNotEmpty() && it == signers(installed) }
    }.getOrDefault(false)

    private fun forNewer(name: String): Boolean =
        name.removePrefix("autoflow-").substringBefore(".apk").let { v -> name.startsWith("autoflow-") && UpdateCheck.newer("v$v", current) }

    companion object {
        @Suppress("DEPRECATION")
        private val SIGNER_FLAGS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            else PackageManager.GET_SIGNATURES

        private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(SIGNER_FLAGS.toLong()))
            else pm.getPackageArchiveInfo(path, SIGNER_FLAGS)

        private fun installedInfo(pm: PackageManager, name: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(SIGNER_FLAGS.toLong()))
            else pm.getPackageInfo(name, SIGNER_FLAGS)

        /** The SHA-256 of each signing certificate (the current signer on Android 9+). */
        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo): Set<String> {
            val certs = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.let { s -> if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory }
                else null
            return (certs ?: info.signatures ?: emptyArray()).map { sig ->
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()
        }

        private fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = input.read(buf); if (n < 0) break; d.update(buf, 0, n) }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Runs [block], which calls `committed` once the installer session is committed. When it throws before that, [abandon]
 * drops the session: an uncommitted one keeps its copy of the package on the phone.
 */
internal fun abandonUnlessCommitted(abandon: () -> Unit, block: (committed: () -> Unit) -> Unit) {
    var done = false
    try {
        block { done = true }
    } catch (e: Exception) {
        if (!done) runCatching(abandon)
        throw e
    }
}

/** Android's installer reports a One-tap update here: the confirm screen to show, then success or failure. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_INTENT)
        (GlobalContext.getOrNull()?.getOrNull<AppUpdater>() as? ApkUpdater)?.onStatus(context, status, confirm)
    }
}
