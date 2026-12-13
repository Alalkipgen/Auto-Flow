package io.github.alalkipgen.autoflow.ui.settings

import kotlinx.coroutines.flow.StateFlow

/**
 * One-tap update: downloads a newer release's Android package from [UpdateNotice.android], checks its size, SHA-256,
 * package name, version and signer against this app, then hands it to Android's installer, which asks the user to
 * confirm. Bound on Android only (`ApkUpdater`); Windows and Linux open the Download Page instead.
 */
interface AppUpdater {
    val state: StateFlow<UpdateProgress>

    /** Starts (or goes on with) the update to [version]; nothing when one is already running. */
    fun start(version: String, apk: UpdateAsset)
}

/** Where a One-tap update is. */
sealed interface UpdateProgress {
    data object Idle : UpdateProgress
    data class Downloading(val done: Long, val total: Long) : UpdateProgress
    /** The package arrived; its version and signer are being checked. */
    data object Checking : UpdateProgress
    /** Android's "install unknown apps" setting is open; the user allows Auto Flow, comes back and taps Update again. */
    data object NeedsPermission : UpdateProgress
    /** Android's installer has the package and asks the user to confirm. */
    data object Installing : UpdateProgress
    data class Failed(val reason: UpdateFailure) : UpdateProgress
}

enum class UpdateFailure {
    /** No internet, or the download stopped; the part is kept for the next try. */
    NETWORK,
    /** The package is not the release's file, or not this app signed by the same key: deleted, never installed. */
    WRONG_FILE,
    /** Android's installer refused or the user cancelled. */
    INSTALL,
}
