package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecureStorage

/** A key an earlier version saved for an AI service that is gone; nothing reads it now. */
private const val RETIRED_LICENSE_KEY = "chatbox.licenseKey"

/** Removes the retired key when one is saved. Best effort at start-up: it never fails or throws. */
internal fun removeRetiredSecrets(secrets: SecureStorage) {
    runCatching {
        val saved = secrets.get(RETIRED_LICENSE_KEY)
        if (saved is PlatformResult.Ok && !saved.value.isNullOrBlank()) secrets.remove(RETIRED_LICENSE_KEY)
    }
}
