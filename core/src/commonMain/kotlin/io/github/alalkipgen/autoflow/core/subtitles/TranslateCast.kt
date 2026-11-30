package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.text.PronounRegister
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One speaker a translation request names (P12-4): the [DubSpeaker][io.github.alalkipgen.autoflow.core.model.DubSpeaker]
 * [id], name, gender and age (the linked character's when the speaker has none), the character's [relationsMy], and
 * whether the user [confirmed] the speaker (false = the speaker pass's suggestion, a hint).
 */
@Serializable
@SerialName("CastFact")
@OptIn(ExperimentalSerializationApi::class)
data class CastFact(
    val id: String,
    val nameMy: String = "",
    val gender: CastGender = CastGender.UNKNOWN,
    val ageGroup: CastAge = CastAge.UNKNOWN,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val relationsMy: String? = null,
    val confirmed: Boolean = false,
)

/** Who says a line ([speaker]) and to whom ([listener], null = nobody near). */
@Serializable
@SerialName("CastLine")
@OptIn(ExperimentalSerializationApi::class)
data class CastLine(val speaker: String, @EncodeDefault(EncodeDefault.Mode.NEVER) val listener: String? = null)

/** The register a speaker → listener pair already keeps in the Burmese lines (§6.8: one register per pair). */
@Serializable
@SerialName("CastPair")
data class CastPair(val speaker: String, val listener: String, val register: PronounRegister)

/**
 * A Dubbing translation's speakers (P12-4, next-level §6.8), taken when the job starts and kept with it (a resumed job
 * asks the same): [speakers], cue id → [lines], the [pairs] whose register the Burmese already shows, and the table's
 * words for a [male] and a [female] speaker (`config/pronouns.json`, the first word of each list).
 */
@Serializable
@SerialName("TranslateCast")
data class TranslateCast(
    val speakers: List<CastFact> = emptyList(),
    val lines: Map<String, CastLine> = emptyMap(),
    val pairs: List<CastPair> = emptyList(),
    val male: PronounWords = PronounWords(),
    val female: PronounWords = PronounWords(),
)
