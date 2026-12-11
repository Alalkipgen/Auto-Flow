package io.github.alalkipgen.autoflow.ai.registry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One router decides who answers every AI task, from Settings, on every call. */
class CapabilityRouterTest {
    private class Host(var text: String = AiService.GEMINI, var transcribe: String = AiService.GEMINI) : AiHost {
        override suspend fun apiKey(): String? = null
        override fun copyToClipboard(text: String) = Unit
        override fun openUrl(url: String) = Unit
        override fun textService() = text
        override fun transcribeService() = transcribe
    }

    private val edge = "edge-tts"

    @Test
    fun theOnlyOfflineEngineIsTheOnDeviceVoice() {
        assertEquals(listOf("GEMINI", "CHATBOX", "EDGE", "ON_DEVICE", "MANUAL"), Engine.entries.map { it.name })
        assertEquals(listOf("Gemini", "Chatbox AI", "Edge TTS", "On-device voice", "Manual AI"), Engine.entries.map { it.label })
    }

    @Test
    fun eachTaskFollowsSettings() {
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

    @Test
    fun voicesGoToTheDeviceWhenTheLockNamesAnOnDeviceVoice() {
        val router = CapabilityRouter(Host(), edge) { it == "nara-mini-shoon" }
        assertEquals(Engine.ON_DEVICE, router.engine(AiTask.TTS, lockedModel = "nara-mini-shoon"))
        assertEquals(Engine.EDGE, router.engine(AiTask.TTS, lockedModel = edge))
        assertEquals(Engine.GEMINI, router.engine(AiTask.TTS, lockedModel = "nara-mini-gone"), "a voice no longer listed")
        assertFalse(router.isOnDevice(null))
    }
}
