package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.Gate

/** Movie Recap gates. Pure functions; the UI only reflects their result. */
object RecapRules {
    fun canImportMovie(recap: Recap): Gate = Gate.of(recap.rightsConfirmed to Blocker.NO_RIGHTS)

    fun canFindScenes(recap: Recap): Gate = Gate.of(
        recap.rightsConfirmed to Blocker.NO_RIGHTS,
        (recap.movie != null) to Blocker.NO_MOVIE,
    )

    /** Gemini needs something to retell: the typed summary or subtitles. */
    fun canGenerateScript(recap: Recap, summary: String, subtitles: String): Gate = Gate.of(
        recap.picked.isNotEmpty() to Blocker.NO_PICKED_SCENES,
        (summary.isNotBlank() || subtitles.isNotBlank()) to Blocker.NO_SCRIPT_SOURCE,
    )

    fun canWriteManually(recap: Recap): Gate = Gate.of(recap.picked.isNotEmpty() to Blocker.NO_PICKED_SCENES)

    /** The script's segments are exactly the picked scenes (same times, same order). */
    fun isCurrent(recap: Recap, script: RecapScript?): Boolean =
        script != null && script.segments.map { it.startMs to it.endMs } == recap.picked.map { it.startMs to it.endMs }

    fun canApproveScript(recap: Recap, script: RecapScript?): Gate = when {
        script == null -> Gate(listOf(Blocker.NO_SCRIPT))
        !isCurrent(recap, script) -> Gate(listOf(Blocker.SCRIPT_OUTDATED))
        script.segments.any { it.textMy.isBlank() } -> Gate(listOf(Blocker.BLANK_SEGMENT))
        else -> Gate.ALLOWED
    }

    fun canVoice(recap: Recap, script: RecapScript?): Gate = when {
        script == null -> Gate(listOf(Blocker.NO_SCRIPT))
        !isCurrent(recap, script) -> Gate(listOf(Blocker.SCRIPT_OUTDATED))
        !recap.scriptApproved -> Gate(listOf(Blocker.SCRIPT_NOT_APPROVED))
        else -> Gate.ALLOWED
    }

    /** Render needs a voiced, approved, current script. */
    fun canRender(recap: Recap, script: RecapScript?): Gate {
        val voice = canVoice(recap, script)
        if (!voice.allowed) return voice
        return Gate.of(script!!.segments.indices.any { currentTake(recap, script, it) != null } to Blocker.NO_VOICE)
    }

    /** The take of segment [i] when it was recorded for the segment's current text, else null (missing or stale). */
    fun currentTake(recap: Recap, script: RecapScript, i: Int): VoiceTake? {
        val text = script.segments.getOrNull(i)?.textMy ?: return null
        return recap.takes.lastOrNull { it.segment == i }?.takeIf { it.textHash == textHash(text) }
    }

    fun isStale(recap: Recap, script: RecapScript, i: Int): Boolean =
        recap.takes.any { it.segment == i } && currentTake(recap, script, i) == null

    /** First 12 hex of SHA-256 of the segment text. */
    fun textHash(text: String): String = Sha256.hex(text.trim().encodeToByteArray()).take(12)

    /** [recap] with [take] as the newest take of its segment. */
    fun withTake(recap: Recap, take: VoiceTake): Recap =
        recap.copy(takes = recap.takes.filter { it.segment != take.segment } + take)
}

/**
 * One fit-check row. [clipMs] is the output clip length; [overMs] > 0 when the scene runs on.
 * [voiceSpeed] > 1.0 when FitChoice.SPEED is selected: the voice is atempo-filtered to fit the scene.
 * [videoSlow] < 1.0 when FitChoice.SLOW_VIDEO: setpts slows the picture to match the take.
 * [freezeMs] > 0 when FitChoice.FREEZE: the scene plays as it is, then its last frame holds for that long.
 * [choice] is the Smart Fit choice in effect (saved, else the recommendation in a project that defaults to it);
 * [recommended] is Recommended fit's choice for the block (`RecapFit.recommend`), null when the take fits;
 * [speedLimit] how far its voice may be sped up (1.0 = Speed up voice is not offered).
 */
data class FitRow(val segment: Int, val sceneMs: Long, val takeMs: Long?, val clipMs: Long, val status: FitStatus,
                  val voiceSpeed: Float = 1f, val videoSlow: Float = 1f, val block: String? = null, val freezeMs: Long = 0,
                  val choice: FitChoice? = null, val recommended: FitChoice? = null, val speedLimit: Float = 1f,
                  /** How far into the clip the voice starts (the block lead). */
                  val leadMs: Long = RecapFit.LEAD_MS) {
    val overMs: Long get() = if (takeMs == null) 0 else maxOf(0, clipMs - sceneMs)

    /** SLOW_VIDEO held at its limit: how long the movie still runs on after the slowed scene. */
    val slowRunsOnMs: Long get() = if (videoSlow in 0.01f..0.999f) maxOf(0, clipMs - kotlin.math.ceil(sceneMs / videoSlow.toDouble()).toLong()) else 0
}

