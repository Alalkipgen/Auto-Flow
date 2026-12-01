package io.github.alalkipgen.autoflow.core.watch

/** A beat the story outline says must be told, with what to say about it (P13-4, D-176). */
@kotlinx.serialization.Serializable
data class StoryAnchor(val beat: String, val note: String = "")

/**
 * Watch Mode's story outline (P13-4, D-176): one request over the approved beats → the recap's [title], the story in
 * Burmese ([summaryMy]), the beats that must be told ([anchors]) and those to leave out ([skip]); ids are ledger ids.
 */
@kotlinx.serialization.Serializable
data class StoryOutline(
    val title: String = "",
    val summaryMy: String = "",
    val anchors: List<StoryAnchor> = emptyList(),
    val skip: List<String> = emptyList(),
)

/**
 * A run of consecutive beats the script tells as one scene (P13-4, D-176): one script part / block per unit. [ranges] =
 * the beats' movie ranges with touching or overlapping ones joined (the gaps between beats are not shown).
 */
data class StoryUnit(val beats: List<Beat>) {
    init { require(beats.isNotEmpty()) { "a unit has beats" } }
    val startMs: Long get() = beats.first().startMs
    val endMs: Long get() = beats.maxOf { it.endMs }
    val ids: List<String> get() = beats.map { it.id }
    val ranges: List<Pair<Long, Long>> get() = beats.sortedBy { it.startMs }.fold(emptyList()) { acc, b ->
        val last = acc.lastOrNull()
        if (last != null && b.startMs <= last.second) acc.dropLast(1) + (last.first to maxOf(last.second, b.endMs)) else acc + (b.startMs to b.endMs)
    }
    val shownMs: Long get() = ranges.sumOf { it.second - it.first }
}

/**
 * Watch Mode's story (next-level §9 P13-4, D-176), pure: the approved ledger's beats → the units the script is written
 * over. The outline's skip list goes first (an anchor is never skipped); when the beats still run longer than the
 * recap's target, the least important ones that are not anchors go (ties: the shorter, then the later one); what is left
 * is grouped in time order into units of beats at most [GAP_MS] apart and at most [SPAN_MS] long.
 */
object WatchStory {
    const val GAP_MS = 3_000L
    const val SPAN_MS = 20_000L

    /** The beats the story tells, in time order. */
    fun pick(beats: List<Beat>, skip: Set<String>, anchors: Set<String>, targetMs: Long): List<Beat> {
        val kept = beats.filter { it.id in anchors || it.id !in skip }.sortedBy { it.startMs }.toMutableList()
        var total = kept.sumOf { it.endMs - it.startMs }
        while (total > targetMs) {
            val drop = kept.filter { it.id !in anchors }
                .minWithOrNull(compareBy<Beat>({ it.importance }, { it.endMs - it.startMs }, { -it.startMs })) ?: break
            kept.remove(drop)
            total -= drop.endMs - drop.startMs
        }
        return kept
    }

    /** [beats] (any order) grouped into units in time order. */
    fun units(beats: List<Beat>): List<StoryUnit> {
        val units = mutableListOf<MutableList<Beat>>()
        for (b in beats.sortedBy { it.startMs }) {
            val unit = units.lastOrNull()
            val end = unit?.maxOf { it.endMs }
            if (unit != null && end != null && b.startMs - end <= GAP_MS && b.endMs - unit.first().startMs <= SPAN_MS) unit += b
            else units += mutableListOf(b)
        }
        return units.map { StoryUnit(it) }
    }

    /** [pick] then [units]. */
    fun units(beats: List<Beat>, skip: Set<String>, anchors: Set<String>, targetMs: Long): List<StoryUnit> =
        units(pick(beats, skip, anchors, targetMs))
}
