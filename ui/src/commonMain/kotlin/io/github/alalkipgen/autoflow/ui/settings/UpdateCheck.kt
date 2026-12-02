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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A newer Auto Flow release: its version and its GitHub release page. */
data class UpdateNotice(val version: String, val url: String)

/**
 * M-2 (D-194 §5): the latest Auto Flow release on GitHub, asked at most once a day; Home shows a newer one until the user
 * picks Later for that version. Nothing is downloaded or installed. The answer is kept in
 * `<root>/update-check.json`, so the notice also shows offline. No request in fake mode or without [web] (tests, CI).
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
    private data class Saved(val checkedAtMs: Long = 0, val tag: String? = null, val url: String? = null, val dismissed: String? = null)

    private val path = joinPath(root, "update-check.json")
    private var saved = runCatching { json.decodeFromString(Saved.serializer(), fs.read(path).decodeToString()) }.getOrNull() ?: Saved()
    private val _notice = MutableStateFlow(notice())
    val notice: StateFlow<UpdateNotice?> = _notice.asStateFlow()

    suspend fun checkIfDue() {
        if (web == null || settings.state.value.useFakeProviders) return
        if (saved.checkedAtMs > 0 && now() - saved.checkedAtMs in 0 until EVERY_MS) return
        // No answer (offline, or no release yet: 404) keeps the last one; either way the next ask is a day later.
        val found = web.text(URL, MAX_BYTES)?.let(::parse)
        save(if (found == null) saved.copy(checkedAtMs = now()) else saved.copy(checkedAtMs = now(), tag = found.first, url = found.second))
    }

    /** Later: no notice for this version; a newer one shows again. */
    fun dismiss() {
        saved.tag?.let { save(saved.copy(dismissed = it)) }
    }

    private fun notice(): UpdateNotice? {
        val tag = saved.tag?.takeIf { it != saved.dismissed && newer(it, current) } ?: return null
        return saved.url?.let { UpdateNotice(tag.removePrefix("v"), it) }
    }

    private fun save(s: Saved) {
        saved = s
        _notice.value = notice()
        fs.createDirectories(root)
        fs.writeDurably("$path.tmp", json.encodeToString(Saved.serializer(), s).encodeToByteArray())
        fs.atomicMove("$path.tmp", path)
    }

    companion object {
        const val URL = "https://api.github.com/repos/Alalkipgen/Auto-Flow/releases/latest"
        const val PAGES = "https://github.com/Alalkipgen/Auto-Flow/releases/"
        const val EVERY_MS = 24L * 60 * 60 * 1000
        private const val MAX_BYTES = 512 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        /** `tag_name` and `html_url` of a published release whose page is this repo's; null otherwise. */
        fun parse(text: String): Pair<String, String>? {
            val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            fun s(k: String) = runCatching { o[k]?.jsonPrimitive?.contentOrNull }.getOrNull()
            fun b(k: String) = runCatching { o[k]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
            if (b("draft") || b("prerelease")) return null
            val tag = s("tag_name")?.trim()?.takeIf { version(it) != null } ?: return null
            val url = s("html_url")?.takeIf { it.startsWith(PAGES) } ?: return null
            return tag to url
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
