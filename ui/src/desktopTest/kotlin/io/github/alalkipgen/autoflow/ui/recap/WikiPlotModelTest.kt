package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.meta.WikiGet
import io.github.alalkipgen.autoflow.ai.meta.WikiPlot
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Find plot: searched and picked by the owner; a plot goes into the summary with its source, nothing found blocks nothing. */
class WikiPlotModelTest {
    private val search = """{"query":{"pages":[
        {"title":"Parasite (disambiguation)","index":1,"pageprops":{"disambiguation":""}},
        {"title":"Parasite (2019 film)","index":2,"description":"2019 South Korean film by Bong Joon Ho"},
        {"title":"Bong Joon Ho","index":3,"description":"South Korean filmmaker"}]}}"""
    private val extract = """{"query":{"pages":[{"title":"Parasite (2019 film)","fullurl":"https://en.wikipedia.org/wiki/Parasite_(2019_film)",
        "extract":"Parasite is a film.\n\n== Plot ==\nThe Kim family lives in a basement.\nThey take jobs with the Parks.\n\n== Cast ==\nSong Kang-ho"}]}}"""

    @Test fun aPickedPlotGoesIntoTheSummaryWithItsSourceAndThePanelCloses() = runTest {
        val asked = mutableListOf<String>()
        val model = WikiPlotModel(WikiPlot(WikiGet { url -> asked += url; if ("generator=search" in url) search else extract }), this)
        model.open("p1", "Parasite")
        model.setYear("2019 film")
        assertEquals("2019", model.ui.value?.year)
        model.search()?.join()
        val ui = model.ui.value!!
        assertEquals(listOf("Parasite (2019 film)", "Bong Joon Ho"), ui.candidates.map { it.title })
        assertNull(ui.notice)
        assertTrue("gsrsearch=Parasite%202019" in asked.single(), asked.single())

        var summary = "Kim family, a con."
        model.pick(ui.candidates.first()) { summary = WikiPlotModel.summaryWith(summary, it) }?.join()
        assertEquals(
            "Kim family, a con.\n\nThe Kim family lives in a basement.\nThey take jobs with the Parks.\n\n" +
                "Source: Wikipedia (CC BY-SA 4.0) https://en.wikipedia.org/wiki/Parasite_(2019_film)",
            summary,
        )
        assertNull(model.ui.value, "closed once the plot is in")
        assertEquals(2, asked.size, "one search and one read, nothing more")
    }

    @Test fun nothingFoundOrNoConnectionIsANoticeAndTheSummaryIsLeftAlone() = runTest {
        var body: String? = """{"batchcomplete":true}"""
        val model = WikiPlotModel(WikiPlot(WikiGet { body }), this)
        model.open("p1", "Zzyzx")
        model.search()?.join()
        assertEquals(UiText.WIKI_NO_RESULT, model.ui.value?.notice?.key)
        body = null
        model.search()?.join()
        assertEquals(UiText.WIKI_FAILED, model.ui.value?.notice?.key)
        var used = false
        model.pick(WikiPlot.Candidate("Zzyzx", "", "https://en.wikipedia.org/wiki/Zzyzx")) { used = true }?.join()
        assertEquals(UiText.WIKI_FAILED, model.ui.value?.notice?.key)
        assertTrue(!used)
        assertEquals("plot only", WikiPlotModel.summaryWith("  ", "plot only"))
    }

    @Test fun noFinderNoSearch() {
        val model = WikiPlotModel(null, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        assertTrue(!model.offered)
        model.open("p1", "Parasite")
        assertNull(model.search())
    }
}
