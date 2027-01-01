package app.fresence.client.tiles

import app.fresence.client.store.deflated
import app.fresence.model.StoredTile
import app.fresence.model.runsAs
import app.fresence.protocol.TILE_CODE_MAX_UNPACKED_BYTES
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.TileChoice
import fresence.content.v1.TileOrigin
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.DeflaterSink
import okio.buffer
import org.junit.Test
import java.util.zip.Deflater
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class StoredProgramsTest {
    private val phone = "phone".encodeUtf8()
    private val laptop = "laptop".encodeUtf8()
    private val water = TileProgram(
        name = "Water",
        request = "count my water",
        code = "tile({ api: 2, render: () => \"вода\" })",
        knobs = mapOf("goal" to 8.0, "bar" to true, "unit" to "ml"),
        living = false,
        tone = "hue200",
        source = "source({ power: { app: \"battery\" } })",
        choices = mapOf(
            "power" to TileChoice(from = listOf(ElementRef(element = "battery", device = phone))),
            "load" to TileChoice(computer = laptop),
        ),
    )

    @Test
    fun aPackedProgramRunsAsItWas() = assertEquals(water, water.packed().program())

    @Test
    fun aProgramNobodySetHasNothingSet() {
        val plain = TileProgram(name = "Water", code = "tile({})")
        assertEquals(plain, plain.packed().program())
    }

    @Test
    fun aGoalSetOnAnotherDeviceStaysWhenTheLookIsSet() {
        val answers = TileSetup(settings = mapOf("cup" to FieldValue(number = 250.0)), tap_adds = 2.0, day_starts = 240)
        val set = assertIs<StoredTile.New>(water.packed().setLike(water.copy(knobs = mapOf("goal" to 10.0)), answers))
        assertEquals(answers, set.setup.copy(knobs = emptyMap(), living = null, choices = emptyMap()))
        assertEquals(mapOf("goal" to 10.0), set.program().knobs)
    }

    @Test
    fun aProgramPackedByAnotherPlatformKeepsItsBytesAndItsAuthorWhenSet() {
        val theirs = CustomTile(name = "Water", code = packedOtherwise(water.code), origin = TileOrigin(version = 3))
        assertNotEquals(theirs.code, assertIs<StoredTile.New>(water.packed()).tile.code)
        val set = StoredTile.New(theirs).setLike(water, TileSetup())
        assertTrue(set.runsAs(StoredTile.New(theirs)))
        assertEquals(theirs.copy(tone = water.tone), assertIs<StoredTile.New>(set).tile)
        assertEquals(water.code, set.program().code)
    }

    @Test
    fun codeThatDoesNotUnpackIsEmpty() {
        fun codeOf(packed: ByteString) = StoredTile.New(CustomTile(name = "Water", code = packed)).program().code
        val whole = "a".repeat(TILE_CODE_MAX_UNPACKED_BYTES)
        assertEquals(whole, codeOf(deflated { it.writeUtf8(whole) }))
        assertEquals("", codeOf(deflated { it.writeUtf8(whole + "a") }))
        assertEquals("", codeOf("not deflate".encodeUtf8()))
        assertEquals("", codeOf(deflated { it.writeUtf8(water.code) }.let { it.substring(0, it.size / 2) }))
        assertEquals("", codeOf(ByteString.EMPTY))
    }

    private fun packedOtherwise(code: String): ByteString {
        val packed = Buffer()
        DeflaterSink(packed, Deflater(Deflater.NO_COMPRESSION, true)).buffer().use { it.writeUtf8(code) }
        return packed.readByteString()
    }
}
