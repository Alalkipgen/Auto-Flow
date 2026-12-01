package io.github.alalkipgen.autoflow.core.watch

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A Watch Mode beat ledger, a `bl` artifact (next-level §6.9, D-174): every beat seen in the film [movieKey] at [fps],
 * numbered B001… in time order, after the windows' answers were joined (duplicates on film time dropped). [gaps] are the
 * beats the model gave that stayed invalid after the repairs (never guessed); [tokens] / [requests] what the run used.
 * Each edit writes a new ledger; the project keeps the current one in [RecapWatch].
 */
@Serializable
@SerialName("BeatLedger")
data class BeatLedger(
    val schemaVersion: Int = SCHEMA_VERSION,
    val movieKey: String,
    val fps: Double,
    val windows: Int,
    val beats: List<Beat>,
    val gaps: List<LedgerGap> = emptyList(),
    val model: String? = null,
    val tokens: Long? = null,
    val requests: Int = 0,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/** Beat [beat] of window [window] (0-based; beat 0 = the whole answer) was left out because of [reason]. */
@Serializable
@SerialName("LedgerGap")
data class LedgerGap(val window: Int, val beat: Int, val reason: String)

/**
 * `project.recap.watch` (P13-3a): the project's current ledger, the movie it was watched from ([movieKey]) and whether
 * the user approved it. While it is set, no script, voice or render runs until the ledger is approved
 * ([io.github.alalkipgen.autoflow.core.workflow.WorkflowRules.canUseLedger]); null = the project does not use Watch Mode.
 */
@Serializable
@SerialName("RecapWatch")
data class RecapWatch(
    val ledger: ArtifactId? = null,
    val movieKey: String? = null,
    val approved: Boolean = false,
)

/** Why a beat cannot be approved ([BeatLedgers.issue]); [english] for logs and the job's notes. */
enum class BeatIssue(val english: String) {
    ENDS_BEFORE_START("it ends before it starts"),
    OUTSIDE_FILM("it is outside the film"),
    TOO_SHORT("it is shorter than 1 second"),
    TOO_LONG("it is longer than 20 seconds"),
    IMPORTANCE("importance must be 1 to 5"),
    NOTHING_SEEN("what is seen is empty"),
}

/** Pure helpers for a ledger: which movie it belongs to, and whether it can be approved. */
object BeatLedgers {
    /** The movie's identity for Watch Mode: its size and length, like the other movie caches (a movie is too large to hash, D-33). */
    fun movieKey(movie: RecapMovie): String = "${movie.sizeBytes}-${movie.durationMs}"

    /** Why [beat] cannot stay in an approved ledger of a film [durationMs] long, or null (P13-3b shows it on the beat). */
    fun issue(beat: Beat, durationMs: Long): BeatIssue? {
        val len = beat.endMs - beat.startMs
        return when {
            len <= 0 -> BeatIssue.ENDS_BEFORE_START
            beat.startMs < 0 || (durationMs > 0 && beat.endMs > durationMs) -> BeatIssue.OUTSIDE_FILM
            len < BeatRules.MIN_MS -> BeatIssue.TOO_SHORT
            len > BeatRules.MAX_MS -> BeatIssue.TOO_LONG
            beat.importance !in 1..5 -> BeatIssue.IMPORTANCE
            beat.visualMy.isBlank() -> BeatIssue.NOTHING_SEEN
            else -> null
        }
    }

    /** [issue] in plain English, or null. */
    fun problem(beat: Beat, durationMs: Long): String? = issue(beat, durationMs)?.english

    /** Beat ids continue B001, B002… in time order. */
    fun numbered(ledger: BeatLedger): Boolean =
        ledger.beats.withIndex().all { (i, b) -> b.id == BeatRules.id(i + 1) } &&
            ledger.beats.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }

    /** The beats of [ledger] that cannot be approved (id → why). */
    fun problems(ledger: BeatLedger, durationMs: Long): Map<String, String> =
        ledger.beats.mapNotNull { b -> problem(b, durationMs)?.let { b.id to it } }.toMap()
}
