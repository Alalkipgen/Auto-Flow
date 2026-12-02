package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.config.WebGet
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** M-2 (D-194 §5): a newer GitHub release shows on Home — once a day, Later per version, never in fake mode. */
class UpdateCheckTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private var answer: String? = release("v1.0.0")
    private var calls = 0
    private val web = WebGet { url, _ ->
        calls++
        assertEquals(UpdateCheck.URL, url)
        answer
    }
    private var now = 5_000_000L

    private fun check(current: String = "0.4.2 (abc1234)", get: WebGet? = web) = UpdateCheck(fs, "/a", settings, get, current) { now }

    @Test
    fun versionsCompareByNumber() {
        assertTrue(UpdateCheck.newer("v1.0.0", "0.4.2 (abc1234)"))
        assertTrue(UpdateCheck.newer("v0.10.0", "0.9.9"))
        assertTrue(UpdateCheck.newer("1.0.1", "1.0"))
        assertFalse(UpdateCheck.newer("v1.0.0", "1.0.0 (def5678)"))
        assertFalse(UpdateCheck.newer("v0.4.1", "0.4.2"))
        assertFalse(UpdateCheck.newer("nightly", "0.4.2"), "an unreadable tag is never newer")
        assertFalse(UpdateCheck.newer("v1.0.0", ""), "an unknown build shows nothing")
    }

    @Test
    fun onlyAPublishedReleaseOfThisRepoCounts() {
        assertEquals("v1.0.0" to PAGE + "v1.0.0", UpdateCheck.parse(release("v1.0.0")))
        assertNull(UpdateCheck.parse(release("v1.0.0", draft = true)))
        assertNull(UpdateCheck.parse(release("v1.0.0", prerelease = true)))
        assertNull(UpdateCheck.parse(release("v1.0.0", url = "https://evil.example/Auto-Flow/releases/tag/v1.0.0")))
        assertNull(UpdateCheck.parse("""{"message":"Not Found"}"""))
        assertNull(UpdateCheck.parse("not json"))
    }

    @Test
    fun nothingIsAskedInFakeModeOrWithoutNetwork() = runTest {
        check().checkIfDue()
        settings.update { it.copy(useFakeProviders = false) }
        check(get = null).checkIfDue()
        assertEquals(0, calls)
        assertNull(check().notice.value)
    }

    @Test
    fun aNewerReleaseShowsAndIsAskedOnceADay() = runTest {
        settings.update { it.copy(useFakeProviders = false) }
        val c = check()
        c.checkIfDue()
        assertEquals(UpdateNotice("1.0.0", PAGE + "v1.0.0"), c.notice.value)
        now += UpdateCheck.EVERY_MS - 1
        c.checkIfDue()
        assertEquals(1, calls)

        now += 1
        answer = null // offline: the last answer stays
        c.checkIfDue()
        assertEquals(2, calls)
        assertEquals("1.0.0", c.notice.value?.version)
        assertEquals("1.0.0", check().notice.value?.version, "kept for the next start, also offline")
        assertNull(check(current = "1.0.0 (def5678)").notice.value, "this build is that release")
    }

    @Test
    fun laterHidesThatVersionUntilANewerOne() = runTest {
        settings.update { it.copy(useFakeProviders = false) }
        val c = check()
        c.checkIfDue()
        c.dismiss()
        assertNull(c.notice.value)
        assertNull(check().notice.value, "Later is kept across starts")

        now += UpdateCheck.EVERY_MS
        answer = release("v1.0.1")
        c.checkIfDue()
        assertEquals("1.0.1", c.notice.value?.version)
    }

    private companion object {
        const val PAGE = "https://github.com/Alalkipgen/Auto-Flow/releases/tag/"

        fun release(tag: String, draft: Boolean = false, prerelease: Boolean = false, url: String = PAGE + tag) =
            """{"tag_name":"$tag","html_url":"$url","draft":$draft,"prerelease":$prerelease,"assets":[]}"""
    }
}
