package io.github.alalkipgen.autoflow.core.recap

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** P11-8c: what the video is about — one prompt module for ✨ Write script (next-level §7 P11-8c). */
@Serializable
enum class ScriptCategory {
    @SerialName("MOVIE_SERIES") MOVIE_SERIES,
    @SerialName("ANIME") ANIME,
    @SerialName("DOCUMENTARY") DOCUMENTARY,
    @SerialName("SCIENCE_HISTORY") SCIENCE_HISTORY,
    @SerialName("DIY_COOKING") DIY_COOKING,
    @SerialName("MYSTERY") MYSTERY,
}

/** P11-8c: how the narrator sounds. */
@Serializable
enum class ScriptTone {
    @SerialName("CASUAL") CASUAL,
    @SerialName("DOCUMENTARY") DOCUMENTARY,
    @SerialName("DRAMATIC_HOOK") DRAMATIC_HOOK,
}

/** P11-8c: how much of each scene is told. The length itself stays the target-length picker (D-129). */
@Serializable
enum class ScriptTelling {
    @SerialName("TO_THE_POINT") TO_THE_POINT,
    @SerialName("MEDIUM") MEDIUM,
    @SerialName("CONDENSED") CONDENSED,
}

/**
 * P11-8c (D-155): the ✨ Write script presets of a recap — Category × Tone × Telling. `null` = "AI decides": no instruction,
 * so an empty preset sends exactly the prompt of before. Only chosen parts are written to `project.json`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ScriptPreset(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val category: ScriptCategory? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val tone: ScriptTone? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val telling: ScriptTelling? = null,
) {
    val isEmpty: Boolean get() = category == null && tone == null && telling == null
}
