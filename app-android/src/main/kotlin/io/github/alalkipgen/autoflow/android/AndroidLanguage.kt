package io.github.alalkipgen.autoflow.android

import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import org.koin.core.context.GlobalContext

/**
 * The language the owner chose for the app, for the text Android shows outside the app's screens: notifications, their
 * channels, toasts and the crash screen. English when the app's wiring did not start (nothing to read it from).
 */
internal object AndroidLanguage {
    fun current(): UiLanguage = runCatching {
        UiLanguage.fromCode(GlobalContext.getOrNull()?.getOrNull<SettingsStore>()?.state?.value?.uiLanguage)
    }.getOrDefault(UiLanguage.ENGLISH)

    fun text(key: UiText, vararg args: Pair<String, Any?>): String = key.text(current(), *args)
}
