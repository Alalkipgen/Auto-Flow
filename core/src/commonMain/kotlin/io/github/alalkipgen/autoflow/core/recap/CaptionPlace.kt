package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.LyricPosition
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Where a tool's captions sit when moved by hand: [position] Bottom / Middle / Top (null = the tool's own place — the
 * bottom of the safe area, or centred on the caption box / blur band), then nudged [dx] across (+ = right) and [dy]
 * down (+ = down), each a share of the frame (0.01 = 1 %). The render keeps every caption's whole block inside the
 * frame however far it is nudged. Nothing is written while it is the default.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("CaptionPlace")
data class CaptionPlace(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val position: LyricPosition? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val dx: Float = 0f,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val dy: Float = 0f,
) {
    /** Bottom / Middle / Top as chosen, never nudged: the tool's own place. */
    val isDefault: Boolean get() = this == CaptionPlace()

    /** Moved by [ddx] / [ddy] (shares of the frame), at most [MAX] each way, kept to 0.1 %. */
    fun nudged(ddx: Float, ddy: Float): CaptionPlace = copy(dx = clean(dx + ddx), dy = clean(dy + ddy))

    /**
     * For file names: "" for the default, else `-at-` + a / b / m / t (Auto, Bottom, Middle, Top) and the nudge in
     * 0.1 % (`-at-b12x-30`), so another place is another file.
     */
    fun key(): String = if (isDefault) "" else
        "-at-${position?.name?.first()?.lowercaseChar() ?: 'a'}${(dx * 1000).roundToInt()}x${(dy * 1000).roundToInt()}"

    /**
     * A drag's place: each nudge within [SNAP] of zero snaps back to it — the position's own line across (the centre) and
     * down — so a caption dragged near its place lands exactly on it.
     */
    fun snapped(): CaptionPlace = copy(dx = if (kotlin.math.abs(dx) < SNAP) 0f else dx, dy = if (kotlin.math.abs(dy) < SNAP) 0f else dy)

    /** [p] as chosen (null = the tool's own), the nudge kept. */
    fun at(p: LyricPosition?): CaptionPlace = copy(position = p)

    companion object {
        /** One arrow tap: 1 % of the frame. */
        const val STEP = 0.01f

        /** A drag that ends this close to the place (a share of the frame) snaps to it. */
        const val SNAP = 0.015f

        /** The furthest a nudge goes: half the frame (the block is kept inside it anyway). */
        const val MAX = 0.5f

        private fun clean(v: Float): Float = ((v.coerceIn(-MAX, MAX) * 1000f).roundToInt() / 1000f).let { if (it == -0f) 0f else it }
    }
}
