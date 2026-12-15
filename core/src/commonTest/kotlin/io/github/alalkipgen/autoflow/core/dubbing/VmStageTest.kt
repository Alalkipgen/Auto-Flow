package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Package for VM: the stage a VM run starts at, by step. */
class VmStageTest {
    private val lex = Lexicon.EMPTY
    private val lock = VoiceLock("edge", "edge", "my-MM-NilarNeural", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
        SubtitleCue("c1", 1_000, 2_000, "One.", textMy = "တစ်။"),
        SubtitleCue("c2", 3_000, 4_000, "Two.", textMy = "နှစ်။"),
    ))
    private fun take(id: String) = DubTake(ArtifactId("au_${id.padStart(12, '0')}"), DubRules.takeKey(doc.cues.first { it.id == id }, lex, lock, null), 900)
    private fun approved(takes: Map<String, DubTake>) = DubRules.approve(DubbingTool(lock = lock, takes = takes), 10_000, 600_000, doc, 1)!!

    @Test fun eachStepGivesTheStageTheVmStartsAt() {
        assertNull(VmStage.next(null, 600_000, null, null, lex), "no video")
        assertNull(VmStage.next(700_000, 600_000, null, null, lex), "a video over the limit")
        assertEquals(VmStage.TRANSCRIBE, VmStage.next(10_000, 600_000, null, null, lex), "Video: no lines yet")
        assertEquals(VmStage.TRANSCRIBE, VmStage.next(10_000, 600_000, null, doc.copy(cues = emptyList()), lex))
        val english = doc.copy(cues = doc.cues.map { it.copy(textMy = null) })
        assertNull(VmStage.next(10_000, 600_000, null, english, lex), "Translate: the phone translates")
        assertNull(VmStage.next(10_000, 600_000, DubbingTool(lock = lock), doc, lex), "Dub script: not approved")
        assertEquals(VmStage.SPEAK, VmStage.next(10_000, 600_000, approved(mapOf("c1" to take("c1"))), doc, lex), "a line without a take")
        assertEquals(VmStage.RENDER, VmStage.next(10_000, 600_000, approved(mapOf("c1" to take("c1"), "c2" to take("c2"))), doc, lex), "Export")
    }

    @Test fun aStageIsReadByNameAndAnUnknownOneIsNone() {
        assertEquals(VmStage.SPEAK, VmStage.of("SPEAK"))
        assertNull(VmStage.of("TRANSLATE"))
        assertNull(VmStage.of(null))
    }
}
