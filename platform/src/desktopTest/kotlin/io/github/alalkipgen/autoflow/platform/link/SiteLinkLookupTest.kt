package io.github.alalkipgen.autoflow.platform.link

import com.alal.yft.extractor.api.ExtractorHttpClient
import com.alal.yft.extractor.api.ExtractorHttpResult
import com.alal.yft.extractor.api.ExtractorProbeResult
import com.alal.yft.extractor.api.SiteExtractionFailure
import io.github.alalkipgen.autoflow.core.link.LinkFound
import io.github.alalkipgen.autoflow.core.link.LinkLook
import io.github.alalkipgen.autoflow.core.link.LinkSite
import io.github.alalkipgen.autoflow.core.link.LinkUrls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

/**
 * Instagram through Link import's lookup, from a saved answer (the extractor library's own fixture): the default is
 * the best file up to 1080p, and every lower height is offered.
 */
class SiteLinkLookupTest {
    private fun saved(name: String) = javaClass.getResource("/link/$name")!!.readText()

    /** Answers a GET whose link holds [part] with [body]; everything else fails, so no request leaves the test. */
    private fun answering(part: String, body: String) = object : ExtractorHttpClient {
        override suspend fun get(url: String, headers: Map<String, String>, maxBodyBytes: Long): ExtractorHttpResult =
            if (url.contains(part)) ExtractorHttpResult.Success(200, body, url) else ExtractorHttpResult.Failure(SiteExtractionFailure.NETWORK)

        override suspend fun postJson(url: String, body: String, headers: Map<String, String>, maxBodyBytes: Long): ExtractorHttpResult =
            ExtractorHttpResult.Failure(SiteExtractionFailure.NETWORK)

        override suspend fun probe(url: String, headers: Map<String, String>, timeoutMillis: Long): ExtractorProbeResult =
            ExtractorProbeResult.Unsupported
    }

    private fun look(http: ExtractorHttpClient, link: String): LinkFound = runBlocking {
        val lookup = SiteLinkLookup(http, now = { 1_700_000_000_000L })
        assertIs<LinkLook.Found>(lookup.look(LinkUrls.classify(link)!!)).found
    }

    @Test
    fun instagramOffersItsSizesFromTheSignedOutAnswer() {
        val found = look(answering("/graphql/query/", saved("instagram-reel.json")), "https://www.instagram.com/reel/C9fixtREEL1/")
        assertEquals(LinkSite.INSTAGRAM, found.site)
        assertEquals(1080, found.choice.offer.height)
        assertEquals("mp4", found.choice.container)
        assertEquals(listOf(1080, 720, 480), found.choices.map { it.offer.height })
    }
}