enum class FitStatus { FITS, RUNS_ON, NO_VOICE, STALE }

/**
 * Narration-to-scene fit: the voice starts [LEAD_MS] into its clip and leaves `TAIL_MS − LEAD_MS` after it, so
 * clip = max(scene, take + [TAIL_MS]); past the movie end the last frame holds.
 */
object RecapFit {
    const val LEAD_MS = 200L
    const val TAIL_MS = 400L
    /** Block lead: a block's voice may start 0…[MAX_LEAD_MS] into its clip ([RecapV2.blockLead]; [LEAD_MS] by default). */
    const val MAX_LEAD_MS = 1_000L

    /**
     * The voice a scene of [sceneMs] holds with the voice [leadMs] in: `scene − lead − (TAIL_MS − LEAD_MS)` (the
     * default lead: scene − 0.4 s). The script prompt's syllables, lint's Too long and the fit chip all use it.
     */
    fun budgetMs(sceneMs: Long, leadMs: Long = LEAD_MS): Long = sceneMs - leadMs - (TAIL_MS - LEAD_MS)

    /** The clip a voice of [takeMs] needs: its lead, the voice and the pause after it. */
    fun needMs(takeMs: Long, leadMs: Long = LEAD_MS): Long = takeMs + leadMs + (TAIL_MS - LEAD_MS)

    /**
     * Recommended fit for a take of [takeMs] in a scene of [sceneMs], spoken by a voice that may speed up to
     * [voiceLimit]: null when it fits; SPEED within the voice's limit; SLOW_VIDEO while the picture slows no further
     * than `recommend.minVideoSlow`; FREEZE while the voice runs past its budget by at most `recommend.maxFreezeMs`;
     * else EXTEND, and the text wants shortening.
     */
    fun recommend(sceneMs: Long, takeMs: Long, voiceLimit: Float, fit: SmartFitConfig = SmartFitConfig(), leadMs: Long = LEAD_MS): FitChoice? {
        val budget = budgetMs(sceneMs, leadMs)
        val slow = hundredths(fit.recommend.minVideoSlow)
        return when {
            takeMs <= budget -> null
            withinSpeed(takeMs, budget, voiceLimit) -> FitChoice.SPEED
            sceneMs > 0 && sceneMs * 100 >= needMs(takeMs, leadMs) * slow -> FitChoice.SLOW_VIDEO
            takeMs - budget <= fit.recommend.maxFreezeMs -> FitChoice.FREEZE
            else -> FitChoice.EXTEND
        }
    }

    /**
     * The longest take Smart Fit can still hold in a scene of [sceneMs] (same inputs as [recommend]): the budget, the
     * budget sped up to [voiceLimit], the take whose clip the picture slows to fill (down to `recommend.minVideoSlow`)
     * and the budget plus `recommend.maxFreezeMs`, whichever is longest. A longer take is exactly one [recommend] calls
     * EXTEND; ✨ Shorten aims below it.
     */
    fun roomMs(sceneMs: Long, voiceLimit: Float, fit: SmartFitConfig = SmartFitConfig(), leadMs: Long = LEAD_MS): Long {
        val budget = budgetMs(sceneMs, leadMs)
        val slow = hundredths(fit.recommend.minVideoSlow)
        val limit = hundredths(voiceLimit)
        val speed = if (budget > 0 && limit > 100) budget * limit / 100 else budget
        val slowed = when {
            sceneMs <= 0 -> budget
            slow <= 0 -> return Long.MAX_VALUE
            else -> sceneMs * 100 / slow - leadMs - (TAIL_MS - LEAD_MS)
        }
        return maxOf(budget, speed, slowed, budget + fit.recommend.maxFreezeMs)
    }

    /** A speed or slow-down in whole hundredths, so 1.05× is 1.05 and not 1.0499999 from a float. */
    private fun hundredths(x: Float): Long = kotlin.math.round(x * 100.0).toLong()

    /** [takeMs] sped up to at most [limit] (above 1.0×) fits [budgetMs]. */
    private fun withinSpeed(takeMs: Long, budgetMs: Long, limit: Float): Boolean =
        budgetMs > 0 && hundredths(limit) > 100 && takeMs * 100 <= budgetMs * hundredths(limit)

    fun rows(recap: Recap, script: RecapScript, maxVoiceSpeed: Float = 1.5f, maxVideoSlow: Float = 0.7f): List<FitRow> =
        script.segments.mapIndexed { i, seg ->
            row(i, seg.durationMs, RecapRules.currentTake(recap, script, i)?.durationMs, recap.fit[i],
                RecapRules.isStale(recap, script, i), maxVoiceSpeed, maxVideoSlow).copy(choice = recap.fit[i])
        }

