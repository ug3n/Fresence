package app.fresence.client.tiles.drawings

import app.fresence.client.TestEpoch
import app.fresence.client.store.packedArt
import app.fresence.client.store.unpackedArt
import app.fresence.model.HeldDrawing
import app.fresence.model.shownDrawing
import app.fresence.model.toWire
import fresence.content.v1.FactSet
import fresence.content.v1.FactValue
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneStep
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileFact
import fresence.content.v1.TileRenewal
import fresence.content.v1.TileSize
import fresence.content.v1.TileWithdrawal
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val phone = "phone".encodeUtf8()
private val laptop = "laptop".encodeUtf8()
private val tablet = "tablet".encodeUtf8()

private fun art(plate: String) =
    TileArt(sizes = listOf(TileSize(cols = 2, rows = 2, scene = Scene(plate = plate, nodes = listOf(SceneNode(canvas = SceneCanvas()))))))

/** The room of one account, each device writing by the rules from what the log holds. */
private class Room(var now: Instant = TestEpoch) {
    private val held = linkedMapOf<ByteString, HeldDrawing>()

    val shown get() = shownDrawing(held.values.toList(), now)
    val plate get() = shown?.let { unpackedArt(it.drawing.art)?.sizes?.single()?.scene?.plate }

    private fun seenBy(device: ByteString) = TileInRoom(device, held.values.toList(), now)

    private fun of(device: ByteString) = held[device] ?: HeldDrawing(device)

    private fun next(seq: Long, art: TileArt, rev: Long = 0, starts: List<Instant> = listOf(now), until: Instant = now + 1.hours): TileDrawing {
        val packed = checkNotNull(packedArt(art, starts.size))
        return TileDrawing("t", seq, format = 1, rev = rev, starts = starts.map { it.toWire() }, valid_until = until.toWire(), art = packed)
    }

    fun offer(device: ByteString, seq: Long, plate: String): TileDrawing? = seenBy(device).drawingDue(next(seq, art(plate)))

    fun put(device: ByteString, drawing: TileDrawing) = of(device).let { held[device] = HeldDrawing(device, drawing, withdrawal = it.withdrawal) }

    fun putTimed(device: ByteString, art: TileArt, starts: List<Instant>, until: Instant) = put(device, next(170, art, 7, starts, until))

    fun renew(device: ByteString, seq: Long, art: TileArt, starts: List<Instant> = listOf(now), until: Instant = now + 1.hours): TileRenewal? {
        val renewal = seenBy(device).renewalDue(next(seq, art, starts = starts, until = until)) ?: return null
        held[device] = of(device).let { HeldDrawing(device, it.drawing, renewal, it.withdrawal) }
        return renewal
    }

    fun draw(device: ByteString, seq: Long, plate: String): TileDrawing? = offer(device, seq, plate)?.also { put(device, it) }

    fun hide(device: ByteString, hide: TileHide, place: Long = hide.place): TileWithdrawal? = seenBy(device).withdrawalDue("t", hide, place)
        ?.also { held[device] = HeldDrawing(device, of(device).drawing, withdrawal = it) }
}

class TileArbitrationTest {
    private val room = Room()

    @Test
    fun aReadingThatArrivesLateReplacesTheDrawingMadeWithoutIt() {
        room.draw(laptop, 170, "without")

        assertNotNull(room.draw(phone, 171, "with the late battery"))

        assertEquals("with the late battery", room.plate)
    }

    @Test
    fun aDeviceThatReadLessOfTheLogWritesNothing() {
        room.draw(laptop, 171, "new")

        assertNull(room.draw(phone, 170, "old"))
    }

    @Test
    fun twoDevicesThatDrawAtOnceSettleOnTheLowerIdAndStopWriting() {
        val both = listOf(phone, laptop).map { it to assertNotNull(room.offer(it, 170, it.utf8())) }
        both.forEach { (device, drawing) -> room.put(device, drawing) }

        assertEquals(laptop, room.shown?.device)
        assertNull(room.draw(phone, 170, "phone again"))
        assertNull(room.draw(laptop, 170, "laptop"))
    }

    @Test
    fun aSiblingThatSeesTheSamePictureWritesNothing() {
        room.draw(laptop, 170, "same")

        assertNull(room.draw(phone, 175, "same"))
    }

    @Test
    fun aSiblingTakesOverADrawingPastItsEnd() {
        room.draw(laptop, 170, "same")
        room.now += 1.hours

        assertNotNull(room.draw(phone, 170, "same"))
        assertEquals(phone, room.shown?.device)
    }

    @Test
    fun aTileHiddenAndShownAgainWithNoNewDataIsDrawnAgain() {
        room.draw(laptop, 170, "same")
        room.hide(phone, TileHide(171))
        assertNull(room.shown)
        assertNull(room.draw(laptop, 171, "same"))

        assertNotNull(room.draw(laptop, 172, "same"))

        assertEquals("same", room.plate)
    }

