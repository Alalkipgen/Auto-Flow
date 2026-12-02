package io.github.alalkipgen.autoflow.ai.registry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D-194 §F1: one router decides who answers every AI task, from Settings, on every call. */
class CapabilityRouterTest {
    private class Host(var fake: Boolean = false, var text: String = AiService.GEMINI, var transcribe: String = AiService.GEMINI) : AiHost {
        override fun useFakeProviders() = fake
        override suspend fun apiKey(): String? = null
        override fun copyToClipboard(text: String) = Unit
        override fun openUrl(url: String) = Unit
        override fun textService() = text
        override fun transcribeService() = transcribe
    }

    private val edge = "edge-tts"

    @Test
    fun fakesAnswerEveryTaskOffline() {
        val router = CapabilityRouter(Host(fake = true, text = AiService.MANUAL, transcribe = AiService.CHATBOX), edge)
        AiTask.entries.forEach { assertEquals(Engine.FAKE, router.engine(it, lockedModel = edge), "$it") }
    }

    @Test
    fun realModeFollowsSettingsPerTask() {
        val host = Host()
        val router = CapabilityRouter(host, edge)
        assertEquals(
            mapOf(AiTask.TEXT to Engine.GEMINI, AiTask.TRANSCRIBE to Engine.GEMINI, AiTask.OCR to Engine.GEMINI,
                AiTask.WATCH to Engine.GEMINI, AiTask.TTS to Engine.GEMINI, AiTask.IMAGE to Engine.MANUAL),
            AiTask.entries.associateWith { router.engine(it) },
        )

        host.text = AiService.CHATBOX
        host.transcribe = AiService.CHATBOX
        assertEquals(Engine.CHATBOX, router.engine(AiTask.TEXT), "read on every call")
        assertEquals(Engine.CHATBOX, router.engine(AiTask.TRANSCRIBE))
        assertEquals(Engine.GEMINI, router.engine(AiTask.OCR), "a picture request stays on Gemini")
        assertEquals(Engine.GEMINI, router.engine(AiTask.WATCH), "an uploaded file is Gemini's")

        host.text = AiService.MANUAL
        host.transcribe = AiService.MANUAL
        assertEquals(Engine.MANUAL, router.engine(AiTask.TEXT))
        assertEquals(Engine.GEMINI, router.engine(AiTask.TRANSCRIBE), "audio cannot be pasted: never Manual")

        host.text = "something-else"
        assertEquals(Engine.GEMINI, router.engine(AiTask.TEXT), "an unknown saved value means Gemini")
    }

    @Test
    fun voicesGoToEdgeOnlyWhenTheLockNamesIt() {
        val router = CapabilityRouter(Host(), edge)
        assertEquals(Engine.EDGE, router.engine(AiTask.TTS, lockedModel = edge))
        assertEquals(Engine.GEMINI, router.engine(AiTask.TTS, lockedModel = "gemini-2.5-flash-preview-tts"))
        assertEquals(Engine.GEMINI, router.engine(AiTask.TTS))
        assertTrue(router.isEdge(edge))
        assertFalse(CapabilityRouter(Host(), "").isEdge(""), "no Edge model configured")
    }
}
