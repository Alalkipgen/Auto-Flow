package io.github.alalkipgen.autoflow.core.recap

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A box `[x, y, w, h]` (0–1) as saved in project.json. A hand-edited or damaged file may hold fewer or more numbers;
 * such a box reads as [fallback], so the editors, the preview and the export never index past its end.
 */
open class RectSerializer(private val fallback: List<Float>) : KSerializer<List<Float>> {
    private val list = ListSerializer(Float.serializer())
    override val descriptor: SerialDescriptor = list.descriptor
    override fun serialize(encoder: Encoder, value: List<Float>) = list.serialize(encoder, value)
    override fun deserialize(decoder: Decoder): List<Float> = PreviewGeometry.usable(list.deserialize(decoder), fallback)
}

/** A layer's box: a broken one reads as the whole frame (the layer default). */
object FrameRectSerializer : RectSerializer(PreviewGeometry.FULL)

/** A blur box: a broken one reads as a box in the middle of the picture (a new custom box), easy to see and move. */
object BoxRectSerializer : RectSerializer(PreviewGeometry.MIDDLE_BOX)