    /**
     * v2 rows: one per story block, in story order; the scene is the block's clips together, the take
     * is [RecapRulesV2.currentTake] (chosen, else newest, when not stale) and the choice is `recap.fit[block.id]`, else
     * the block's Recommended fit when `recap.fitDefaults` is RECOMMENDED. SPEED is held to the take's voice speed limit.
     */
    fun rows(recap: RecapV2, story: RecapStory, lexicon: Lexicon = Lexicon.EMPTY, fit: SmartFitConfig = SmartFitConfig()): List<FitRow> =
        story.blocks.mapIndexed { i, b ->
            val take = RecapRulesV2.currentTake(recap, b, lexicon)
            // The take's own voice, else the project's: its speed limit.
            val limit = fit.limitFor(take?.voice ?: recap.voiceLock?.voice)
            val lead = recap.blockLead(b.id)
            val recommended = take?.let { recommend(b.durationMs, it.spokenMs, limit, fit, lead) }
            val choice = recap.fitChoice(b.id) ?: recommended?.takeIf { recap.fitDefaults == FitDefaults.RECOMMENDED }
            row(i, b.durationMs, take?.spokenMs, choice, RecapRulesV2.isStale(recap, b, lexicon), limit, fit.maxVideoSlow, lead)
                .copy(block = b.id, choice = choice, recommended = recommended, speedLimit = limit, leadMs = lead)
        }

    private fun row(i: Int, scene: Long, takeMs: Long?, choice: FitChoice?, stale: Boolean, maxVoiceSpeed: Float, maxVideoSlow: Float,
        lead: Long = LEAD_MS): FitRow =
        when {
            takeMs != null -> {
                val want = maxOf(scene, needMs(takeMs, lead))
                val runsOn = want > scene
                val budget = budgetMs(scene, lead)
                when {
                    // SmartFit SPEED: speed up the voice to fit its budget, at most [maxVoiceSpeed] (the voice's
                    // limit); what is still too long runs on. At 1.0× there is no speed-up, so the choice acts as EXTEND.
                    runsOn && choice == FitChoice.SPEED && takeMs > 0 && hundredths(maxVoiceSpeed) > 100 && budget > 0 -> {
                        val rawSpeed = takeMs.toFloat() / budget.toFloat()
                        if (withinSpeed(takeMs, budget, maxVoiceSpeed)) FitRow(i, scene, takeMs, scene, FitStatus.FITS, voiceSpeed = rawSpeed.coerceAtLeast(1.0f))
                        else FitRow(i, scene, takeMs, needMs(kotlin.math.ceil(takeMs / maxVoiceSpeed.toDouble()).toLong(), lead), FitStatus.RUNS_ON,
                            voiceSpeed = maxVoiceSpeed)
                    }
                    // SmartFit SLOW_VIDEO: slow down the picture so it fills the take duration.
                    runsOn && choice == FitChoice.SLOW_VIDEO && scene > 0 -> {
                        val newClip = needMs(takeMs, lead)
                        val rawSlow = scene.toFloat() / newClip.toFloat()
                        val slow = rawSlow.coerceIn(maxVideoSlow.coerceAtMost(0.99f), 1.0f)
                        FitRow(i, scene, takeMs, newClip, FitStatus.RUNS_ON, videoSlow = slow)
                    }
                    // SmartFit FREEZE: the scene as it is, then its last frame under the rest of the voice.
                    runsOn && choice == FitChoice.FREEZE && scene > 0 ->
                        FitRow(i, scene, takeMs, want, FitStatus.RUNS_ON, freezeMs = want - scene)
                    else -> FitRow(i, scene, takeMs, want, if (runsOn) FitStatus.RUNS_ON else FitStatus.FITS)
                }
            }
            stale -> FitRow(i, scene, null, scene, FitStatus.STALE)
            else -> FitRow(i, scene, null, scene, FitStatus.NO_VOICE)
        }

    fun totalMs(rows: List<FitRow>): Long = rows.sumOf { it.clipMs }
}

// RecapV2 overloads for backward-compat UI code
fun RecapRules.canImportMovie(recap: RecapV2): Gate = canImportMovie(recap.toV1())
fun RecapRules.canFindScenes(recap: RecapV2): Gate = canFindScenes(recap.toV1())
fun RecapRules.canGenerateScript(recap: RecapV2, summary: String, subtitles: String): Gate =
    canGenerateScript(recap.toV1(), summary, subtitles)
fun RecapRules.canWriteManually(recap: RecapV2): Gate = canWriteManually(recap.toV1())

// The story / take v2 overloads (isCurrent / canApproveScript / canVoice / currentTake / isStale / canRender /
// withTake / RecapFit.rows with a RecapScript) were removed: through `toV1` they compared
// only first clips with the picks and mapped takes by list position, which is wrong for multi-clip blocks and once a
// block keeps a take history. Use RecapRulesV2 and RecapFit.rows(RecapV2, RecapStory).
