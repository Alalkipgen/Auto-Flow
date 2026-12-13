package io.github.alalkipgen.autoflow.core.recap

/**
 * Pre-flight check for a Recap export: a list of warnings and blockers computed
 * entirely from project data (no render needed). Shown on the Export screen before each render.
 */
object PreflightCheck {

    /**
     * One pre-flight item. [fix] = the navigation destination to fix it, e.g. "Voice" or "Script"; [lines] = the
     * story lines it is about, each one opens on its own.
     */
    data class Item(val message: String, val kind: Kind, val fix: String? = null,
        val reason: Reason = Reason.UNKNOWN, val count: Int = 0, val lines: List<Line> = emptyList())

    /** A story line a finding is about: [n] = its number (1-based), [block] = its block id. */
    data class Line(val n: Int, val block: String)

    /** Semantic result data for UI localization; never serialized into a project. */
    enum class Reason { UNKNOWN, UNVOICED, STALE, RUNS_ON, RIGHTS, LINT, NUMBERS, AUDIO, READ_BACK, NOT_READ_BACK, MIX }

    /**
     * What the quality checks found, by block id — null = that check is off (its flag). [lint]
     * = writing findings (L7 numbers not counted), [numbers] = AMBIGUOUS numbers left in the speech, [audio] =
     * AudioCheck findings of the chosen take (measured takes only), [readBack] = each voiced block's read-back
     * (null = not read back yet), [mix] = findings of the last export's mix. Warn only: nothing here gates an export.
     */
    data class Quality(
        val lint: Map<String, Int>? = null,
        val numbers: Map<String, Int>? = null,
        val audio: Map<String, Int>? = null,
        val readBack: Map<String, Boolean?>? = null,
        val mix: Int? = null,
    )

    enum class Kind { BLOCKER, WARNING, INFO }

    /** v1 shape: the same checks on [Recap.toV2] (lossless). */
    fun check(recap: Recap, script: RecapScript?): List<Item> {
        if (script == null) return emptyList()
        val (v2, story) = recap.toV2(script)
        return check(v2, story)
    }

    /**
     * Runs all pre-flight checks for [recap] and its [story] (v2, by block, with the chosen takes).
     */
    fun check(recap: RecapV2, story: RecapStory?, lexicon: Lexicon = Lexicon.EMPTY, fit: SmartFitConfig = SmartFitConfig(),
        quality: Quality = Quality()): List<Item> {
        val items = mutableListOf<Item>()
        if (story == null) return items  // script not approved; blockers shown elsewhere

        val rows = RecapFit.rows(recap, story, lexicon, fit)

        // 1. Segments with no voice at all (a film moment has none on purpose)
        val unvoiced = rows.count { it.takeMs == null && story.blocks.getOrNull(it.segment)?.film != true }
        if (unvoiced > 0) {
            items += Item(
                "$unvoiced scene${if (unvoiced == 1) "" else "s"} without a voice take — they will play with movie sound only.",
                Kind.WARNING,
                fix = "Voice", reason = Reason.UNVOICED, count = unvoiced,
            )
        }

        // 2. Stale takes (text changed after recording)
        val stale = story.blocks.count { RecapRulesV2.isStale(recap, it, lexicon) }
        if (stale > 0) {
            items += Item(
                "$stale take${if (stale == 1) "" else "s"} are stale (the script changed after recording).",
                Kind.WARNING,
                fix = "Voice", reason = Reason.STALE, count = stale,
            )
        }

        // 3. Takes that run on by more than 2 s
        val runsOn = rows.count { it.overMs > 2_000 }
        if (runsOn > 0) {
            items += Item(
                "$runsOn scene${if (runsOn == 1) "" else "s"} where the voice is more than 2 s longer than the clip.",
                Kind.WARNING,
                fix = "Voice", reason = Reason.RUNS_ON, count = runsOn,
            )
        }

        // 4. Quality warnings: the quality checks (warn only), each with its lines
        items += quality(story, quality)

        // 5. Rights notice reminder
        if (recap.rightsConfirmed) {
            items += Item(
                "Using movie clips requires permission from the rights holder. Auto Flow makes no claim about whether " +
                    "your use qualifies as commentary, education or fair use.",
                Kind.INFO, reason = Reason.RIGHTS,
            )
        }

        return items
    }

    /** The [Quality] items of [story], in this order: lint, numbers, audio, read back (differs, then not yet), mix. */
    fun quality(story: RecapStory, q: Quality): List<Item> = buildList {
        val ids = story.blocks.mapIndexed { i, b -> b.id to Line(i + 1, b.id) }.toMap()
        fun lines(counts: Map<String, Int>?) = counts.orEmpty().filterValues { it > 0 }.keys.mapNotNull(ids::get).sortedBy { it.n }
        fun sum(counts: Map<String, Int>?, on: List<Line>) = on.sumOf { counts?.get(it.block) ?: 0 }
        lines(q.lint).takeIf { it.isNotEmpty() }?.let {
            add(Item("${it.size} line${s(it.size)} with writing warnings (lint).", Kind.WARNING, "Script", Reason.LINT, it.size, it))
        }
        lines(q.numbers).takeIf { it.isNotEmpty() }?.let {
            val n = sum(q.numbers, it)
            add(Item("$n number${s(n)} may be read wrongly — left as written.", Kind.WARNING, "Script", Reason.NUMBERS, n, it))
        }
        lines(q.audio).takeIf { it.isNotEmpty() }?.let {
            add(Item("${it.size} take${s(it.size)} with audio findings (AudioCheck).", Kind.WARNING, "Voice", Reason.AUDIO, it.size, it))
        }
        q.readBack?.let { rb ->
            val differs = rb.filterValues { it == true }.keys.mapNotNull(ids::get).sortedBy { it.n }
            if (differs.isNotEmpty()) add(Item("${differs.size} take${s(differs.size)} differ from the text by read back.", Kind.WARNING, "Voice",
                Reason.READ_BACK, differs.size, differs))
            val unread = rb.filterValues { it == null }.keys.count { it in ids }
            if (unread > 0) add(Item("$unread take${s(unread)} not read back yet.", Kind.INFO, "Voice", Reason.NOT_READ_BACK, unread))
        }
        q.mix?.takeIf { it > 0 }?.let { add(Item("The last export's mix has $it audio finding${s(it)}.", Kind.WARNING, reason = Reason.MIX, count = it)) }
    }

    private fun s(n: Int) = if (n == 1) "" else "s"
}
