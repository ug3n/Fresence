package app.fresence.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SkipInvalidTest {
    @Serializable
    enum class Kind {
        @SerialName("a")
        A,

        @SerialName("b")
        B,
    }

    @Serializable
    data class Holder(@Serializable(with = SkipInvalid::class) val kinds: List<Kind>)

    @Test
    fun anElementFromANewerPeerCostsOnlyItself() {
        val holder = Json.decodeFromString<Holder>("""{"kinds":["a","hologram","b"]}""")
        assertEquals(listOf(Kind.A, Kind.B), holder.kinds)
    }

    @Test
    fun aNonArrayStillFails() {
        assertFailsWith<SerializationException> { Json.decodeFromString<Holder>("""{"kinds":"a"}""") }
    }
}
