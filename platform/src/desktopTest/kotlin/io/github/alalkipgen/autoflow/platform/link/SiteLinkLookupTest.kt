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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * VK and Instagram through Link import's lookup, from saved answers (the extractor library's own fixtures): stream
 * lists are dropped, the default is the best file up to 1080p, and every lower height is offered.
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
    fun vkOffersItsWholeFilesUpTo1080p() {
        val found = look(answering("video_ext.php", saved("vk-embed.html")), "https://vk.com/video-50883936_456244102")
        assertEquals(LinkSite.VK, found.site)
        assertEquals(1080, found.choice.offer.height)
        assertEquals("mp4", found.choice.container)
        assertNull(found.choice.offer.sound)
        assertEquals(listOf(1080, 720, 480, 360, 240, 144), found.choices.map { it.offer.height })
        assertTrue(found.choices.all { "/mp4_" in it.offer.picture.url })
        // VK states whole seconds, rounded down.
        assertEquals(4_651_500L, found.durationMs)
    }

    @Test
    fun instagramOffersItsSizesFromTheSignedOutAnswer() {
        val found = look(answering("/graphql/query/", saved("instagram-reel.json")), "https://www.instagram.com/reel/C9fixtREEL1/")
        assertEquals(LinkSite.INSTAGRAM, found.site)
        assertEquals(1080, found.choice.offer.height)
        assertEquals("mp4", found.choice.container)
        assertEquals(listOf(1080, 720, 480), found.choices.map { it.offer.height })
    }

    @Test
    fun onlyVkRoundsTheStatedLength() {
        assertEquals(34_500L, SiteLinkLookup.statedDuration(LinkSite.VK, 34_000L))
        assertEquals(34_000L, SiteLinkLookup.statedDuration(LinkSite.INSTAGRAM, 34_000L))
        assertNull(SiteLinkLookup.statedDuration(LinkSite.VK, 0L))
        assertNull(SiteLinkLookup.statedDuration(LinkSite.VK, null))
    }
}
