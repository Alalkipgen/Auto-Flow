package io.github.alalkipgen.autoflow.core.watch

/**
 * The user's edits of a beat ledger on the Story step's Beats card (P13-3b, next-level §9, D-175). Each returns the new
 * ledger — its beats numbered B001… in time order again, so a beat moved in time may get another id — or null when the
 * edit cannot be made (no such beat, an end before its start, a merge longer than 20 s). The caller saves it as a new
 * `bl` artifact and the ledger is no longer approved; [BeatLedgers.issue] still marks what blocks the approval.
 */
object BeatEdits {
    /** Beat [id] shows [visualMy] (what is seen) and [dialogue] (what is said), both trimmed. */
    fun text(ledger: BeatLedger, id: String, visualMy: String, dialogue: String): BeatLedger? =
        change(ledger, id) { it.copy(visualMy = visualMy.trim(), dialogue = dialogue.trim()) }

    /** Beat [id] runs [startMs]…[endMs] of the film; null when it would start before 0 or end before it starts. */
    fun times(ledger: BeatLedger, id: String, startMs: Long, endMs: Long): BeatLedger? =
        if (startMs < 0 || endMs <= startMs) null else change(ledger, id) { it.copy(startMs = startMs, endMs = endMs) }

    /** Beat [id] matters [value] to the story (kept within 1–5). */
    fun importance(ledger: BeatLedger, id: String, value: Int): BeatLedger? =
        change(ledger, id) { it.copy(importance = value.coerceIn(1, 5)) }

    /** The ledger without beat [id]. */
    fun delete(ledger: BeatLedger, id: String): BeatLedger? =
        if (ledger.beats.none { it.id == id }) null else ledger.copy(beats = BeatRules.number(ledger.beats.filterNot { it.id == id }))

    /** True when beat [id] can be joined with the beat after it ([joined]). */
    fun canMerge(ledger: BeatLedger, id: String): Boolean = next(ledger, id)?.let { (a, b) -> joined(a, b) } != null

    /** Beat [id] and the one after it as one beat ([joined]); null when it is the last or the two would pass 20 s. */
    fun mergeWithNext(ledger: BeatLedger, id: String): BeatLedger? {
        val (a, b) = next(ledger, id) ?: return null
        val one = joined(a, b) ?: return null
        return ledger.copy(beats = BeatRules.number(ledger.beats.filterNot { it.id == a.id || it.id == b.id } + one))
    }

    /**
     * [a] and [b] as one beat: from the earlier start to the later end (at most [BeatRules.MAX_MS], else null), the same
     * type when both have it (else MIXED), both texts in time order, everyone in either, the higher importance.
     */
    fun joined(a: Beat, b: Beat): Beat? {
        val (first, second) = if (b.startMs < a.startMs) b to a else a to b
        val start = minOf(a.startMs, b.startMs)
        val end = maxOf(a.endMs, b.endMs)
        if (end - start > BeatRules.MAX_MS) return null
        return first.copy(
            startMs = start,
            endMs = end,
            type = if (a.type == b.type) a.type else BeatType.MIXED,
            visualMy = listOf(first.visualMy, second.visualMy).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" "),
            dialogue = listOf(first.dialogue, second.dialogue).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" "),
            castIds = (first.castIds + second.castIds).distinct(),
            importance = maxOf(a.importance, b.importance),
        )
    }

    private fun next(ledger: BeatLedger, id: String): Pair<Beat, Beat>? {
        val i = ledger.beats.indexOfFirst { it.id == id }
        return if (i < 0 || i + 1 >= ledger.beats.size) null else ledger.beats[i] to ledger.beats[i + 1]
    }

    private fun change(ledger: BeatLedger, id: String, f: (Beat) -> Beat): BeatLedger? {
        val beat = ledger.beats.firstOrNull { it.id == id } ?: return null
        val changed = f(beat)
        return if (changed == beat) ledger else ledger.copy(beats = BeatRules.number(ledger.beats.map { if (it.id == id) changed else it }))
    }
}
