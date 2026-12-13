package io.github.alalkipgen.autoflow.ai.meta

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Plot from Wikipedia on answers recorded from English Wikipedia (2026-12-13, trimmed). */
class WikiPlotTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/wikipedia/$name")) { "missing fixture $name" }.readText()

    @Test fun theSearchIsTheTitleAndItsYearOnlyAndAsksNothingSignedIn() {
        assertEquals("Parasite 2019", WikiPlot.query("  Parasite ", 2019))
        assertEquals("Shutter", WikiPlot.query("Shutter", null))
        assertEquals("Shutter", WikiPlot.query("Shutter", 12), "not a film year")
        assertNull(WikiPlot.query("  ", 2019))
        val url = WikiPlot.searchUrl("Crouching Tiger, Hidden Dragon 2000")
        assertTrue(url.startsWith("https://en.wikipedia.org/w/api.php?"), url)
        assertTrue("gsrsearch=Crouching%20Tiger%2C%20Hidden%20Dragon%202000" in url, url)
        assertTrue("key" !in url.lowercase() && "token" !in url.lowercase())
        assertTrue("titles=Oldboy%20%282003%20film%29" in WikiPlot.extractUrl("Oldboy (2003 film)"))
        assertEquals("%E1%80%80", WikiPlot.encode("က"))
    }

    @Test fun candidatesComeInSearchOrderWithoutDisambiguationPagesFiveAtMost() {
        val c = assertNotNull(WikiPlot.candidates(fixture("search-parasite-2019.json")))
        assertEquals(5, c.size)
        assertEquals(WikiPlot.Candidate("Parasite (2019 film)", "2019 South Korean film by Bong Joon Ho", "https://en.wikipedia.org/wiki/Parasite_(2019_film)"), c.first())
        assertEquals(listOf("Parasite (2019 film)", "Anora", "Lee Sun-kyun", "Cho Yeo-jeong", "Bong Joon Ho"), c.map { it.title })
        assertTrue(c.none { it.title == "Parasite (disambiguation)" })
        assertEquals(emptyList(), WikiPlot.candidates("""{"batchcomplete":true}"""), "no result")
        assertNull(WikiPlot.candidates("""{"error":{"code":"maxlag"}}"""))
        assertNull(WikiPlot.candidates("<html>busy</html>"))
    }

    @Test fun thePlotIsTheFirstPlotSectionTrimmedWithItsSource() {
        val p = assertNotNull(WikiPlot.parsePlot(fixture("extract-parasite-2019-film.json")))
        assertEquals("Parasite (2019 film)", p.title)
        assertEquals("Plot", p.heading)
        assertTrue(p.text.startsWith("Kim Ki-taek and Chung-sook live in a semi-basement flat"), p.text.take(80))
        assertTrue(p.text.length in 1_500..WikiPlot.MAX_CHARS, "${p.text.length}")
        assertTrue(p.text.endsWith("."), p.text.takeLast(40))
        assertTrue("== Cast ==" !in p.text && "Song Kang-ho as" !in p.text, "the section ends at the next heading")
        assertTrue(p.summary.endsWith("\n\nSource: Wikipedia (CC BY-SA 4.0) https://en.wikipedia.org/wiki/Parasite_(2019_film)"))
    }

    @Test fun headingVariantsAndSubSections() {
        val tv = assertNotNull(WikiPlot.parsePlot(fixture("extract-love-destiny-2018-tv.json")))
        assertEquals("Synopsis", tv.heading)
        assertTrue(tv.text.length > 200, tv.text)
        val (name, text) = assertNotNull(WikiPlot.section("Lead.\n\n== Plot summary ==\nPart one.\n\n=== Act II ===\nPart two.\n\n== Cast ==\nA as B"))
        assertEquals("Plot summary", name)
        assertEquals("Part one.\nPart two.", text, "sub-section text stays, its heading goes")
        assertEquals("Premise", WikiPlot.section("== Premise ==\nA man.\n== Storyline ==\nLater.")?.first, "the first one in the article")
        assertNull(WikiPlot.section("== Production ==\nShot in 2019."))
        assertNull(WikiPlot.section("== Plot ==\n\n== Cast ==\nA"), "an empty section is no plot")
        assertNull(WikiPlot.parsePlot("""{"batchcomplete":true,"query":{"pages":[{"ns":0,"title":"Nope","missing":true}]}}"""))
    }

    @Test fun trimmingCutsAfterASentenceElseAtASpace() {
        val sentences = List(100) { "Sentence number $it ends here." }.joinToString(" ")
        val t = WikiPlot.trim(sentences, 200)
        assertTrue(t.length <= 200 && t.endsWith("here."), t)
        val words = List(100) { "word" }.joinToString(" ")
        assertEquals(List(39) { "word" }.joinToString(" ") + "…", WikiPlot.trim(words, 199))
        assertEquals("Short.", WikiPlot.trim("Short.", 200))
    }

    @Test fun answersSayFoundNoneOrFailed() = runTest {
        val bodies = mutableMapOf<String, String?>()
        val wiki = WikiPlot { url -> bodies.entries.firstOrNull { it.key in url }?.value }
        assertEquals(WikiPlot.Answer.Failed, wiki.search("Parasite", 2019), "no answer")
        bodies["gsrsearch"] = fixture("search-parasite-2019.json")
        assertEquals(5, (wiki.search("Parasite", 2019) as WikiPlot.Answer.Found).value.size)
        assertEquals(WikiPlot.Answer.None, wiki.search(" ", null), "a blank title asks nothing")
        bodies["gsrsearch"] = """{"batchcomplete":true}"""
        assertEquals(WikiPlot.Answer.None, wiki.search("Zzzqx", null))
        bodies["prop=extracts"] = fixture("extract-parasite-2019-film.json")
        assertEquals("Plot", (wiki.plot("Parasite (2019 film)") as WikiPlot.Answer.Found).value.heading)
        bodies["prop=extracts"] = """{"batchcomplete":true,"query":{"pages":[{"ns":0,"title":"A","extract":"== Production ==\nShot."}]}}"""
        assertEquals(WikiPlot.Answer.None, wiki.plot("A"), "no plot section")
        bodies["prop=extracts"] = "<html>"
        assertEquals(WikiPlot.Answer.Failed, wiki.plot("A"))
    }
}
