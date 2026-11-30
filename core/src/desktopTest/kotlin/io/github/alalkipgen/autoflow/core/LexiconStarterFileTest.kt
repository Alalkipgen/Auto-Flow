package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.LexiconStarter
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import io.github.alalkipgen.autoflow.core.text.LATIN_WORD
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shipped `config/lexicon-starter.json` (P11-7): every entry is a word L1 finds, spoken in Myanmar script only. */
class LexiconStarterFileTest {
    private val starter = LexiconStarter.parse(File("../config/lexicon-starter.json").readText())

    @Test
    fun everyEntryIsAnL1WordWithABurmeseSound() {
        assertTrue(starter.entries.size >= 50, "${starter.entries.size}")
        val lint = BurmeseLint()
        starter.entries.forEach { e ->
            assertTrue(LATIN_WORD.matches(e.written), e.written)
            assertTrue(e.spoken.isNotBlank() && e.spoken.all { BurmeseSyllables.isBurmese(it) || it == ' ' }, "${e.written} → ${e.spoken}")
            assertNull(lint.otherScriptProblem(e.spoken), e.written)
            assertNull(e.inside); assertNull(e.suggested)
        }
        assertEquals(starter.entries.size, starter.entries.map { it.written.lowercase() }.toSet().size, "one entry per word")
        assertEquals("ဖေ့စ်ဘွတ်", starter.find("FACEBOOK")?.spoken)
    }
}
