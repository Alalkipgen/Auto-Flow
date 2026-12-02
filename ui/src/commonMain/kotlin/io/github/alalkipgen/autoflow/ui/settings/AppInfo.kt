package io.github.alalkipgen.autoflow.ui.settings

/**
 * Build identity shown in Settings → About. The Android app binds it; [onVersionLongPress] opens the on-device
 * Self-test (PLAN S6). Optional in the Koin graph: without it Settings has no About card.
 */
class AppInfo(
    val version: String,
    /** M-7: the OS and device the app runs on, for the diagnostic report (e.g. `Windows 11 10.0 (amd64) · Java 21`). */
    val system: String? = null,
    val onVersionLongPress: (() -> Unit)? = null,
)
