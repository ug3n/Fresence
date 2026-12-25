package app.fresence.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64

val ProtocolJson = Json {
    explicitNulls = false
    ignoreUnknownKeys = true
}

val Base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

interface OpenEnum {
    val wire: String
}

open class OpenEnumSerializer<E : OpenEnum>(name: String, private val fromWire: (String) -> E) : KSerializer<E> {
    override val descriptor = PrimitiveSerialDescriptor("app.fresence.protocol.$name", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): E = fromWire(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(value.wire)
}

const val UNKNOWN_FIELDS = "\$unknown"

open class KeepUnknownFields<T>(private val generated: KSerializer<T>) : KSerializer<T> {
    override val descriptor = generated.descriptor

    private val known by lazy { List(descriptor.elementsCount, descriptor::getElementName).toSet() }

    override fun deserialize(decoder: Decoder): T {
        val input = decoder as? JsonDecoder ?: return generated.deserialize(decoder)
        val element = input.decodeJsonElement()
        val fields = element as? JsonObject
        val unknown = fields?.filterKeys { it !in known }.orEmpty()
        if (fields == null || unknown.isEmpty() || !input.json.configuration.ignoreUnknownKeys) {
            return input.json.decodeFromJsonElement(generated, element)
        }
        return input.json.decodeFromJsonElement(generated, JsonObject(fields - unknown.keys + (UNKNOWN_FIELDS to JsonObject(unknown))))
    }

    override fun serialize(encoder: Encoder, value: T) {
        val output = encoder as? JsonEncoder ?: return generated.serialize(encoder, value)
        val fields = output.json.encodeToJsonElement(generated, value).jsonObject
        val unknown = fields[UNKNOWN_FIELDS]?.jsonObject ?: return output.encodeJsonElement(fields)
        output.encodeJsonElement(JsonObject(unknown + (fields - UNKNOWN_FIELDS)))
    }
}
