package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.dubbing.AuditIssue
import io.github.alalkipgen.autoflow.ai.dubbing.AuditLine
import io.github.alalkipgen.autoflow.ai.dubbing.AuditVerdict
import io.github.alalkipgen.autoflow.ai.dubbing.DubAuditor
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.ui.jobs.pauseText
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.dubbing.DubCast
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.BurmesePronouns
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One flagged line: [id] (#[n]) says [old]; the auditor offers [new] for [issues]; [applied] = Apply went through, [stale] = the line changed since. */
data class DubAuditRow(val id: String, val n: Int, val issues: List<AuditIssue>, val old: String, val new: String,
    val applied: Boolean = false, val stale: Boolean = false)

/**
 * ✨ Check lines of project [dir]: [busy] while asking ([done] of [total] lines answered so far), then the flagged
 * [rows], how many lines are still without an answer ([unresolved]) and why the run stopped ([error]).
 */
data class DubAuditRun(val dir: String, val busy: Boolean = true, val done: Int = 0, val total: Int = 0,
    val rows: List<DubAuditRow> = emptyList(), val checked: Int = 0, val unresolved: Int = 0, val error: String? = null)

/** What ✨ Check lines would send: [lines] of the script, [todo] of them not checked yet in this form, [estimate] for those. */
data class DubAuditPlan(val lines: Int, val todo: Int, val estimate: CostEstimate)

/** A saved verdict (`.cache/dub-audit.json`): the issue names and the suggested line. */
@Serializable
@SerialName("DubAuditSaved")
data class DubAuditSaved(val issues: List<String> = emptyList(), val fixMy: String? = null)

/** Every verdict of a project's checks, by line key (the line's id, original, Burmese, limit and speakers). */
@Serializable
@SerialName("DubAuditCache")
data class DubAuditCache(val schemaVersion: Int = 1, val lines: Map<String, DubAuditSaved> = emptyMap())

/**
 * ✨ Check lines: the dub auditor ([DubAuditor]) over the Dub script's spoken lines, in chunks
 * of [chunk] lines, each with its original, its syllable limit and — with speakers — who says
 * it to whom. It only flags meaning drift, pronoun mismatch, Latin letters and length. Every answered chunk is saved at
 * once to `<project>/.cache/dub-audit.json` by line key, so a run that stopped (closed app, busy AI) sends only the rest,
 * and a line that did not change is never asked again. Answers are suggestions: nothing changes until the user applies
 * a line, and a line that changed since is not applied. One run at a time for the whole app.
 */
class DubAuditModel(
    private val fs: FileSystem,
    private val auditor: DubAuditor?,
    private val scope: CoroutineScope,
    private val rates: CostRates = CostRates(),
    private val pronouns: BurmesePronouns = BurmesePronouns(),
    /** Lint's syllable rate: a line may have its slot seconds × this many syllables (L6). */
    private val maxSyllablesPerSecond: Double = 4.0,
    private val chunk: Int = CHUNK,
) {
    private val _run = MutableStateFlow<DubAuditRun?>(null)
    val run: StateFlow<DubAuditRun?> = _run.asStateFlow()
    val available: Boolean get() = auditor != null

    private data class Ask(val line: AuditLine, val key: String, val n: Int)

    private fun asks(open: OpenProject, doc: SubtitleDoc, rows: List<DubScriptRow>, cast: TranslateCast?): List<Ask> {
        val original = doc.cues.associate { it.id to it.text }
        val gender = cast?.speakers?.associate { it.id to it.gender.name }.orEmpty()
        return rows.filter { it.spoken.isNotBlank() && !original[it.id].isNullOrBlank() }.map { r ->
            val max = (r.slotMs / 1000.0 * maxSyllablesPerSecond).toInt().takeIf { r.slotMs > 0 }
            val line = AuditLine(r.id, original.getValue(r.id)!!, r.spoken, max)
            val c = cast?.lines?.get(r.id)
            val key = Sha256.hex(listOf(r.id, line.original, line.textMy, "$max", c?.speaker.orEmpty(), c?.listener.orEmpty(),
                gender[c?.speaker].orEmpty(), gender[c?.listener].orEmpty()).joinToString("\u0000").encodeToByteArray())
            Ask(line, key, r.n)
        }
    }

    private fun castOf(open: OpenProject, doc: SubtitleDoc, speakers: Boolean): TranslateCast? =
        if (!speakers) null else DubCast.of(doc, open.project.dubbing?.speakers.orEmpty(), open.project.characters, pronouns)

    fun plan(open: OpenProject, doc: SubtitleDoc, rows: List<DubScriptRow>, speakers: Boolean): DubAuditPlan {
        val asks = asks(open, doc, rows, castOf(open, doc, speakers))
        val saved = cache(open.dir).lines
        val todo = asks.filter { it.key !in saved }
        val parts = todo.chunked(chunk.coerceAtLeast(1)).map { part -> CostEstimate.text(part.sumOf { it.line.original.length + it.line.textMy.length }, rates) }
        val e = CostEstimate(parts.sumOf { it.lowTokens }, parts.sumOf { it.highTokens }, parts.sumOf { it.requests }, 0, parts.sumOf { it.seconds })
        return DubAuditPlan(asks.size, todo.size, e)
    }

    /** The flagged lines the saved checks have for the script as it is now (lines changed since are not among them). */
    fun saved(open: OpenProject, doc: SubtitleDoc, rows: List<DubScriptRow>, speakers: Boolean): DubAuditRun? {
        val asks = asks(open, doc, rows, castOf(open, doc, speakers))
        val saved = cache(open.dir).lines
        val known = asks.filter { it.key in saved }
        if (known.isEmpty()) return null
        return DubAuditRun(open.dir, busy = false, done = known.size, total = asks.size, rows = flagged(known, saved), checked = known.size)
    }

    /** Asks every line not checked yet (chunk by chunk, each saved at once); the flagged lines of the whole script come back. */
    /** [manual]: Manual AI for this run — each chunk waits for a pasted answer. */
    fun start(open: OpenProject, doc: SubtitleDoc, rows: List<DubScriptRow>, speakers: Boolean, manual: Boolean = false): Job? {
        val a = auditor ?: return null
        if (_run.value?.busy == true) return null
        val cast = castOf(open, doc, speakers)
        val asks = asks(open, doc, rows, cast)
        val todo = asks.filter { it.key !in cache(open.dir).lines }
        _run.value = DubAuditRun(open.dir, done = asks.size - todo.size, total = asks.size)
        return scope.launch(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(manual)) {
            var error: String? = null
            try {
                for (part in todo.chunked(chunk.coerceAtLeast(1))) {
                    val r = try { a.audit(part.map { it.line }, doc.lang, cast) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                    when (r) {
                        is AiResult.Ok -> {
                            val keys = part.associate { it.line.id to it.key }
                            save(open.dir, r.value.verdicts.mapNotNull { (id, v) -> keys[id]?.let { it to v } }.toMap())
                            if (error == null) error = r.value.unresolved.values.firstOrNull()
                            _run.value = _run.value?.copy(done = (_run.value?.done ?: 0) + part.size)
                        }
                        is AiResult.RateLimited -> { error = r.message.ifBlank { "rate limited" }; break }
                        is AiResult.Failed -> { error = if (r.isBusy()) r.pauseText(a.service, "Check again to go on.") else r.msg.ifBlank { r.code }; break }
                        is AiResult.Deferred -> { error = r.instruction; break }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The answers could not be saved (a full disk): the run stops and says why.
                error = e.message ?: e::class.simpleName
            } finally {
                // Done, stopped or failed: never left busy; what was saved shows.
                val saved = cache(open.dir).lines
                val known = asks.filter { it.key in saved }
                _run.value = DubAuditRun(open.dir, false, known.size, asks.size, flagged(known, saved), known.size, asks.size - known.size, error)
            }
        }
    }

    /** After Apply: [ok] = the line was changed, false = it had changed since the check (not applied). */
    fun applied(id: String, ok: Boolean) {
        _run.value = _run.value?.let { r -> r.copy(rows = r.rows.map { if (it.id == id) it.copy(applied = ok, stale = !ok) else it }) }
    }

    /** Shows the saved results of [dir] again (null = none). */
    fun show(run: DubAuditRun?) { if (_run.value?.busy != true) _run.value = run }

    fun dismiss() { if (_run.value?.busy != true) _run.value = null }

    private fun flagged(known: List<Ask>, saved: Map<String, DubAuditSaved>): List<DubAuditRow> = known.mapNotNull { a ->
        val s = saved.getValue(a.key)
        val issues = s.issues.mapNotNull { n -> AuditIssue.entries.firstOrNull { it.name == n } }
        val fix = s.fixMy?.takeIf { issues.isNotEmpty() && it != a.line.textMy } ?: return@mapNotNull null
        DubAuditRow(a.line.id, a.n, issues, a.line.textMy, fix)
    }

    private fun path(dir: String) = joinPath(joinPath(dir, ".cache"), FILE)

    private fun cache(dir: String): DubAuditCache = runCatching {
        CoreJson.decodeFromString(DubAuditCache.serializer(), fs.read(path(dir)).decodeToString())
    }.getOrNull() ?: DubAuditCache()

    private fun save(dir: String, verdicts: Map<String, AuditVerdict>) {
        if (verdicts.isEmpty()) return
        val next = cache(dir).let { c -> c.copy(lines = c.lines + verdicts.mapValues { (_, v) -> DubAuditSaved(v.issues.map { it.name }, v.fixMy) }) }
        fs.createDirectories(joinPath(dir, ".cache"))
        val p = path(dir)
        fs.writeDurably("$p.tmp", CoreJson.encodeToString(DubAuditCache.serializer(), next).encodeToByteArray())
        fs.atomicMove("$p.tmp", p)
    }

    companion object {
        const val CHUNK = 30
        const val FILE = "dub-audit.json"
    }
}
