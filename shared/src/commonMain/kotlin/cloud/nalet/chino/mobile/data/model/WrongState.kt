package cloud.nalet.chino.mobile.data.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * What chino-api says of the account's word that a title is the wrong one
 * (`wrong` on a title and on a show's episodes, change 6.C31). [None] is the
 * server's `null`; [Unsaid] is a field left out, or a word this app doesn't
 * know: it says nothing, and what was known stands.
 */
@Serializable(with = WrongStateSerializer::class)
enum class WrongState(val word: String?) {
    Unsaid(null),
    None(null),
    Reported("reported"),
    Corrected("corrected"),
    Checked("checked"),
}

internal object WrongStateSerializer : KSerializer<WrongState> {
    // Nullable, so the app's JSON hands a `null` over rather than putting the
    // field's default in its place.
    @OptIn(ExperimentalSerializationApi::class)
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("cloud.nalet.chino.mobile.data.model.WrongState", PrimitiveKind.STRING).nullable

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: WrongState) {
        value.word?.let(encoder::encodeString) ?: encoder.encodeNull()
    }

    override fun deserialize(decoder: Decoder): WrongState {
        val said = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return WrongState.Unsaid
        if (said == JsonNull) return WrongState.None
        val word = (said as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return WrongState.Unsaid
        return WrongState.entries.firstOrNull { it.word == word } ?: WrongState.Unsaid
    }
}
