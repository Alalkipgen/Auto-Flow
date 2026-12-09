package io.github.alalkipgen.autoflow.ai.usage

import kotlin.test.Test
import kotlin.test.assertEquals

/** The ≈ ranges the confirm cards show before a run: Transcribe, Read burned-in subtitles, Watch, text runs and Gemini voices. */
class CostEstimateTest {
    @Test fun transcribeIsTheSoundTheTranscriptAndAPromptPerRequest() {
        // 1 500 s × (32 + 12) + 3 × 300 = 66 900, × 0.8 … 1.3
        assertEquals(CostEstimate(53_520, 86_970, 3, 7, 60), CostEstimate.transcribe(1_500_000, 3, uploadBytes = 7))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.transcribe(0, 3))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.transcribe(60_000, 0))
        // Suggest timings sends the lyrics too: 60 s × 44 + 300 + 500 characters = 3 440, × 0.8 … 1.3.
        assertEquals(CostEstimate(2_752, 4_472, 1, 0, 20), CostEstimate.transcribe(60_000, 1, textChars = 500))
    }

    @Test fun aDownloadedFilesRatesStillMakeARange() {
        val safe = CostRates(audioTokensPerSecond = -32, textTokensPerChar = -1.0, speechCharsPerSecond = Double.POSITIVE_INFINITY,
            ocrSheetsSent = 3.0, low = 1.3, high = 0.8).safe()
        assertEquals(0, safe.audioTokensPerSecond)
        assertEquals(0.0, safe.textTokensPerChar)
        assertEquals(CostRates().speechCharsPerSecond, safe.speechCharsPerSecond, "a number too large to be one is the default")
        assertEquals(1.0, safe.ocrSheetsSent)
        assertEquals(0.8 to 1.3, safe.low to safe.high, "low … high in that order")
        assertEquals(CostRates(), CostRates().safe(), "the shipped rates stay as they are")
        val range = CostEstimate.transcribe(60_000, 1, rates = CostRates(promptTokensPerRequest = -10_000, low = 1.3, high = 0.8).safe())
        kotlin.test.assertTrue(range.lowTokens in 0..range.highTokens, range.toString())
    }

    @Test fun ocrIsTheMeasuredRateAndTheShareOfSheetsSent() {
        // the dedupe live run: 570 s, 114 sheets → 60 990 tokens (60 852 measured) and 43 requests (42 measured)
        assertEquals(CostEstimate(48_792, 79_287, 43, 0, 860), CostEstimate.ocr(570_000, 114))
        assertEquals(1, CostEstimate.ocr(4_000, 1).requests, "at least one sheet")
        assertEquals(5, CostEstimate.ocr(10_000, 5, CostRates(ocrSheetsSent = 2.0)).requests, "never more than every sheet")
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.ocr(0, 3))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.ocr(10_000, 0))
    }

    @Test fun watchIsTheMeasuredRunScaledToTheVideo() {
        // 20 min at 0.5 fps = 2 × 48 247 = 96 494 tokens, × 0.8 … 1.3; 4 windows; ≈ $0.0544
        assertEquals(CostEstimate(77_195, 125_442, 4, 9, 80), CostEstimate.watchMeasured(1_200_000, 4, CostRates().watchSlowTokensPer10Min, 9))
        // 5 min at 1 fps = 33 452 tokens
        assertEquals(CostEstimate(26_762, 43_488, 1, 0, 20), CostEstimate.watchMeasured(300_000, 1, CostRates().watchTokensPer10Min, 0))
        assertEquals(CostEstimate(0, 0, 0, 3, 0), CostEstimate.watchMeasured(0, 1, 48_247, 3))
        assertEquals(0.0544, CostEstimate.usd(1_200_000, CostRates().watchSlowUsdPer10Min), 1e-9)
        assertEquals(0.01595, CostEstimate.usd(300_000, CostRates().watchUsdPer10Min), 1e-9)
    }

    @Test fun aTextRunIsWhatIsSentWhatComesBackAndAPromptPerRequest() {
        // (4 000 + 3 000) × 1.0 + 2 × 300 = 7 600, × 0.8 … 1.3
        assertEquals(CostEstimate(6_080, 9_880, 2, 0, 40), CostEstimate.textRun(4_000, 3_000, 2))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.textRun(4_000, 3_000, 0))
        // One request, as many characters back as sent: 2 × 500 + 300 = 1 300.
        assertEquals(CostEstimate.textRun(500, 500, 1), CostEstimate.text(500))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.text(0))
    }

    @Test fun geminiVoicesAreTheTextItsSpeechAndAPromptPerLine() {
        // 300 characters → 30 s at 10 a second × 32 = 960; 300 + 960 + 2 × 300 = 1 860, × 0.8 … 1.3; the blank line is not sent.
        assertEquals(CostEstimate(1_488, 2_418, 2, 0, 40), CostEstimate.speech(listOf("a".repeat(100), " ", "b".repeat(200))))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.speech(listOf("", "  ")))
    }
}
