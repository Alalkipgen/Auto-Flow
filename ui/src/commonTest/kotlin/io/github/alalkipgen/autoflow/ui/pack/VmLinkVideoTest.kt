package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.core.link.LinkFetch
import io.github.alalkipgen.autoflow.core.link.LinkFile
import io.github.alalkipgen.autoflow.core.link.LinkFiles
import io.github.alalkipgen.autoflow.core.link.LinkFound
import io.github.alalkipgen.autoflow.core.link.LinkLook
import io.github.alalkipgen.autoflow.core.link.LinkLookup
import io.github.alalkipgen.autoflow.core.link.LinkOffer
import io.github.alalkipgen.autoflow.core.link.LinkSite
import io.github.alalkipgen.autoflow.core.link.LinkTarget
import io.github.alalkipgen.autoflow.ui.link.LinkImport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VmLinkVideoTest {
    private val fs = InMemoryFileSystem()
    private val asked = mutableListOf<LinkTarget>()
    private var answer: LinkLook = LinkLook.Found(LinkFound(LinkSite.YOUTUBE, "Film", null,
        LinkChoice(LinkOffer(LinkFile("https://cdn.example/v.mp4", bytes = 4), 720, "avc1.640028", ext = "mp4"), "mp4")))
    private val lookup = LinkLookup { asked += it; answer }
    private val files = object : LinkFiles {
        override suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch {
            fs.writeDurably(to, byteArrayOf(1, 2, 3, 4)); progress(4); return LinkFetch.Done
        }
        override fun clear(to: String) { fs.deleteFile(to) }
    }
    private val video = VmLinkVideo(LinkImport(lookup, files, fs, null, "/home/cache/vmlink"), fs, "/home/videos")
    private val link = "https://youtu.be/dQw4w9WgXcQ"

    @Test
    fun theLinkIsFetchedAtThePhonesHeightAndKeptForTheNextRun() = runTest {
        val first = assertIs<VmLinkVideo.Got.Ok>(video.fetch(link, 720))
        assertTrue(first.path.startsWith("/home/videos/") && first.path.endsWith(".mp4"), first.path)
        assertEquals(4, fs.read(first.path).size)
        assertEquals(720, asked.single().height, "the phone video's picture height")
        assertEquals(emptyList(), fs.list("/home/cache/vmlink"), "nothing left in the download folder")
        assertEquals(first, video.fetch(link, 720), "kept by link")
        assertEquals(1, asked.size, "no second lookup")
    }

    @Test
    fun aFailedLookupSaysHowToGiveTheVideo() = runTest {
        answer = LinkLook.Failed(LinkFailure.PRIVATE)
        val failed = assertIs<VmLinkVideo.Got.Failed>(video.fetch(link, null))
        assertTrue("private" in failed.reason && "--source" in failed.reason, failed.reason)
    }
}
