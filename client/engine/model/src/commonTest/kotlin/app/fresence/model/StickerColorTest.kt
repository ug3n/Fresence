package app.fresence.model

import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class StickerColorTest {
    private val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 100, 100, 0))

    private fun sticker(item: StickerItem) = Sticker(
        id = ByteArray(STICKER_ID_BYTES).toByteString(),
        made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
        paper = Paper.PAPER_YELLOW,
        items = listOf(item),
    )

    @Test
    fun eachInkIsItsOwnNearestAndAGreyIsBlack() {
        InkRgb.forEach { (ink, rgb) -> assertEquals(ink, nearestInk(rgb), "$ink") }
        listOf(0xFFFFFF, 0x808080, 0x000000).forEach { assertEquals(Ink.INK_BLACK, nearestInk(it), it.toString(16)) }
    }

    @Test
    fun aColourTakesTheInkOfTheNearestHue() {
        mapOf(
            0xFF8800 to Ink.INK_RED,
            0xFF66AA to Ink.INK_RED,
            0x8833FF to Ink.INK_BLUE,
            0x00BBDD to Ink.INK_BLUE,
            0x88DD00 to Ink.INK_GREEN,
        ).forEach { (rgb, ink) -> assertEquals(ink, nearestInk(rgb), rgb.toString(16)) }
    }

    @Test
    fun aPaintedItemComesBackFromTheWireWithItsColourAndAnInkForAnOlderViewer() {
        val painted = item.painted(0xFFFF8800.toInt())

        val back = stickerOf(Sticker.ADAPTER.encodeByteString(sticker(painted)).toByteArray().toByteString())!!.items.single()

        assertEquals(0xFF8800, back.rgb)
        assertEquals(Ink.INK_RED, back.ink)
    }

    @Test
    fun aColourAboveRgbIsIgnoredAndTheStickerStands() {
        val beyond = item.copy(color = 0x1000000)

        assertNull(beyond.rgb)
        assertNull(item.copy(color = -1).rgb)
        assertEquals(true, sticker(beyond).isValid())
    }
}
