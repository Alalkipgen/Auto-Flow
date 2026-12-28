package io.github.alalkipgen.autoflow.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The links Link import takes, and what it refuses before any request (docs/specs/link-import.md). */
class LinkUrlsTest {
    private fun site(text: String) = LinkUrls.classify(text)?.site

    @Test
    fun takesOneVideoOnEachSite() {
        assertEquals(LinkSite.YOUTUBE, site("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(LinkSite.YOUTUBE, site("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals(LinkSite.YOUTUBE, site("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals(LinkSite.YOUTUBE, site("https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123"))
        assertEquals(LinkSite.FACEBOOK, site("https://www.facebook.com/NASA/videos/1234567890123456/"))
        assertEquals(LinkSite.FACEBOOK, site("https://www.facebook.com/reel/1234567890123456"))
        assertEquals(LinkSite.FACEBOOK, site("https://www.facebook.com/watch?v=1234567890123456"))
        assertEquals(LinkSite.FACEBOOK, site("https://www.facebook.com/share/v/1AbCdEfGh/"))
        assertEquals(LinkSite.FACEBOOK, site("https://www.facebook.com/share/r/1AbCdEfGh/"))
        assertEquals(LinkSite.FACEBOOK, site("https://fb.watch/abcDEF123/"))
        assertEquals(LinkSite.TIKTOK, site("https://www.tiktok.com/@nasa/video/7702504724049743117"))
        assertEquals(LinkSite.TIKTOK, site("https://vm.tiktok.com/ZMabc123/"))
        assertEquals(LinkSite.TIKTOK, site("https://vt.tiktok.com/ZSabc123/"))
        assertEquals(LinkSite.TIKTOK, site("https://www.tiktok.com/t/ZTabc123/"))
        assertEquals(LinkSite.VK, site("https://vk.com/video-30315369_456242308"))
        assertEquals(LinkSite.VK, site("https://vkvideo.ru/video-30315369_456242969"))
        assertEquals(LinkSite.VK, site("https://vk.com/clip-30315369_456242308"))
        assertEquals(LinkSite.VK, site("https://vk.com/roscosmos?z=video-30315369_456242308%2Fpl_-30315369_-2"))
        assertEquals(LinkSite.VK, site("https://vk.com/video_ext.php?oid=-30315369&id=456242308"))
        assertEquals(LinkSite.VK, site("https://m.vk.ru/video-30315369_456242308"))
        assertEquals(LinkSite.INSTAGRAM, site("https://www.instagram.com/p/DbYmqpplO_N/"))
        assertEquals(LinkSite.INSTAGRAM, site("https://www.instagram.com/reel/DeTUk4sDSp-/?igsh=abc"))
        assertEquals(LinkSite.INSTAGRAM, site("https://instagram.com/nasa/reel/DeTUk4sDSp-/"))
        assertEquals(LinkSite.DIRECT, site("https://images-assets.nasa.gov/video/a/a~orig.MP4"))
        assertEquals(LinkSite.DIRECT, site("https://download.blender.org/demo/movies/BBB/bbb.webm"))
    }

    @Test
    fun readsTheLinkOutOfAShareTextAndAsksOverHttps() {
        assertEquals(LinkTarget(LinkSite.YOUTUBE, "https://youtu.be/dQw4w9WgXcQ"), LinkUrls.classify("Watch this! youtu.be/dQw4w9WgXcQ."))
        assertEquals("https://www.tiktok.com/@nasa/video/7702504724049743117",
            LinkUrls.classify("see e.g. file.mp4 then http://www.tiktok.com/@nasa/video/7702504724049743117 ok")?.url)
    }

    @Test
    fun refusesWhatIsNotOneVideo() {
        listOf(
            "https://www.youtube.com/playlist?list=PL123",
            "https://www.youtube.com/@NASA",
            "https://www.youtube.com/channel/UC123",
            "https://www.youtube.com/watch?v=short",
            "https://www.facebook.com/NASA",
            "https://www.tiktok.com/@nasa",
            "https://vimeo.com/123456",
            "https://x.com/NASA/status/2137259591411085513",
            "https://vk.com/roscosmos",
            "https://vk.com/video-30315369",
            "https://vk.com/video_ext.php?oid=-30315369",
            "https://www.instagram.com/nasa/",
            "https://www.instagram.com/stories/nasa/3310536259357233439/",
            "http://example.com/video.mp4",
            "https://example.com/page.html",
            "https://www.youtube.com:8443/watch?v=dQw4w9WgXcQ",
            "no link at all",
            "",
        ).forEach { assertNull(LinkUrls.classify(it), it) }
    }
}