    @Test
    fun aHideWithTheLastDrawerOffHoldsWhenItReturnsWithItsOlderDrawing() {
        val waiting = assertNotNull(room.offer(phone, 170, "private"))
        room.hide(laptop, TileHide(171))

        room.put(phone, waiting)

        assertNull(room.shown)
    }

    @Test
    fun aHideIsWithdrawnOnceAndOnlyAfterItIsRead() {
        assertNull(room.hide(laptop, TileHide(171), place = 170))
        assertEquals(175, room.hide(laptop, TileHide(171), place = 175)?.seq)

        assertNull(room.hide(phone, TileHide(171), place = 180))
    }

    @Test
    fun aHideThatWaitedInAQueueCoversADrawingMadeMeanwhile() {
        room.draw(phone, 175, "made while the laptop was offline")

        assertNotNull(room.hide(laptop, TileHide(176)))

        assertNull(room.shown)
    }

    @Test
    fun aTimedIncognitoKeepsTheStandingHideItReplaces() {
        val old = assertNotNull(room.offer(tablet, 99, "before the hide"))
        room.hide(laptop, TileHide(100))
        val end = room.now + 30.minutes

        val timed = assertNotNull(room.hide(laptop, TileHide(120, until = end), place = 120))
        room.now = end
        room.put(tablet, old)

        assertEquals(100, timed.standing_seq)
        assertNull(room.shown)
    }

    @Test
    fun aTimedIncognitoEndsAtItsEndWithNothingWritten() {
        room.draw(laptop, 110, "after the hide")
        val end = room.now + 30.minutes
        room.hide(laptop, TileHide(120, until = end))
        assertNull(room.shown)

        room.now = end

        assertEquals("after the hide", room.plate)
    }

    @Test
    fun aLongerIncognitoAndAStandingHideEachReplaceAShorterOne() {
        val end = room.now + 30.minutes
        room.hide(laptop, TileHide(120, until = end))

        assertNull(room.hide(phone, TileHide(120, until = end)))
        assertNotNull(room.hide(phone, TileHide(121, until = end + 1.hours)))
        assertNotNull(room.hide(phone, TileHide(122)))
        assertNull(room.hide(laptop, TileHide(122)))
    }

    @Test
    fun anAgeChangeGivesOnlyARenewal() {
        fun read(at: Instant) = art("oslo").copy(
            facts = listOf(TileFact(name = "temperature", label = "Temperature", at = at.toWire())),
            fact_sets = listOf(FactSet(listOf(FactValue()))),
        )
        val start = room.now
        val end = start + 1.hours
        room.putTimed(laptop, read(start), listOf(start), end)
        room.now += 10.minutes
        assertNull(room.renew(laptop, 170, read(start), until = end))

        val renewal = assertNotNull(room.renew(laptop, 171, read(room.now), until = end))

        assertEquals(7, renewal.rev)
        assertEquals(mapOf("temperature" to room.now.toWire()), renewal.facts_at)
        assertEquals(171, room.shown?.drawing?.seq)
        assertNull(room.renew(laptop, 172, read(room.now), until = end))
    }

    @Test
    fun anotherCityIsNoRenewal() {
        room.draw(laptop, 170, "oslo")
        room.now += 10.minutes

        assertNull(room.renew(laptop, 171, art("paris")))
        assertNotNull(room.draw(laptop, 171, "paris"))
        assertEquals("paris", room.plate)
    }

    @Test
    fun aRenewalAfterAMomentPassedKeepsTheNumberOfStarts() {
        val day = art("day")
        val both = day.copy(sizes = day.sizes.map { it.copy(later = listOf(SceneStep(plate = "dusk"))) })
        val start = room.now
        room.putTimed(laptop, both, listOf(start, start + 1.hours), start + 2.hours)
        room.now += 90.minutes

        assertNotNull(room.renew(laptop, 171, art("dusk"), until = start + 3.hours))

        assertEquals(listOf(start.toWire(), room.now.toWire()), room.shown?.drawing?.starts)
        assertEquals((start + 3.hours).toWire(), room.shown?.drawing?.valid_until)
    }

    @Test
    fun aDeviceRenewsNoDrawingOfAnother() {
        room.draw(laptop, 170, "same")
        room.now += 10.minutes

        assertNull(room.renew(phone, 171, art("same")))
    }

    @Test
    fun aPackedArtKeepsItsCanvas() {
        val packed = checkNotNull(packedArt(art("sea"), starts = 1))

        assertEquals(art("sea"), unpackedArt(packed))
    }

    @Test
    fun anArtPastTheBoundIsNotPacked() {
        val noise = Random(1).nextBytes(70 * 1024).toByteString().base64()

        assertNull(packedArt(art(noise), starts = 1))
        assertNull(packedArt(art("x".repeat(600 * 1024)), starts = 1))
    }

    @Test
    fun aBrokenBodyIsNoArt() = assertNull(unpackedArt("not deflate".encodeUtf8()))
}
