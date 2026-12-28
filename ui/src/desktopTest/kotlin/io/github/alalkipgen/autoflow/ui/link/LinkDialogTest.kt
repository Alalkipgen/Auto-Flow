package io.github.alalkipgen.autoflow.ui.link

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFetch
import io.github.alalkipgen.autoflow.core.link.LinkFile
import io.github.alalkipgen.autoflow.core.link.LinkFiles
import io.github.alalkipgen.autoflow.core.link.LinkFound
import io.github.alalkipgen.autoflow.core.link.LinkLook
import io.github.alalkipgen.autoflow.core.link.LinkLookup
import io.github.alalkipgen.autoflow.core.link.LinkOffer
import io.github.alalkipgen.autoflow.core.link.LinkSite
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.test.Test

/** The quality chips of the link dialog (docs/specs/link-import.md, Flow). */
@OptIn(ExperimentalTestApi::class)
class LinkDialogTest {
    private fun choice(h: Int, bytes: Long?) = LinkChoice(LinkOffer(LinkFile("https://cdn.example/$h", bytes = bytes), h, "avc1.640028"), "mp4")
    private val files = object : LinkFiles {
        override suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch = LinkFetch.Done
        override fun clear(to: String) = Unit
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected")

    /** A dialog already showing [found]: its lookup answers at once. */
    private fun showing(found: LinkFound): LinkDialogHost {
        val host = LinkDialogHost(
            LinkImport(LinkLookup { LinkLook.Found(found) }, files, InMemoryFileSystem(), null, "/app/cache/linkimport"),
            scope,
        )
        host.attach()
        scope.launch { host.ask("Pick") }
        host.edit("https://youtu.be/dQw4w9WgXcQ")
        host.rights(true)
        host.look()
        return host
    }

    @Test
    fun eachQualityIsAChipAndAnUnknownSizeKeepsDownloadOn() = runComposeUiTest {
        val high = choice(1080, 850_000_000)
        val host = showing(LinkFound(LinkSite.YOUTUBE, "A video", null, high, listOf(high, choice(720, null))))
        setContent { host.state.collectAsState().value?.let { LinkSurface(it, host) } }
        onNodeWithTag("link-quality-1080p").assert(selected)
        onNodeWithTag("link-found").assertTextContains("1080p", substring = true)
        onNodeWithTag("link-quality-720p").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("link-quality-720p").assert(selected)
        onNodeWithTag("link-found").assertTextContains(UiText.LINK_SIZE_UNKNOWN.en, substring = true)
        onNodeWithTag("link-download").assertIsEnabled()
        scope.cancel()
    }

    @Test
    fun oneQualityShowsNoChips() = runComposeUiTest {
        val host = showing(LinkFound(LinkSite.DIRECT, "v.mp4", null, choice(720, 10)))
        setContent { host.state.collectAsState().value?.let { LinkSurface(it, host) } }
        onNodeWithTag("link-found").assertTextContains("720p", substring = true)
        onAllNodesWithTag("link-qualities").assertCountEquals(0)
        onNodeWithTag("link-download").assertIsEnabled()
        scope.cancel()
    }
}
