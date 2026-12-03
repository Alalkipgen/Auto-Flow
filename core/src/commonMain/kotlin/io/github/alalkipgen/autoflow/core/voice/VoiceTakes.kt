package io.github.alalkipgen.autoflow.core.voice

import io.github.alalkipgen.autoflow.core.model.VoicePart
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RecapRules
import io.github.alalkipgen.autoflow.core.recap.VoiceLock

/** Text → voice take keys (specs/quick-tools.md §6); pure. */
object VoiceTakes {
    /**
     * F5 U-6f (D-193, D-194): Elder — the take made older-sounding after TTS (`elder-strong`, ffmpeg's own filters), offered
     * with the Edge voices only (Thiha and Nilar passed the elder bench; Gemini did not). No TTS `style` text.
     */
    const val ELDER = "elder"

    /** The tones the chips offer; their TTS `style` text is `tts.tones.<id>` in config/tools.json ([ELDER] has none). */
    val TONES = listOf("calm", "lively", "news", "story", ELDER)

    /** Whether the [tone] chip is offered with [lock]: every tone with any voice, [ELDER] only with an Edge voice. */
    fun offered(tone: String, lock: VoiceLock?): Boolean = tone != ELDER || lock?.provider == EDGE

    /** Whether a take spoken with [lock] under [tone] gets the Elder style. */
    fun elder(lock: VoiceLock?, tone: String?): Boolean = tone == ELDER && lock?.provider == EDGE

    private const val EDGE = "edge"

    /** What TTS speaks for one part: the part after the Lexicon, trimmed. */
    fun spoken(part: String, lexicon: Lexicon): String = lexicon.apply(part).trim()

    /**
     * F5 U-2 (D-222): the speeds a voice card offers — slower, normal, faster — made after TTS with ffmpeg's `atempo`
     * (`VoiceSpeed`), so every voice changes speed the same way.
     */
    val SPEEDS = listOf(0.9, 1.0, 1.1)

    /** [speed] when it is one of [SPEEDS] other than normal, else null (normal: nothing written, the old take keys). */
    fun speedOrNull(speed: Double?): Double? = speed?.takeIf { it != 1.0 && it in SPEEDS }

    /**
     * The take key: [spoken] text, voice lock, tone and speed — a take is current only while all four are unchanged.
     * At the normal speed the key is the one before speeds existed, so no take made before U-2 goes stale.
     */
    fun key(spoken: String, lock: VoiceLock?, tone: String?, speed: Double? = null): String =
        RecapRules.textHash((listOf(spoken, lock?.provider, lock?.model, lock?.voice, lock?.lang, tone) +
            listOfNotNull(speedOrNull(speed)?.toString())).joinToString("\u0000") { it.orEmpty() })

    /** The part texts of [voice], in order; [VoiceTool.parts] follow the same order after [plan]. */
    fun texts(voice: VoiceTool, maxChars: Int): List<String> = VoiceParts.split(voice.text, maxChars)

    /**
     * [voice] with its parts re-split from the text: a part whose key is unchanged keeps its id and take, every other part
     * is new (fresh id `p<n>`, no take). The joined voice stays only while the parts are exactly the same.
     */
    fun plan(voice: VoiceTool, maxChars: Int, lexicon: Lexicon): VoiceTool {
        val free = voice.parts.toMutableList()
        var next = (voice.parts.mapNotNull { it.id.removePrefix("p").toIntOrNull() }.maxOrNull() ?: 0) + 1
        val parts = texts(voice, maxChars).map { text ->
            val k = key(spoken(text, lexicon), voice.lock, voice.tone, voice.speed)
            free.firstOrNull { it.hash == k }?.also { free.remove(it) } ?: VoicePart("p${next++}", k)
        }
        return voice.copy(parts = parts, joined = voice.joined.takeIf { parts == voice.parts })
    }

    /** Parts that Speak would send: no take, or a take whose key no longer matches (for example after a Lexicon edit). */
    fun unvoiced(voice: VoiceTool, maxChars: Int, lexicon: Lexicon): Int = plan(voice, maxChars, lexicon).parts.count { it.take == null }
}
