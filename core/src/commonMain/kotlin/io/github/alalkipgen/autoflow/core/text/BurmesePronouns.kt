package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.config.PronounConfig
import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How a pronoun speaks to someone (next-level §6.8): POLITE (ကျွန်တော် · ခင်ဗျား) or CLOSE (ငါ · မင်း). */
@Serializable
@SerialName("PronounRegister")
enum class PronounRegister { @SerialName("POLITE") POLITE, @SerialName("CLOSE") CLOSE }

/** "I" or "you". */
enum class PronounPerson { I, YOU }

/**
 * A pronoun found in a text from [start] until [end] (exclusive): [word], its [person] and [register]; [gender] = the
 * only speaker gender whose row has it (ကျွန်မ: FEMALE), null when both rows have it (ငါ, ကျွန်ုပ်).
 */
data class PronounHit(val start: Int, val end: Int, val word: String, val person: PronounPerson, val register: PronounRegister, val gender: CastGender?)

/** A dub line for the pair check: its [text], who says it ([speaker]) and to whom ([listener]); null = not known. */
data class PronounLine(val id: String, val text: String, val speaker: String?, val listener: String?)

/** A speaker → listener pair (speaker ids). */
data class SpeakerPair(val speaker: String, val listener: String)

/**
 * The register a pair keeps (§6.8: one register through the project): [register] = what most of its lines use (a tie:
 * the first line's; polite when that line has both), [lines] = how many lines use it, [words] = the words those lines
 * use, most used first.
 */
data class PairRegister(val register: PronounRegister, val lines: Int, val words: List<String>)

/**
 * Burmese "I" / "you" words of `config/pronouns.json` (P12-4, next-level §6.8). Pure. Words are matched on syllable
 * boundaries (ငါ is not in ငါး "fish"), longest first, never inside a [PronounConfig.notPronouns] word (ရုပ်ရှင်).
 */
class BurmesePronouns(val config: PronounConfig = PronounConfig()) {
    private data class Entry(val word: String, val person: PronounPerson, val register: PronounRegister, val gender: CastGender?)

    private val entries: List<Entry> = run {
        fun rows(g: CastGender, w: PronounWords) = listOf(
            Triple(PronounPerson.I, PronounRegister.POLITE, w.iPolite), Triple(PronounPerson.I, PronounRegister.CLOSE, w.iClose),
            Triple(PronounPerson.YOU, PronounRegister.POLITE, w.youPolite), Triple(PronounPerson.YOU, PronounRegister.CLOSE, w.youClose),
        ).flatMap { (p, r, words) -> words.filter { it.isNotBlank() }.map { Entry(it.trim(), p, r, g) } }
        val all = rows(CastGender.MALE, config.male) + rows(CastGender.FEMALE, config.female)
        all.groupBy { Triple(it.word, it.person, it.register) }.map { (k, same) ->
            Entry(k.first, k.second, k.third, same.map { it.gender }.distinct().singleOrNull())
        }.sortedByDescending { it.word.length }
    }
    private val excluded = config.notPronouns.filter { it.isNotBlank() }.map { it.trim() }.sortedByDescending { it.length }

    /** The pronouns in [text], in text order. */
    fun find(text: String): List<PronounHit> {
        val taken = BooleanArray(text.length)
        excluded.forEach { w -> var at = text.indexOf(w); while (at >= 0) { for (k in at until at + w.length) taken[k] = true; at = text.indexOf(w, at + 1) } }
        val hits = mutableListOf<PronounHit>()
        entries.forEach { e ->
            var at = text.indexOf(e.word)
            while (at >= 0) {
                val end = at + e.word.length
                if ((at until end).none { taken[it] } && BurmeseSyllables.isBoundary(text, at) && BurmeseSyllables.isBoundary(text, end)) {
                    for (k in at until end) taken[k] = true
                    hits += PronounHit(at, end, e.word, e.person, e.register, e.gender)
                }
                at = text.indexOf(e.word, at + 1)
            }
        }
        return hits.sortedBy { it.start }
    }

    /** The table's word for a [gender] speaker (the first of its list); null for an unknown gender or an empty list. */
    fun word(gender: CastGender, person: PronounPerson, register: PronounRegister): String? {
        val w = when (gender) { CastGender.MALE -> config.male; CastGender.FEMALE -> config.female; CastGender.UNKNOWN -> return null }
        val list = when (person) {
            PronounPerson.I -> if (register == PronounRegister.POLITE) w.iPolite else w.iClose
            PronounPerson.YOU -> if (register == PronounRegister.POLITE) w.youPolite else w.youClose
        }
        return list.firstOrNull { it.isNotBlank() }?.trim()
    }

    /** The register each speaker → listener pair of [lines] keeps; pairs whose lines have no pronoun are left out. */
    fun registers(lines: List<PronounLine>): Map<SpeakerPair, PairRegister> =
        lines.filter { it.speaker != null && it.listener != null && it.speaker != it.listener }
            .groupBy { SpeakerPair(it.speaker!!, it.listener!!) }
            .mapNotNull { (pair, mine) ->
                val hits = mine.map { find(it.text) }.filter { it.isNotEmpty() }
                if (hits.isEmpty()) return@mapNotNull null
                val count = PronounRegister.entries.associateWith { r -> hits.count { h -> h.any { it.register == r } } }
                val first = hits.first().map { it.register }.toSet().let { if (PronounRegister.POLITE in it) PronounRegister.POLITE else PronounRegister.CLOSE }
                val register = when {
                    count.getValue(PronounRegister.POLITE) > count.getValue(PronounRegister.CLOSE) -> PronounRegister.POLITE
                    count.getValue(PronounRegister.CLOSE) > count.getValue(PronounRegister.POLITE) -> PronounRegister.CLOSE
                    else -> first
                }
                val words = hits.flatten().filter { it.register == register }.groupingBy { it.word }.eachCount().entries
                    .sortedByDescending { it.value }.map { it.key }
                pair to PairRegister(register, count.getValue(register), words)
            }.toMap()
}
