package io.github.alalkipgen.autoflow.ui.i18n

import io.github.alalkipgen.autoflow.ai.registry.AiService
import kotlin.test.Test
import kotlin.test.assertEquals

/** Buttons and confirm cards name the service Settings picks, in both languages. */
class AiNamesTest {
    @Test fun theNamesFollowSettingsAsTheRouterDoes() {
        assertEquals(AiNames("Gemini"), AiNames.of(AiService.GEMINI))
        assertEquals("Manual AI", AiNames.of(AiService.MANUAL).text)
        assertEquals("Gemini", AiNames.of(AiService.MANUAL).transcribe, "Transcribe is never Manual")
        assertEquals(AiNames(), AiNames.of(""), "nothing picked = Gemini")
    }

    @Test fun labelsSayTheName() {
        val manual = AiNames.of(AiService.MANUAL)
        assertEquals("Write script (Manual AI)", UiText.WRITE_SCRIPT.text(UiLanguage.ENGLISH, "ai" to manual.text))
        assertEquals("ဇာတ်လမ်း ရေးမယ် (Manual AI)", UiText.WRITE_SCRIPT.text(UiLanguage.BURMESE, "ai" to manual.text))
        assertEquals("Manual AI is writing the script…", UiNotice(UiText.SCRIPT_WRITING, "ai" to manual.text).text(UiLanguage.ENGLISH))
        assertEquals("25 min of sound · 3 Gemini requests · only the sound is sent",
            UiText.SUB_TRANSCRIBE_CONFIRM.text(UiLanguage.ENGLISH, "minutes" to 25, "requests" to 3, "ai" to manual.transcribe))
        assertEquals("Shorten (Gemini)", UiText.DUB_SHORTEN.text(UiLanguage.ENGLISH, "ai" to AiNames().text))
    }
}
