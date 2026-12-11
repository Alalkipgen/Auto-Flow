package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.platform.getOrNull
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A plain-text report of this install for finding a problem fast — build, system, settings, model
 * config, tools, storage, today's requests, the last [CheckEverything] report and the last AI jobs. **No key**: only
 * whether one is saved, and every saved key value (and anything shaped like a key or token) is masked wherever it
 * appears. Copy puts it on the clipboard; Save writes `<root>/diagnostics/report-<time>.txt` and shares it (Android)
 * or shows its folder (Windows / Linux).
 */
class DiagnosticReport(
    private val settings: SettingsStore,
    private val secrets: SecureStorage,
    private val models: LoadedModelConfig,
    private val fs: FileSystem,
    private val root: String,
    private val tools: ToolLocator,
    private val info: AppInfo?,
    private val usage: UsageCounter?,
    private val check: CheckEverything?,
    private val jobs: () -> List<AiJob>,
    private val retired: () -> Set<String>,
    private val clipboard: Clipboard?,
    private val share: FileShare?,
    private val clock: Clock = Clock.System,
) {
    private val _notice = MutableStateFlow<UiNotice?>(null)
    /** What the last Copy / Save did. */
    val notice: StateFlow<UiNotice?> = _notice.asStateFlow()

    suspend fun text(): String {
        val s = settings.state.value
        val c = models.config
        val now = clock.now()
        val lines = buildList {
            add("Auto Flow diagnostic report (no keys)")
            add("Made: $now")
            add("Build: ${info?.version ?: "unknown"}")
            add("System: ${info?.system ?: "unknown"}")
            add("UI language: ${s.uiLanguage}")
            add("AI services: text: ${s.textService} · transcribe: ${s.transcribeService}")
            val savedKeys = (1..SecretNames.GEMINI_KEY_SLOTS).filter { secrets.get(SecretNames.geminiKey(it)).toKeyState() == KeyState.SET }
            add("Gemini keys: ${secrets.geminiKeyState().name.lowercase()} · saved: ${savedKeys.joinToString().ifEmpty { "none" }}")
            add("Chatbox AI key: ${secrets.get(SecretNames.CHATBOX_LICENSE_KEY).toKeyState().name.lowercase()}")
            add("Model config: ${models.source}")
            models.problem?.let { add("Model config problem: $it") }
            add("Text models: ${c.text.candidates.joinToString().ifEmpty { "none" }}")
            add("Voice models: ${c.tts.candidates.joinToString { "${it.id} (${it.langs.joinToString("/")})" }.ifEmpty { "none" }}")
            add("Edge voices: ${c.tts.edge.voices.size}${c.tts.edge.model.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""}")
            add("Retired this session: ${retired().joinToString().ifEmpty { "none" }}")
            add("ffmpeg: ${tools.findFfmpeg() ?: "not found"}")
            add("Budget per run: ${s.aiBudgetTokensPerRun ?: "none"} · confirm above: ${s.aiConfirmTokensPerRun}")
            add("App folder: $root · free ${fs.freeBytes(root)?.let(CheckEverything::size) ?: "unknown"}")
            add("Usage today: ${runCatching { usage?.today() }.getOrNull()?.entries?.joinToString { "${it.key} ${it.value}" }?.ifEmpty { null } ?: "none"}")
            val rows = check?.report?.value?.rows.orEmpty()
            if (rows.isEmpty()) add("Check everything: not run")
            else {
                add("Check everything:")
                rows.forEach { add("  [${it.status}] ${it.label.en} — ${it.detail.text(UiLanguage.ENGLISH)}") }
            }
            val last = jobs().takeLast(JOBS)
            if (last.isEmpty()) add("AI jobs: none")
            else {
                add("AI jobs (last ${last.size}):")
                last.forEach { j ->
                    // Items added after the start (a retry) never make "done" below zero.
                    val total = maxOf(j.initialItemCount ?: 0, j.items.size)
                    val ms = j.timings.sumOf { it.ms }
                    add("  ${j.kind} ${j.state} · ${total - j.items.size}/$total done · ${j.msPerItem?.let { "$it ms/item" } ?: "-"}" +
                        (if (ms > 0) " · ${ms} ms timed" else "") +
                        (j.tokens?.let { " · ${it.total} tokens (${it.cached} cached) in ${it.requests} requests" } ?: "") + // prompt cache order
                        (j.error?.let { " · error: $it" } ?: ""))
                }
            }
        }
        return mask(lines.joinToString("\n", postfix = "\n"))
    }

    /** Copy: the report on the clipboard. */
    suspend fun copy() {
        val c = clipboard ?: return
        _notice.value = when (val r = c.copyText(text())) {
            is PlatformResult.Ok -> UiNotice(UiText.REPORT_COPIED)
            is PlatformResult.Failed -> UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason)
            is PlatformResult.Unsupported -> UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason)
        }
    }

    /** Save: `<root>/diagnostics/report-<time>.txt`, then the share sheet (Android) or its folder (desktop). Returns the path. */
    suspend fun save(): String? {
        val dir = joinPath(root, DIR)
        val path = joinPath(dir, "report-${stamp(clock.now())}.txt")
        val written = runCatching {
            fs.createDirectories(dir)
            fs.writeDurably("$path.tmp", text().encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
        }
        written.exceptionOrNull()?.let { _notice.value = UiNotice(UiText.RESULT_DETAIL, "detail" to (it.message ?: "")); return null }
        share?.let { if (it.sharesFiles) it.share(path, MIME, "Auto Flow report") else it.openFolder(dir) }
        _notice.value = UiNotice(UiText.REPORT_SAVED, "path" to path)
        return path
    }

    /**
     * Every saved key value, then anything shaped like a Google key, a `key=` / `token=` / `access_token=` /
     * `secret=` / `password=` value or a `Bearer` token, masked.
     */
    internal fun mask(text: String): String {
        var out = text
        val names = (1..SecretNames.GEMINI_KEY_SLOTS).map(SecretNames::geminiKey) + SecretNames.CHATBOX_LICENSE_KEY
        secrets.getAll(names).getOrNull().orEmpty().values.mapNotNull { it?.trim()?.takeIf { k -> k.length >= 4 } }
            .forEach { out = out.replace(it, MASK) }
        out = GOOGLE_KEY.replace(out, MASK)
        out = BEARER.replace(out) { "${it.groupValues[1]} $MASK" }
        // `x-goog-api-key: …`, `"apiKey": "…"`: a key no longer saved and not shaped like a Google key (an old license).
        out = COLON_SECRET.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[1]}${m.groupValues[3]}${m.groupValues[4]}$MASK" }
        return QUERY_SECRET.replace(out) { "${it.groupValues[1]}=$MASK" }
    }

    companion object {
        const val DIR = "diagnostics"
        const val MIME = "text/plain"
        const val MASK = "••••"
        private const val JOBS = 10
        private val GOOGLE_KEY = Regex("AIza[0-9A-Za-z_\\-]{8,}")
        private val QUERY_SECRET = Regex(
            "(?i)\\b(key|api_?key|token|access_?token|refresh_?token|id_?token|client_?secret|secret|password|passwd|pwd|" +
                "trustedclienttoken|authorization)=([^&\\s\"']+)",
        )
        private val BEARER = Regex("(?i)\\b(Bearer)\\s+[A-Za-z0-9._~+/\\-]+=*")
        /** A header or JSON field named like a secret, then `:` and its value (an auth scheme word goes with it). */
        private val COLON_SECRET = Regex(
            "(?i)([\"']?)\\b(x-goog-api-key|x-api-key|api[_-]?key|license[_-]?key|licen[cs]e|access[_-]?token|refresh[_-]?token|" +
                "id[_-]?token|client[_-]?secret|secret|password|passwd|authorization|token)\\1(\\s*:\\s*)([\"']?)" +
                "(?!(?:(?:Basic|Bearer|Token)\\s+)?$MASK)(?:(?:Basic|Bearer|Token)\\s+)?[^\\s\"',;}&]+",
        )

        private fun stamp(t: Instant): String = t.toString().take(19).replace(":", "").replace("-", "").replace("T", "-")
    }
}
