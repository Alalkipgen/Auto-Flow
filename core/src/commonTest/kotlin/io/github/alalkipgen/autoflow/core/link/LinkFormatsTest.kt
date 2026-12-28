package io.github.alalkipgen.autoflow.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The fixed format choice: AVC then VP9, never AV1, best height up to 1080p; AAC then Opus; MP4 only for AVC + AAC. */
class LinkFormatsTest {
    private fun pair(h: Int, v: String, a: String, bitrate: Long = 0) =
        LinkOffer(LinkFile("https://v/$h$v", bytes = 100), h, v, LinkFile("https://a/$a", bytes = 10), a, bitrate = bitrate)

    private fun whole(h: Int?, v: String? = null, ext: String = "mp4") = LinkOffer(LinkFile("https://w/$h", bytes = 50), h, v, ext = ext)

    @Test
    fun thePairIsTheBestHeightThenAvcThenAac() {
        val offers = listOf(
            pair(2160, "vp09.00.50.08", "opus"), pair(1080, "av01.0.08M.08", "mp4a.40.2"),
            pair(1080, "vp09.00.40.08", "opus"), pair(1080, "avc1.640028", "opus"), pair(1080, "avc1.640028", "mp4a.40.2"),
            pair(720, "avc1.4d401f", "mp4a.40.2"),
        )
        val c = LinkFormats.choose(offers)!!
        assertEquals(1080, c.offer.height)
        assertEquals("avc1.640028", c.offer.videoCodec)
        assertEquals("mp4a.40.2", c.offer.audioCodec)
        assertEquals("mp4", c.container)
        assertEquals(110L, c.bytes)
    }

    @Test
    fun vp9OrOpusGoesIntoMkv() {
        assertEquals("mkv", LinkFormats.choose(listOf(pair(1080, "vp09.00.40.08", "mp4a.40.2")))!!.container)
        assertEquals("mkv", LinkFormats.choose(listOf(pair(1080, "avc1.640028", "opus")))!!.container)
        // A 1080p VP9 pair is taken before a 720p AVC one: the height comes first.
        assertEquals(1080, LinkFormats.choose(listOf(pair(720, "avc1.4d401f", "mp4a.40.2"), pair(1080, "vp09.00.40.08", "opus")))!!.offer.height)
    }

    @Test
    fun withNoPairTheBestWholeFileUpTo1080p() {
        val c = LinkFormats.choose(listOf(whole(1440), whole(720), whole(1080, "av01.0.08M.08"), whole(480), pair(1080, "av01.0.08M.08", "opus")))!!
        assertEquals(720, c.offer.height)
        assertEquals("mp4", c.container)
        assertEquals(50L, c.bytes)
        assertEquals("webm", LinkFormats.choose(listOf(whole(null, ext = "webm")))!!.container)
    }

    @Test
    fun aWantedHeightComesFirstWhenOffered() {
        val offers = listOf(pair(1080, "avc1.640028", "mp4a.40.2"), pair(720, "avc1.4d401f", "mp4a.40.2"))
        assertEquals(720, LinkFormats.choose(offers, height = 720)!!.offer.height, "the phone video's height")
        assertEquals(1080, LinkFormats.choose(offers, height = 480)!!.offer.height, "not offered: the usual choice")
    }

    @Test
    fun nothingUsableIsNull() {
        assertNull(LinkFormats.choose(emptyList()))
        assertNull(LinkFormats.choose(listOf(pair(1080, "av01.0.08M.08", "mp4a.40.2"), whole(2160), whole(720, "hev1.1.6.L93.B0"))))
    }

    @Test
    fun oneChoiceForEachHeightUpTo1080pHighestFirst() {
        val offers = listOf(
            pair(2160, "vp09.00.50.08", "opus"), pair(1080, "avc1.640028", "mp4a.40.2"), pair(1080, "vp09.00.40.08", "opus"),
            pair(720, "vp09.00.31.08", "opus"), pair(720, "avc1.4d401f", "mp4a.40.2"), pair(480, "av01.0.04M.08", "opus"),
            whole(360), whole(null),
        )
        val choices = LinkFormats.choices(offers, LinkFormats.choose(offers)!!)
        assertEquals(listOf<Int?>(1080, 720, 360), choices.map { it.offer.height }, "no 4K, no AV1-only height")
        assertEquals(listOf("avc1.640028", "avc1.4d401f", null), choices.map { it.offer.videoCodec })
        assertEquals(listOf("mp4", "mp4", "mp4"), choices.map { it.container })
    }

    @Test
    fun theDefaultStaysAmongTheChoicesAtItsHeight() {
        val offers = listOf(pair(1080, "avc1.640028", "mp4a.40.2"), pair(720, "avc1.4d401f", "mp4a.40.2"))
        val wanted = LinkFormats.choose(offers, height = 720)!!
        assertEquals(listOf<Int?>(1080, 720), LinkFormats.choices(offers, wanted).map { it.offer.height })
        assertEquals(wanted, LinkFormats.choices(offers, wanted)[1])
        val unsized = LinkFormats.choose(listOf(whole(null, ext = "webm")))!!
        assertEquals(listOf(unsized), LinkFormats.choices(listOf(unsized.offer, whole(480)), unsized))
    }

    @Test
    fun anUnknownSizeIsNull() {
        val o = LinkOffer(LinkFile("https://v"), 1080, "avc1.640028", LinkFile("https://a", bytes = 10), "mp4a.40.2")
        assertNull(LinkChoice(o, "mp4").bytes)
    }
}
