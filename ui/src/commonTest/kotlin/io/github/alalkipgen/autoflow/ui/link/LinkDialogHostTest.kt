package io.github.alalkipgen.autoflow.ui.link

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.io.FileSystem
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
import io.github.alalkipgen.autoflow.core.link.LinkSiteStatus
import io.github.alalkipgen.autoflow.core.link.LinkTarget
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkDialogHostTest {
    private val fs = InMemoryFileSystem()
    private val video = LinkFile("https://cdn.example/v.mp4", bytes = 4)
    private val found = LinkFound(LinkSite.YOUTUBE, "A video", null, LinkChoice(LinkOffer(video, 1080, "avc1.640028", ext = "mp4"), "mp4"))
    private var looks = 0
    private val lookup = LinkLookup { looks++; LinkLook.Found(found) }
    private val files = object : LinkFiles {
        override suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch {
            fs.writeDurably(to, byteArrayOf(1, 2, 3, 4)); progress(4); return LinkFetch.Done
        }
        override fun clear(to: String) { fs.deleteFile(to) }
    }

    private fun host(scope: kotlinx.coroutines.CoroutineScope, status: (LinkSite) -> LinkSiteStatus = { LinkSiteStatus() }) =
        LinkDialogHost(LinkImport(lookup, files, fs, null, "/app/cache/linkimport", status), scope)

    @Test fun withoutAWindowAVideoPickGoesStraightToThePicker() = runTest {
        val host = host(backgroundScope)
        val picker = LinkPicker(FakePicker(files = listOf("/movies/a.mp4")), host)
        assertEquals(PlatformResult.Ok(listOf("/movies/a.mp4")), picker.pickVideo("Pick the video"))
        assertNull(host.state.value)
        // Other picks never open the dialog, window or not.
        host.attach()
        assertEquals(PlatformResult.Ok(listOf("/movies/a.mp4")), picker.pickFiles("Song", setOf("mp3")))
        assertNull(host.state.value)
    }

    @Test fun aDownloadedLinkAnswersThePickWithItsFile() = runTest {
        val host = host(backgroundScope)
        host.attach()
        val picker = LinkPicker(FakePicker(files = listOf("/movies/a.mp4")), host)
        val pick = async { picker.pickVideo("Pick the video to dub") }
        assertEquals("Pick the video to dub", host.state.first { it != null }!!.title)
        host.edit("watch this https://youtu.be/dQw4w9WgXcQ")
        host.look()
        assertEquals(LinkStep.Enter, host.state.value!!.step, "nothing is looked up before the rights switch is on")
        host.rights(true)
        host.look()
        val step = host.state.first { it?.step is LinkStep.Found }!!.step as LinkStep.Found
        assertEquals(1080, step.look.found.choice.offer.height)
        host.download()
        val r = assertIs<PlatformResult.Ok<List<String>>>(pick.await())
        val path = r.value.single()
        assertTrue(path.startsWith("/app/cache/linkimport/link-") && path.endsWith(".mp4"), path)
        assertTrue(fs.exists(path))
        assertTrue(LinkImport.linkOf(fs, path)!!.contains("dQw4w9WgXcQ"), "the link is kept next to the file for the import")
        assertNull(LinkImport.linkOf(fs, "/movies/a.mp4"), "a picked file has none")
        assertNull(host.state.value, "the dialog closes with the answer")
    }

    /** A 1080p default with its size read, and a 720p choice whose size is not read yet. */
    private class Qualities(private val fs: InMemoryFileSystem, big: Long = 4) {
        val high = LinkChoice(LinkOffer(LinkFile("https://cdn.example/1080", bytes = big), 1080, "avc1.640028"), "mp4")
        val low = LinkChoice(LinkOffer(LinkFile("https://cdn.example/720"), 720, "avc1.4d401f"), "mp4")
        val looked = mutableListOf<LinkTarget>()
        var probes = 0
        val downloads = mutableListOf<String>()
        /** How many downloads answer that the link ran out. */
        var expire = 0
        /** The heights the site still offers on a fresh lookup. */
        var offered = listOf(1080, 720)

        val lookup = object : LinkLookup {
            override suspend fun look(target: LinkTarget): LinkLook {
                looked += target
                val offers = listOf(high, low).filter { it.offer.height in offered }
                val chosen = offers.firstOrNull { it.offer.height == target.height } ?: offers.first()
                return LinkLook.Found(LinkFound(LinkSite.YOUTUBE, "A video", null, chosen, offers))
            }
            override suspend fun sized(choice: LinkChoice): LinkChoice {
                probes++
                return choice.copy(offer = choice.offer.copy(picture = choice.offer.picture.copy(bytes = 3)))
            }
        }
        val files = object : LinkFiles {
            override suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch {
                downloads += file.url
                if (expire > 0) { expire--; return LinkFetch.Expired }
                fs.writeDurably(to, byteArrayOf(1, 2, 3)); progress(3); return LinkFetch.Done
            }
            override fun clear(to: String) { fs.deleteFile(to) }
        }
    }

    private fun link(q: Qualities, disk: FileSystem = fs) = LinkImport(q.lookup, q.files, disk, null, "/app/cache/linkimport")

    @Test fun aPickedQualityIsSizedOnceAtTheStartAndDownloaded() = runTest {
        val q = Qualities(fs)
        val host = LinkDialogHost(link(q), backgroundScope)
        host.attach()
        val pick = async { LinkPicker(FakePicker(), host).pickVideo("Pick") }
        host.state.first { it != null }
        host.edit("https://youtu.be/dQw4w9WgXcQ")
        host.rights(true)
        host.look()
        val step = host.state.first { it?.step is LinkStep.Found }!!.step as LinkStep.Found
        assertEquals(q.high, step.choice, "the default is picked")
        host.quality(q.low)
        assertEquals(q.low, (host.state.value!!.step as LinkStep.Found).choice)
        assertEquals(0, q.probes, "switching reads nothing")
        host.download()
        assertIs<PlatformResult.Ok<List<String>>>(pick.await())
        assertEquals(1, q.probes)
        assertEquals(listOf("https://cdn.example/720"), q.downloads)
    }

    @Test fun withSeveralQualitiesTheDiskCheckRunsWhenTheDownloadStarts() = runTest {
        val margin = DubLengthEstimate.DISK_MARGIN_BYTES
        val q = Qualities(fs, big = 10_000_000_000)
        val disk = object : FileSystem by fs { override fun freeBytes(path: String): Long = margin + 100 }
        val host = LinkDialogHost(link(q, disk), backgroundScope)
        host.attach()
        val pick = async { LinkPicker(FakePicker(), host).pickVideo("Pick") }
        host.state.first { it != null }
        host.edit("https://youtu.be/dQw4w9WgXcQ")
        host.rights(true)
        host.look()
        host.state.first { it?.step is LinkStep.Found }
        host.download()
        val failed = host.state.first { it?.step is LinkStep.Failed }!!.step as LinkStep.Failed
        assertEquals(LinkFailure.NO_SPACE, failed.reason)
        assertEquals(10_000_000_000 * 2 + margin, failed.needBytes)
        assertEquals(emptyList(), q.downloads)
        // Looking up again, the smaller quality still fits.
        host.look()
        host.state.first { it?.step is LinkStep.Found }
        host.quality(q.low)
        host.download()
        assertIs<PlatformResult.Ok<List<String>>>(pick.await())
    }

    @Test fun anExpiredLinkIsLookedUpAgainAtThePickedHeight() = runTest {
        val q = Qualities(fs)
        val import = link(q)
        val look = assertIs<LinkImport.Look.Found>(import.look("https://youtu.be/dQw4w9WgXcQ"))
        q.expire = 1
        assertIs<LinkImport.Fetched.Ok>(import.download(look, q.low) { _, _ -> })
        assertEquals(720, q.looked.last().height)
        assertEquals(listOf("https://cdn.example/720", "https://cdn.example/720"), q.downloads)
    }

    @Test fun anExpiredLinkNeverTurnsIntoAnotherQuality() = runTest {
        val q = Qualities(fs)
        val import = link(q)
        val look = assertIs<LinkImport.Look.Found>(import.look("https://youtu.be/dQw4w9WgXcQ"))
        q.expire = 1
        q.offered = listOf(1080)
        val failed = assertIs<LinkImport.Fetched.Failed>(import.download(look, q.low) { _, _ -> })
        assertEquals(LinkFailure.CHANGED, failed.reason)
        assertEquals(listOf("https://cdn.example/720"), q.downloads)
    }

    @Test fun aStoppedSiteSaysItsOwnMessageAndIsNotAsked() = runTest {
        val stopped = LinkSiteStatus(on = false, messageMy = "ခဏ ရပ်ထားတယ်", messageEn = "Paused for a fix")
        val host = host(backgroundScope) { if (it == LinkSite.TIKTOK) stopped else LinkSiteStatus() }
        host.attach()
        val pick = async { LinkPicker(FakePicker(), host).pickVideo("Pick") }
        host.state.first { it != null }
        host.edit("https://www.tiktok.com/@nasa/video/7702504724049743117")
        host.rights(true)
        host.look()
        val failed = host.state.first { it?.step is LinkStep.Failed }!!.step as LinkStep.Failed
        assertEquals(LinkFailure.STOPPED, failed.reason)
        assertEquals(stopped, failed.status)
        assertEquals(0, looks)
        host.cancel()
        assertEquals(PlatformResult.Ok(emptyList()), pick.await())
    }

    @Test fun pickAFileAndCancelAnswerThePick() = runTest {
        val host = host(backgroundScope)
        host.attach()
        val picker = LinkPicker(FakePicker(files = listOf("/movies/b.mov")), host)
        val first = async { picker.pickVideo("Pick") }
        host.state.first { it != null }
        host.pickFile()
        assertEquals(PlatformResult.Ok(listOf("/movies/b.mov")), first.await())
        val second = async { picker.pickVideo("Pick") }
        host.state.first { it != null }
        host.cancel()
        assertEquals(PlatformResult.Ok(emptyList()), second.await())
    }

    @Test fun textThatIsNotALinkThisAppTakesFailsWithoutALookup() = runTest {
        val host = host(backgroundScope)
        host.attach()
        val pick = async { LinkPicker(FakePicker(), host).pickVideo("Pick") }
        host.state.first { it != null }
        host.edit("https://www.youtube.com/playlist?list=PL123")
        host.rights(true)
        host.look()
        assertEquals(LinkFailure.NOT_A_VIDEO, (host.state.first { it?.step is LinkStep.Failed }!!.step as LinkStep.Failed).reason)
        assertEquals(0, looks)
        host.cancel()
        pick.await()
    }
}
