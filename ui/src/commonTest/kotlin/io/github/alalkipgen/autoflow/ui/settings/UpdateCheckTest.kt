package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.config.WebGet
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** A newer version in the Download Page's latest.json shows on Home — once a day, Later per version, never without network. */
class UpdateCheckTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private var answer: String? = latest("1.0.0")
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
    fun onlyAFileThatPassesItsChecksCounts() {
        val ok = UpdateCheck.parse(latest("1.0.0"))
        assertEquals("v1.0.0", ok?.tag)
        assertEquals(UpdateCheck.PAGE, ok?.page)
        assertEquals("Short notes.", ok?.notes)
        assertEquals(UpdateAsset("autoflow-1.0.0-abc1234.apk", DL + "v1.0.0/autoflow-1.0.0-abc1234.apk", 123, SHA), ok?.android)
        assertNull(UpdateCheck.parse(latest("1.0.0", schema = 2)), "an unknown schema")
        assertNull(UpdateCheck.parse(latest("1.0", tag = "v1.0")), "not X.Y.Z")
        assertNull(UpdateCheck.parse(latest("1.0.0", tag = "v1.0.1")), "the tag must be the version's")
        assertNull(UpdateCheck.parse(latest("1.0.0", page = "https://evil.example/")), "another page")
        assertNull(UpdateCheck.parse(latest("1.0.0", apkUrl = "https://evil.example/a.apk")), "a package off this repository")
        assertNull(UpdateCheck.parse(latest("1.0.0", apkUrl = DL + "v1.0.0/../x.apk")), "no ..")
        assertNull(UpdateCheck.parse(latest("1.0.0", apkUrl = DL + "v0.9.0/autoflow.apk")), "a package of another version")
        assertNull(UpdateCheck.parse(latest("1.0.0", sha = "abc")), "a SHA-256 is 64 hex")
        assertNull(UpdateCheck.parse(latest("1.0.0", bytes = 0)), "a package has a size")
        assertNull(UpdateCheck.parse(latest("1.0.0") + " ".repeat(UpdateCheck.MAX_BYTES)), "at most 64 KB")
        assertNull(UpdateCheck.parse("""{"message":"Not Found"}"""))
        assertNull(UpdateCheck.parse("not json"))
        assertNull(UpdateCheck.parse(latest("1.0.0", android = false))?.android, "a release without an APK still shows the notice")
    }

    @Test
    fun nothingIsAskedWithoutNetwork() = runTest {
        check(get = null).checkIfDue()
        assertEquals(0, calls)
        assertNull(check().notice.value)
    }

    @Test
    fun aNewerReleaseShowsAndIsAskedOnceADay() = runTest {
        val c = check()
        c.checkIfDue()
        assertEquals(UpdateNotice("1.0.0", UpdateCheck.PAGE, "Short notes.", UpdateCheck.parse(latest("1.0.0"))?.android), c.notice.value)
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
        val c = check()
        c.checkIfDue()
        c.dismiss()
        assertNull(c.notice.value)
        assertNull(check().notice.value, "Later is kept across starts")

        now += UpdateCheck.EVERY_MS
        answer = latest("1.0.1")
        c.checkIfDue()
        assertEquals("1.0.1", c.notice.value?.version)
    }

    private companion object {
        const val DL = "https://github.com/Alalkipgen/Auto-Flow/releases/download/"
        const val SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        fun latest(
            version: String, schema: Int = 1, tag: String = "v$version", page: String = UpdateCheck.PAGE,
            apkUrl: String = DL + "v$version/autoflow-$version-abc1234.apk", sha: String = SHA, bytes: Long = 123, android: Boolean = true,
        ): String {
            val apk = """"android":{"name":"autoflow-$version-abc1234.apk","url":"$apkUrl","bytes":$bytes,"sha256":"$sha"},"""
            return """{"schema":$schema,"version":"$version","tag":"$tag","date":"2026-12-20","page":"$page","notes":"Short notes.",""" +
                (if (android) apk else "") +
                """"linux":{"name":"autoflow_${version}_amd64.deb","url":"${DL}v$version/autoflow_${version}_amd64.deb","bytes":9,"sha256":"$SHA"}}"""
        }
    }
}
