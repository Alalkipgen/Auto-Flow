package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.media.render.*
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class CaptionPresetTest {
    @Test fun supportedLooksMapOnlyExistingRendererFields() {
        assertEquals(listOf("CLEAN", "BOXED", "OUTLINE"), CaptionLookPreset.entries.map { it.name })
        assertEquals(CaptionStyle(), CaptionLookPreset.CLEAN.style)
        assertEquals(CaptionStyle(box = true), CaptionLookPreset.BOXED.style)
        assertEquals(CaptionStyle(strokeWidth = 3), CaptionLookPreset.OUTLINE.style)
        for (preset in CaptionLookPreset.entries) {
            assertEquals(preset, matchingCaptionPreset(preset.style))
            val json = CoreJson.encodeToString(CaptionStyle.serializer(), preset.style)
            assertTrue(CoreJson.parseToJsonElement(json).jsonObject.keys.all {
                it in setOf("size", "colour", "box", "customColour", "customSizeFactor", "strokeWidth", "strokeColour")
            })
            assertEquals(preset.style, CoreJson.decodeFromString(CaptionStyle.serializer(), json))
        }
    }
    @Test fun explicitManualOverridesAreNotMislabelledAsAStoredPreset() {
        for (style in listOf(CaptionStyle(size = CaptionSize.S), CaptionStyle(colour = "#FFE14D"),
            CaptionStyle(customColour = "#FFFFFF"), CaptionStyle(customSizeFactor = 1f),
            CaptionStyle(strokeWidth = 6), CaptionStyle(strokeColour = "#FF4444")))
            assertNull(matchingCaptionPreset(style), style.toString())
    }
    @Test fun extraLargeUsesExistingLChunkSizeAndCustomFactorWithoutChangingOtherFields() {
        val before = CaptionStyle(size = CaptionSize.S, colour = "#FFE14D", box = true,
            customColour = "#AABBCC", customSizeFactor = .7f, strokeWidth = 6, strokeColour = "#FF4444")
        val after = captionExtraLarge(before)
        assertEquals(before.copy(size = CaptionSize.L, customSizeFactor = 1.4f), after)
        assertEquals(1.4, after.effectiveSizeFactor, .00001)
        assertNull(matchingCaptionPreset(after))
        val output = RenderPresets.preview(Ratio.R16_9)
        assertEquals(42, RecapRender.captionSizePx(output, after))
        // XL is fitted at its own size (it used Large's line length and ran past the safe area): fewer em a line.
        val large = RecapRender.captionLines(RecapV2(captionStyle = CaptionStyle(size = CaptionSize.L)), output)
        val xl = RecapRender.captionLines(RecapV2(captionStyle = after), output)
        assertTrue(xl.maxPx / xl.sizePx < large.maxPx / large.sizePx)
    }
    @Test fun assRetainsRealAutoOutlineBoxAndUnsupportedBoldContract() {
        val output = RenderPresets.preview(Ratio.R16_9)
        for (preset in CaptionLookPreset.entries) {
            val overlay = RecapRender.captionOverlay(RecapV2(captionStyle = preset.style), output, SrtCue(0, 1000, "QA မြန်မာ"), "Noto Sans Myanmar")
            val ass = AssWriter.write(listOf(overlay), output) { null }
            val columns = ass.lineSequence().first { it.startsWith("Format: Name,") }.substringAfter(": ").split(',').map { it.trim() }
            val values = ass.lineSequence().first { it.startsWith("Style:") }.substringAfter(": ").split(',')
            val style = columns.zip(values).toMap()
            assertEquals("0", style["Bold"], "font weight is not configurable; no fake Bold choice")
            // The box is one drawing under the block (as the preview), not libass's box per line; the outline is on the em,
            // and a custom outline (3 px at 1080) is scaled to the 540p preview.
            assertEquals("1", style["BorderStyle"])
            // Clean = em / 24 (1 px on the 30 px em of 540p), Outline = 3 px at 1080 → 2 px here.
            assertEquals(when (preset) { CaptionLookPreset.BOXED -> "0"; CaptionLookPreset.OUTLINE -> "2"; else -> "1" }, style["Outline"])
            assertEquals(preset == CaptionLookPreset.BOXED, ass.lines().any { it.startsWith("Dialogue: 0,") && "\\p1}" in it })
        }
    }
}
