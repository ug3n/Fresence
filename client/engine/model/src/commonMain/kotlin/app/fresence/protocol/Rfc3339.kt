package app.fresence.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Instant

object Rfc3339 : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("app.fresence.protocol.Rfc3339", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(format(value))

    fun format(value: Instant): String {
        val iso = value.toString()
        val dot = iso.indexOf('.')
        if (dot < 0) return iso
        val fraction = iso.substring(dot + 1, iso.length - 1).trimEnd('0')
        return iso.substring(0, dot) + (if (fraction.isEmpty()) "" else ".$fraction") + "Z"
    }
}
