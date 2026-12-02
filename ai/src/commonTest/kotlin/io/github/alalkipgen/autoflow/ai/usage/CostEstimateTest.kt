package io.github.alalkipgen.autoflow.ai.usage

import kotlin.test.Test
import kotlin.test.assertEquals

/** C-8: the ≈ ranges the source cards show for Transcribe and Read burned-in subtitles. */
class CostEstimateTest {
    @Test fun transcribeIsTheSoundTheTranscriptAndAPromptPerRequest() {
        // 1 500 s × (32 + 12) + 3 × 300 = 66 900, × 0.8 … 1.3
        assertEquals(CostEstimate(53_520, 86_970, 3, 7, 60), CostEstimate.transcribe(1_500_000, 3, uploadBytes = 7))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.transcribe(0, 3))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.transcribe(60_000, 0))
    }

    @Test fun ocrIsTheMeasuredRateAndTheShareOfSheetsSent() {
        // the C-1 live run: 570 s, 114 sheets → 60 990 tokens (60 852 measured) and 43 requests (42 measured)
        assertEquals(CostEstimate(48_792, 79_287, 43, 0, 860), CostEstimate.ocr(570_000, 114))
        assertEquals(1, CostEstimate.ocr(4_000, 1).requests, "at least one sheet")
        assertEquals(5, CostEstimate.ocr(10_000, 5, CostRates(ocrSheetsSent = 2.0)).requests, "never more than every sheet")
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.ocr(0, 3))
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.ocr(10_000, 0))
    }
}
