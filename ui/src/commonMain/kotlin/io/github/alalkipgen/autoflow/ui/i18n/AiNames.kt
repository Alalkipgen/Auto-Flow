package io.github.alalkipgen.autoflow.ui.i18n

import androidx.compose.runtime.compositionLocalOf
import io.github.alalkipgen.autoflow.ai.registry.CapabilityRouter
import io.github.alalkipgen.autoflow.ai.registry.Engine

/**
 * Who answers text and Transcribe calls now (Settings → Services), as buttons and confirm cards name it:
 * "Write script (Chatbox AI)", "Translate 40 lines: 2 Gemini requests." Same choice as [CapabilityRouter].
 */
data class AiNames(val text: String = Engine.GEMINI.label, val transcribe: String = Engine.GEMINI.label) {
    companion object {
        fun of(textService: String, transcribeService: String) =
            AiNames(CapabilityRouter.textEngine(textService).label, CapabilityRouter.transcribeEngine(transcribeService).label)
    }
}

/** Provided by the app shell from Settings; Gemini (the default service) where nothing provides it. */
val LocalAiNames = compositionLocalOf { AiNames() }
