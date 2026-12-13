package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.config.WebGet
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One package of a release in `latest.json`: its file name, download link, size and SHA-256. */
@Serializable
data class UpdateAsset(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * A newer Auto Flow release: its version, the Download Page ([url]), the notes' first paragraph and the
 * Android package that One-tap update installs (null when the release has none).
 */
data class UpdateNotice(val version: String, val url: String, val notes: String = "", val android: UpdateAsset? = null)

/**
 * The Download Page's `latest.json`, asked at most once a day; Home shows a newer version until the user
 * picks Later for that version. The answer is kept in `<root>/update-check.json`, so the notice also shows
 * offline. No request without [web] (tests, CI); a request carries nothing but the address.
 */
class UpdateCheck(
    private val fs: FileSystem,
    private val root: String,
    private val settings: SettingsStore,
    private val web: WebGet?,
    /** This build's version, e.g. `0.4.2 (abc1234)`. */
    private val current: String,
    private val now: () -> Long,
) {
    @Serializable
    private data class Saved(
        val checkedAtMs: Long = 0,
        val tag: String? = null,
        val url: String? = null,
        val dismissed: String? = null,
        val notes: String? = null,
        val android: UpdateAsset? = null,
    )

    private val path = joinPath(root, "update-check.json")
    private var saved = runCatching { json.decodeFromString(Saved.serializer(), fs.read(path).decodeToString()) }.getOrNull() ?: Saved()
    private val _notice = MutableStateFlow(notice())
    val notice: StateFlow<UpdateNotice?> = _notice.asStateFlow()

    suspend fun checkIfDue() {
        if (web == null) return
        if (saved.checkedAtMs > 0 && now() - saved.checkedAtMs in 0 until EVERY_MS) return
        // No answer (offline, 404, a file that fails the checks) keeps the last one; either way the next ask is a day later.
        val found = web.text(URL, MAX_BYTES)?.let(::parse)
        save(
            if (found == null) saved.copy(checkedAtMs = now())
            else saved.copy(checkedAtMs = now(), tag = found.tag, url = found.page, notes = found.notes, android = found.android),
        )
    }

    /** Later: no notice for this version; a newer one shows again. */
    fun dismiss() {
        saved.tag?.let { save(saved.copy(dismissed = it)) }
    }

    private fun notice(): UpdateNotice? {
        val tag = saved.tag?.takeIf { it != saved.dismissed && newer(it, current) } ?: return null
        return saved.url?.let { UpdateNotice(tag.removePrefix("v"), it, saved.notes.orEmpty(), saved.android) }
    }

    private fun save(s: Saved) {
        saved = s
        _notice.value = notice()
        fs.createDirectories(root)
        fs.writeDurably("$path.tmp", json.encodeToString(Saved.serializer(), s).encodeToByteArray())
        fs.atomicMove("$path.tmp", path)
    }

    /** What `latest.json` says, after its checks. */
    data class Latest(val tag: String, val page: String, val notes: String, val android: UpdateAsset?)

    companion object {
        const val URL = "https://alalkipgen.github.io/Auto-Flow/latest.json"
        const val PAGE = "https://alalkipgen.github.io/Auto-Flow/"
        const val DOWNLOADS = "https://github.com/Alalkipgen/Auto-Flow/releases/download/v"
        const val EVERY_MS = 24L * 60 * 60 * 1000
        const val MAX_BYTES = 64 * 1024
        private const val MAX_NOTES = 500
        private val SEMVER = Regex("""\d{1,6}\.\d{1,6}\.\d{1,6}""")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * The checks of `latest.json` (the same as tools/site-build.py's): schema 1, a plain `X.Y.Z` version
         * with its `vX.Y.Z` tag, the page on this repository's Pages, and every package linked under this
         * repository's release downloads (no `..`) with a 64-hex SHA-256 and a size. Null when any fails.
         */
        fun parse(text: String): Latest? {
            if (text.length > MAX_BYTES) return null
            val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            fun s(obj: JsonObject, k: String) = runCatching { obj[k]?.jsonPrimitive?.contentOrNull }.getOrNull()
            if (runCatching { o["schema"]?.jsonPrimitive?.intOrNull }.getOrNull() != 1) return null
            val version = s(o, "version")?.takeIf { SEMVER.matches(it) } ?: return null
            val tag = s(o, "tag")?.takeIf { it == "v$version" } ?: return null
            val page = s(o, "page")?.takeIf { it.startsWith(PAGE) && ".." !in it } ?: return null
            val assets = mutableMapOf<String, UpdateAsset>()
            for (kind in listOf("android", "windows", "linux", "source")) {
                val a = o[kind] ?: continue
                val obj = a as? JsonObject ?: return null
                val asset = UpdateAsset(
                    name = s(obj, "name")?.takeIf { it.isNotBlank() && '/' !in it && ".." !in it } ?: return null,
                    url = s(obj, "url")?.takeIf { it.startsWith(DOWNLOADS) && ".." !in it } ?: return null,
                    bytes = runCatching { obj["bytes"]?.jsonPrimitive?.longOrNull }.getOrNull()?.takeIf { it > 0 } ?: return null,
                    sha256 = s(obj, "sha256")?.takeIf { SHA256.matches(it) } ?: return null,
                )
                if (!asset.url.startsWith("$DOWNLOADS$version/")) return null
                assets[kind] = asset
            }
            return Latest(tag, page, s(o, "notes").orEmpty().trim().take(MAX_NOTES), assets["android"])
        }

        /** True when [tag] (`v1.0.0`) is a higher version than [current] (`0.4.2 (abc1234)`); false when either is unreadable. */
        fun newer(tag: String, current: String): Boolean {
            val a = version(tag) ?: return false
            val b = version(current) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        private fun version(s: String): List<Int>? = s.trim().removePrefix("v").takeWhile { it.isDigit() || it == '.' }
            .split('.').takeIf { parts -> parts.isNotEmpty() && parts.all { it.isNotEmpty() && it.length <= 6 } }?.map { it.toInt() }
    }
}
