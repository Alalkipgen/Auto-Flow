package io.github.alalkipgen.autoflow.ui.i18n

import io.github.alalkipgen.autoflow.ai.registry.AiService
import kotlin.test.Test
import kotlin.test.assertEquals

/** Buttons and confirm cards name the service Settings picks, in both languages. */
class AiNamesTest {
    @Test fun theNamesFollowSettingsAsTheRouterDoes() {
        assertEquals(AiNames("Gemini", "Gemini"), AiNames.of(AiService.GEMINI, AiService.GEMINI))
        assertEquals(AiNames("Chatbox AI", "Chatbox AI"), AiNames.of(AiService.CHATBOX, AiService.CHATBOX))
        assertEquals("Manual AI", AiNames.of(AiService.MANUAL, AiService.GEMINI).text)
        assertEquals("Gemini", AiNames.of(AiService.MANUAL, AiService.MANUAL).transcribe, "Transcribe is never Manual")
        assertEquals(AiNames(), AiNames.of("", ""), "nothing picked = Gemini")
    }

    @Test fun labelsSayTheName() {
        val chatbox = AiNames.of(AiService.CHATBOX, AiService.CHATBOX)
        assertEquals("Write script (Chatbox AI)", UiText.WRITE_SCRIPT.text(UiLanguage.ENGLISH, "ai" to chatbox.text))
        assertEquals("ဇာတ်လမ်း ရေးမယ် (Chatbox AI)", UiText.WRITE_SCRIPT.text(UiLanguage.BURMESE, "ai" to chatbox.text))
        assertEquals("Chatbox AI is writing the script…", UiNotice(UiText.SCRIPT_WRITING, "ai" to chatbox.text).text(UiLanguage.ENGLISH))
        assertEquals("25 min of sound · 3 Chatbox AI requests · only the sound is sent",
            UiText.SUB_TRANSCRIBE_CONFIRM.text(UiLanguage.ENGLISH, "minutes" to 25, "requests" to 3, "ai" to chatbox.transcribe))
        assertEquals("Shorten (Gemini)", UiText.DUB_SHORTEN.text(UiLanguage.ENGLISH, "ai" to AiNames().text))
    }
}
