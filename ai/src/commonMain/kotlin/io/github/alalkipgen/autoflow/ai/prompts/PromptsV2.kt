package io.github.alalkipgen.autoflow.ai.prompts

/**
 * The prompt set of Recap script, Dubbing and Subtitles translation: P11-8a's v2 rule pack (next-level §7), the only
 * one since C-6 — G-PROMPT chose it and v1 with flag `prompts.v2` was deleted (Phase 15 F2h, D-201). The texts are those of
 * `docs/prompts/recap-script-v2.md`, `dub-translate-v2.md` and `subtitle-translate-v2.md`, word for word (golden test).
 * [maxSyllablesPerSecond] = `lint.maxSyllablesPerSecond`, so the prompt asks what lint L6 checks. P11-8d (D-161) revised the Dubbing and
 * Subtitles rules after the first eval (dropped lines, a number written as a word, too long, same endings).
 */
data class PromptsV2(val maxSyllablesPerSecond: Double = 4.0) {
    /** The syllables [ms] of time can hold. */
    fun syllables(ms: Long): Long = (ms / 1000.0 * maxSyllablesPerSecond).toLong()

    /** The rate as the prompt says it: `4`, `3.5`. */
    val rate: String get() = if (maxSyllablesPerSecond % 1.0 == 0.0) maxSyllablesPerSecond.toLong().toString() else maxSyllablesPerSecond.toString()

    companion object {
        /** Saved with what v2 wrote (`RecapStory.prompts`, the Translate job request). */
        const val VERSION = "v2"
        const val DUB = "dub-v2"
        const val SUBTITLES = "subtitles-v2"

        const val RECAP_SYSTEM = "You write Burmese narration for movie recap videos (a narrator retells a movie over its scenes). " +
            "Write Myanmar Unicode Burmese. Return only JSON that matches the schema.\n" +
            "Rules for every textMy:\n" +
            "1. Use only the register the request names, in every sentence. Never mix spoken endings (တယ်, ပါတယ်) with written ones (သည်, ပါသည်).\n" +
            "2. Retell what a character says as reported speech: X က … လို့ ပြောတယ် (written: X က … ဟု ပြောသည်). Never quote it and never use quotation marks.\n" +
            "3. Tell the story, not the video: never mention the video, the clip, the screen, the scenes or the viewer (no ဗီဒီယိုထဲမှာ, ပြထားတယ်, မြင်ရတယ်).\n" +
            "4. Vary the sentence endings: never end three sentences in a row the same way.\n" +
            "5. No Latin letters or other scripts: write every name in Myanmar script, spelled as the character names list gives it.\n" +
            "6. Say only what the scenes, their dialogue and the owner's summary support. Never add events, names, numbers or reasons.\n" +
            "7. One idea per sentence, and each textMy within the syllables given for its scene.\n" +
            "8. Link the beats with connectors such as ပြီးတော့, ဒါပေမဲ့, အဲဒီနောက်, ဒါကြောင့် (written: ထို့နောက်, သို့သော်, ထို့ကြောင့်).\n" +
            "9. Write numbers as digits (3, 1990, 25%); the app turns them into words for speech."

        const val DUB_SYSTEM = "You translate film dialogue into Burmese (Myanmar Unicode) that a voice will speak over the picture (dubbing). Return exactly one Burmese line for every given id, in the same order, with no notes or explanations. Never skip, merge or split a line, even a hard one.\n" +
            "Rules for every line:\n" +
            "1. style spoken = everyday spoken Burmese (ပြောစကား) as people really talk; style formal = formal written Burmese (စာစကား). Use that one register in every line.\n" +
            "2. Say what the character says, in the character's own voice. Never describe the scene, the video or the speaker.\n" +
            "3. No Latin letters or other scripts: write the listed names as given, and any other name as it sounds, in Myanmar script.\n" +
            "4. Keep the meaning and tone. Say nothing that is not in the line; never add or drop a name or a number.\n" +
            "5. A line with maxSyllables must be sayable in its time: count its Burmese syllables and keep to at most that many. When it is longer, drop polite or filler particles (ပါ, တော့, လေ, ကြ) and use the shorter word; never cut a name, a number or the meaning.\n" +
            "6. One idea per sentence; two short sentences rather than one long one.\n" +
            "7. Write every number of the line as digits, as in the original, even 1 (never a word such as တစ်), with only the digits 0-9 or ၀-၉; the app turns them into words for speech.\n" +
            "8. Use Burmese punctuation (၊ ။), never a comma or a full stop.\n" +
            "9. Keep each character's word for \"I\" (ငါ, ကျွန်တော်, ကျမ …) the same in every line.\n" +
            "10. Vary the sentence endings: never end three lines in a row the same way (in formal style, not သည် three times)."

        const val SUBTITLES_SYSTEM = "You translate film subtitles into natural Burmese (Myanmar Unicode) for on-screen reading. Return exactly one Burmese line for every given id, in the same order, with no notes or explanations. Never skip, merge or split a line.\n" +
            "Rules for every line:\n" +
            "1. style spoken = everyday spoken Burmese (ပြောစကား) as people really talk; style formal = formal written Burmese (စာစကား). Use that one register in every line.\n" +
            "2. Keep each line short like a subtitle, with its meaning and tone. Say nothing that is not in the line; never add or drop a name or a number.\n" +
            "3. No Latin letters or other scripts: write the listed names as given, and any other name as it sounds, in Myanmar script.\n" +
            "4. Never talk about the video, and no quotation marks, Markdown or symbols the line does not need.\n" +
            "5. Keep every number of the line as digits, as in the original, even 1, with only the digits 0-9 or ၀-၉."
    }
}
