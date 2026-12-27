package app.fresence.client

import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.ProvisionCode
import app.fresence.client.identity.Side
import app.fresence.client.identity.parseProvisionCode
import app.fresence.client.rpc.errorInfoOf
import app.fresence.model.ClientError
import app.fresence.model.parseInviteLink
import app.fresence.model.toText
import app.fresence.protocol.decodeUntrusted
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.App
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import fresence.rooms.v1.InviteLink
import okio.ByteString.Companion.toByteString
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val RANDOM_MUTATIONS = 2_000
private const val MAX_FLIPPED_BYTES = 4

private val at = Instant.parse("2026-12-15T10:00:00Z")
private val bytes32 = ByteArray(32) { it.toByte() }.toByteString()

private class Decoder(val name: String, val corpus: List<ByteArray>, val declared: (Throwable) -> Boolean, val decode: (ByteArray) -> Unit)

private fun <M : Any> proto(name: String, adapter: ProtoAdapter<M>, vararg samples: M) =
    Decoder(name, samples.map { adapter.encode(it) }, { it is IOException }) { adapter.decodeUntrusted(it) }

private fun text(name: String, vararg samples: String, declared: (Throwable) -> Boolean, decode: (String) -> Unit) =
    Decoder(name, samples.map { it.encodeToByteArray() }, declared) { decode(it.decodeToString()) }

private val sectionContent = SectionContent(
    elements = listOf(
        Element(id = "battery", battery = Battery(level = 0.5f, charging = true), observed_at = wireOf(at), valid_for = wireDuration(1.hours)),
        Element(id = "app", app = App(name = "Figma")),
        Element(id = "weather", weather = Weather(place = "Berlin", hours = listOf(WeatherHour(at = wireOf(at), temp_c = 3f)))),
        Element(id = "photo:01", photo = Photo(media_id = bytes32, expires_at = wireOf(at + 24.hours), posted_at = wireOf(at))),
    ),
)

private val card = Card(
    layout = Layout(
        row = listOf(
            Widget(battery = BatteryTile(devices = listOf(bytes32))),
            Widget(measure = MeasureTile(ref = ElementRef(element = "cpu"))),
        ),
    ),
)

private val decoders = listOf(
    proto("SectionContent", SectionContent.ADAPTER, sectionContent),
    proto("Card", Card.ADAPTER, card),
    text(
        "invite link",
        InviteLink(
            server = "https://fresence.example",
            group_id = bytes32,
            invite_id = ByteArray(16).toByteString(),
            secret = bytes32,
            inviter_account_id = bytes32,
            room_name = "Friends",
            inviter_name = "Ann",
        ).toText(),
        declared = { it is ClientError.InvalidCode },
    ) { parseInviteLink(it) },
    text(
        "provision code",
        ProvisionCode("https://fresence.example", Side.LIVE, ByteArray(16).toByteString(), bytes32, bytes32, bytes32, Instant.fromEpochSeconds(0)).toText(),
        declared = { it is ClientError.InvalidCode },
    ) { parseProvisionCode(it) },
    Decoder(
        "ErrorInfo in grpc status details",
        listOf(ErrorInfo.ADAPTER.encode(ErrorInfo(reason = "publish_rate_limited", domain = "fresence", metadata = mapOf("retry_after_ms" to "1000")))),
        { false },
    ) { errorInfoOf(grpcErrorCarrying(it)) },
)

private fun grpcErrorCarrying(errorInfo: ByteArray): GrpcException {
    val details = AnyMessage(typeUrl = "type.googleapis.com/google.rpc.ErrorInfo", value = errorInfo.toByteString())
    val status = Status(code = GrpcStatus.RESOURCE_EXHAUSTED.code, details = listOf(details))
    return GrpcException(GrpcStatus.RESOURCE_EXHAUSTED, "rate limited", status.encode(), null)
}

private fun ByteArray.flipped(index: Int, bit: Int) = copyOf().also { it[index] = (it[index].toInt() xor (1 shl bit)).toByte() }

private fun mutations(sample: ByteArray, random: Random): Sequence<ByteArray> = sequence {
    for (length in 0 until sample.size) yield(sample.copyOf(length))
    for (index in sample.indices) for (bit in 0 until Byte.SIZE_BITS) yield(sample.flipped(index, bit))
    repeat(RANDOM_MUTATIONS) {
        val mutated = sample.copyOf(random.nextInt(sample.size + 1))
        if (mutated.isNotEmpty()) repeat(random.nextInt(1, MAX_FLIPPED_BYTES + 1)) { mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte() }
        yield(mutated)
    }
}

class DecoderCorpusTest {
    @Test
    fun everyDecoderOpensItsCorpusUnchanged() {
        val failures = decoders.flatMap { decoder -> decoder.corpus.mapNotNull { sample -> decoder.thrownBy(sample)?.let { "${decoder.name}: $it" } } }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun aTruncatedOrBitFlippedInputEndsInTheDecodersOwnErrorOrAValueNeverAnotherThrow() {
        val random = Random(20261215)
        val failures = decoders.mapNotNull { decoder ->
            decoder.corpus.asSequence().flatMap { mutations(it, random) }.firstNotNullOfOrNull { input ->
                decoder.thrownBy(input)?.takeUnless(decoder.declared)?.let { "${decoder.name}: $it on ${input.toByteString().hex()}" }
            }
        }
        assertEquals(emptyList(), failures)
    }
}

private fun Decoder.thrownBy(input: ByteArray): Exception? = try {
    decode(input)
    null
} catch (e: Exception) {
    e
}
