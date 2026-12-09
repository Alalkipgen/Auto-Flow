package io.github.alalkipgen.autoflow.core.subtitles

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A name kept the same in every line: original → Burmese (the names list). */
@Serializable
@SerialName("TranslateName")
data class TranslateName(val from: String, val my: String)

/**
 * What a SUB_TRANSLATE job was asked (written once at enqueue, `.cache/jobs/<job>/request.json`): the `st` version it
 * read ([base], immutable), the options, and every batch of cue ids (item `b<first id>`).
 */
@Serializable
@SerialName("TranslateRequest")
data class TranslateRequest(
    val base: String,
    val style: String,
    val names: List<TranslateName> = emptyList(),
    val replaceEdited: Boolean = false,
    val contextLines: Int = 5,
    val batches: List<List<String>>,
    /** Null = the v1 prompts; `dub-v2` / `subtitles-v2` = the v2 rule pack chosen when the job started. */
    val prompts: String? = null,
    /** A Dubbing project's story memory when the job started; never written while there is none. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val memory: io.github.alalkipgen.autoflow.core.prompt.StoryFacts? = null,
    /** A Dubbing project's speakers when the job started; never written while there are none. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val cast: TranslateCast? = null,
    /** Manual AI chosen on the confirm card — each batch waits for a pasted answer; never written while off. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val manual: Boolean = false,
)

/** The Burmese of one line and the [myFrom] stamp of the original it was made from. */
@Serializable
@SerialName("TranslatedLine")
data class TranslatedLine(val id: String, val textMy: String, val myFrom: String)

/**
 * A saved batch (`b<id>.json`): its lines, or why the model's answer could not be used ([failed]; the batch failed
 * alone). Validate and repair: [unresolved] = ids still unusable after the repair rounds (they stay untranslated); [refused] = the
 * AI declined the batch (a safety block), shown as its own notice.
 */
@Serializable
@SerialName("TranslatedBatch")
data class TranslatedBatch(
    val lines: List<TranslatedLine> = emptyList(),
    val failed: String? = null,
    val unresolved: List<String> = emptyList(),
    val refused: Boolean = false,
)

/** Which lines Translate sends and how its answer joins a version (docs/specs/subtitles.md, Translate); pure. */
object SubtitleTranslate {
    /**
     * Lines with text that have no Burmese for their current original ("Only new or changed lines"). A line whose
     * Burmese the owner typed is skipped unless [replaceEdited] ("Also replace my edits") — then it is sent again.
     */
    fun todo(doc: SubtitleDoc, replaceEdited: Boolean): List<SubtitleCue> = SubtitleOps.sort(doc).cues.filter { c ->
        c.text.isNotBlank() && if (c.myEdited) replaceEdited else c.textMy.isNullOrBlank() || c.myFrom != myHash(c.text)
    }

    fun batches(todo: List<SubtitleCue>, batchLines: Int): List<List<String>> = todo.map { it.id }.chunked(batchLines.coerceAtLeast(1))

    /** The job item of [batch] (`b` + its first cue id); an empty batch (only in a damaged request file) is just `b`. */
    fun item(batch: List<String>): String = "b${batch.firstOrNull().orEmpty()}"

    /** Up to [n] lines just before cue [firstId] in time order (their original and Burmese) — context, never sent to change. */
    fun context(doc: SubtitleDoc, firstId: String, n: Int): List<SubtitleCue> {
        val cues = SubtitleOps.sort(doc).cues
        val at = cues.indexOfFirst { it.id == firstId }.takeIf { it >= 0 } ?: return emptyList()
        return cues.subList(maxOf(0, at - n), at)
    }

    /**
     * [lines] put into [doc]: a line gets its Burmese only while its original is still the one translated (same
     * `myFrom`); `myEdited` is cleared. Returns the new document and how many lines changed.
     */
    fun apply(doc: SubtitleDoc, lines: List<TranslatedLine>): Pair<SubtitleDoc, Int> {
        val byId = lines.associateBy { it.id }
        var n = 0
        val cues = doc.cues.map { c ->
            val t = byId[c.id]?.takeIf { it.myFrom == myHash(c.text) } ?: return@map c
            n++
            c.copy(textMy = t.textMy, myFrom = t.myFrom, myEdited = false)
        }
        return doc.copy(cues = cues) to n
    }
}
