package app.fresence.client.delivery.publish

import app.fresence.client.collect.Placement
import app.fresence.client.crypto.wireOf
import app.fresence.model.RoomId
import app.fresence.model.scene.TileDress
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.dress
import app.fresence.model.scene.dressed
import app.fresence.model.scene.patchedBy
import fresence.content.v1.Color
import fresence.content.v1.Content
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.SceneText
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val room = RoomId(ByteArray(32) { 1 }.toByteString())
private val size = TileSize(2, 1)
private val slot = SceneSlot("gpu", size)
private val wanted = mapOf(room to mapOf("gpu" to setOf(Placement(size))))
private val now = Instant.fromEpochSeconds(10_000)

private fun scene(vararg texts: String) = Scene(version = 1, nodes = texts.mapIndexed { i, text -> SceneNode(id = "n$i", text = SceneText(text = text)) })

private val old = scene("GPU temperature", "of the workstation", "41%")

private fun drawn(scene: Scene) = mapOf("gpu" to mapOf(size to Drawn(scene, Instant.fromEpochSeconds(1))))

private val logged = HeldScene(full = drawn(old).getValue("gpu").getValue(size).drawing(slot, now).copy(rev = 7), logged = true)

private fun writes(next: Scene, held: HeldScene): List<Content> =
    planScenes(drawn(next), wanted, mapOf(room to mapOf(slot to held)), now, rev = { 8 }).map { it.content }

class ScenePlanTest {
    @Test
    fun aSmallChangeIsAPatchAgainstTheLoggedDrawing() {
        val content = writes(scene("GPU temperature", "of the workstation", "97%"), logged).single()

        assertEquals(7, content.scene_patch?.rev)
        assertNull(content.scene)
    }

    @Test
    fun theStateOfTheSceneGoesWithItsWriteAndIsNoReasonForOne() {
        fun plan(next: Scene) = planScenes(
            mapOf("gpu" to mapOf(size to Drawn(next, Instant.fromEpochSeconds(2), state = 5))),
            wanted,
            mapOf(room to mapOf(slot to logged)),
            now,
            rev = { 8 },
        ).map { it.content }

        assertEquals(emptyList(), plan(old))
        val patch = assertNotNull(plan(scene("GPU temperature", "of the workstation", "97%")).single().scene_patch)
        assertEquals(5, logged.full?.patchedBy(patch)?.state)
        assertEquals(5, plan(scene("Fan speed", "in the server room", "900")).single().scene?.state)
    }

    private val both = listOf("laptop", "phone").map { ElementRef(element = "battery", device = it.encodeUtf8()) }

    private fun look(rows: List<ElementRef>, values: Long) = mapOf(size to Drawn(old, Instant.fromEpochSeconds(2), look = LookRows(rows, values)))

    private fun heldLook(rows: List<ElementRef>) = HeldScene(full = look(rows, 1).getValue(size).drawing(slot, now).copy(rev = 7), logged = true)

    private fun planLook(drawn: Map<TileSize, Drawn>, rows: List<ElementRef>, held: HeldScene?): List<Content> = planScenes(
        mapOf("gpu" to drawn),
        mapOf(room to mapOf("gpu" to setOf(Placement(size, rows)))),
        mapOf(room to listOfNotNull(held?.let { slot to it }).toMap()),
        now,
        rev = { 8 },
    ).map { it.content }

    private fun lasting(lasting: Lasting) = Drawn(old, Instant.fromEpochSeconds(1), lasting = lasting)

    private val renewed = lasting(Lasting.Renewed(30.minutes))

    private fun heldUntil(until: Instant?) = logged.copy(full = logged.full?.copy(valid_until = until?.let(::wireOf)))

    private fun planLasting(drawn: Drawn, held: HeldScene, vararg others: Instant?, forced: Set<RoomId> = emptySet()) = planScenes(
        mapOf("gpu" to mapOf(size to drawn)),
        wanted,
        mapOf(room to mapOf(slot to held)),
        now,
        others = mapOf(room to others.map { mapOf(slot to checkNotNull(heldUntil(it).full)) }),
        forced = forced,
    ).map { it.content }

    @Test
    fun anUnchangedDrawingIsRenewedAtHalfItsValidityByAPatchWithNoNodes() {
        assertEquals(emptyList(), planLasting(renewed, heldUntil(now + 16.minutes)))

        val patch = assertNotNull(planLasting(renewed, heldUntil(now + 15.minutes)).single().scene_patch)

        assertEquals(emptyList(), patch.nodes)
        assertEquals(wireOf(now + 30.minutes), patch.valid_until)
        assertEquals(wireOf(renewed.at), patch.observed_at)
        assertEquals(wireOf(now + 30.minutes), planLasting(renewed, heldUntil(null)).single().scene_patch?.valid_until)
    }

    @Test
    fun aDrawingThatStopsAgingLosesItsValidity() {
        assertNull(assertNotNull(planLasting(lasting(Lasting.Stands), heldUntil(now + 16.minutes)).single().scene_patch).valid_until)
        assertEquals(emptyList(), planLasting(lasting(Lasting.Stands), heldUntil(null)))
    }

    @Test
    fun aDrawingReadBackAfterAStartIsNotRenewedAndKeepsItsValidityInANewKey() {
        val past = now - 1.hours
        val readBack = lasting(Lasting.AsHeld(past))

        assertEquals(emptyList(), planLasting(readBack, heldUntil(past)))
        assertEquals(wireOf(past), planLasting(readBack, heldUntil(past), forced = setOf(room)).single().scene?.valid_until)
    }

    @Test
    fun aDrawingNoLongerRenewedAgesFromTheFirstSubmitThatSaysSo() {
        val stopped = Life(30.minutes, renewed = false)

        val first = mapOf(size to renewed).lastingFor(stopped, now)
        assertEquals(Lasting.AsHeld(now + 30.minutes), first)
        assertEquals(first, mapOf(size to lasting(first)).lastingFor(stopped, now + 20.minutes))
        assertEquals(renewed.lasting, mapOf(size to lasting(first)).lastingFor(Life(30.minutes), now))
        assertEquals(Lasting.AsHeld(now + 30.minutes), mapOf(size to lasting(Lasting.AsHeld(null))).lastingFor(stopped, now))
    }

    @Test
    fun aDeviceTakesOverADrawingAnotherOneStoppedRenewing() {
        val none = HeldScene()

        assertEquals(emptyList(), planLasting(renewed, none, now + 8.minutes))
        assertEquals(emptyList(), planLasting(renewed, none, null))
        assertEquals(1, planLasting(renewed, none, now + 7.minutes).size)
        val theirs = listOf(mapOf(slot to checkNotNull(heldUntil(now + 20.minutes).full)))
        assertEquals(now + 12.5.minutes, nextRenewal(mapOf(slot to renewed), emptyMap(), theirs, now))
    }

    @Test
    fun theSameLookOfNewValuesIsAPatchWithNoNodes() {
        val held = heldLook(both)
        val patch = assertNotNull(planLook(look(both, 2), both, held).single().scene_patch)

        assertEquals(emptyList(), patch.nodes)
        assertEquals(LookRows(both, 2), held.full?.patchedBy(patch)?.look)
        assertEquals(old, held.full?.patchedBy(patch)?.scene)
        assertEquals(emptyList(), planLook(look(both, 1), both, held))
    }

    @Test
    fun aRoomWhoseTileNamesNoDeviceGetsTheLookOfWhicheverOneItWasDrawnFrom() {
        val (laptop, phone) = both.map(::listOf)
        val newest = listOf(ElementRef(element = "battery"))

        assertEquals(phone, planLook(look(phone, 1), newest, null).single().scene?.look?.refs)
        assertEquals(laptop, planLook(look(laptop, 1), newest, heldLook(phone)).single().scene?.look?.refs)
        assertEquals(emptyList(), planLook(look(phone, 1), newest, heldLook(phone)))
    }

    @Test
    fun aRoomWithOtherRowsGetsNoLookAndLosesTheOneItHad() {
        val phone = both.drop(1)

        assertEquals(emptyList(), planLook(look(both, 1), phone, null))
        assertNotNull(planLook(look(both, 1), phone, heldLook(both)).single().tombstone)
        assertNotNull(planLook(look(both, 1), phone, heldLook(phone)).single().tombstone)
        assertEquals(phone, planLook(look(phone, 1), phone, heldLook(both)).single().scene?.look?.refs)
        assertEquals(emptyList(), planScenes(mapOf("gpu" to look(both, 1)), wanted, mapOf(room to emptyMap()), now))
    }

    private val bedroom = TileDress("Bedroom")
    private val desk = TileDress("Desk", Color.COLOR_PRIMARY)

    private fun labelled(dress: TileDress) = look(both, 1).mapValues { (_, drawn) -> drawn.copy(look = drawn.look?.dressed(dress)) }

    private fun planLabelled(drawn: TileDress, worn: TileDress, held: TileDress?, drawnFor: TileDress = drawn): List<Content> = planScenes(
        mapOf("gpu" to labelled(drawn)),
        mapOf(room to mapOf("gpu" to setOf(Placement(size, both, worn)))),
        mapOf(room to held?.let { mapOf(slot to HeldScene(labelled(it).getValue(size).drawing(slot, now).copy(rev = 7), logged = true)) }.orEmpty()),
        now,
        rev = { 8 },
        all = mapOf("gpu" to listOf(Placement(size, both, drawnFor))),
    ).map { it.content }

    @Test
    fun aRoomThatLabelsOrColoursTheTileOtherwiseGetsNoLookAndLosesTheOneItHad() {
        for (other in listOf(desk, bedroom.copy(color = Color.COLOR_PRIMARY), TileDress())) {
            assertEquals(emptyList(), planLabelled(bedroom, worn = other, held = null))
            assertNotNull(planLabelled(bedroom, worn = other, held = bedroom).single().tombstone)
            assertNotNull(planLabelled(bedroom, worn = other, held = other).single().tombstone)
        }
    }

    @Test
    fun aTileLabelledAnewKeepsItsDrawingUntilTheNewOneAndGetsThatWhole() {
        assertEquals(emptyList(), planLabelled(bedroom, worn = desk, held = bedroom, drawnFor = desk))
        assertEquals(emptyList(), planLabelled(bedroom, worn = desk, held = null, drawnFor = desk))
        assertEquals(desk, planLabelled(desk, worn = desk, held = bedroom).single().scene?.look?.dress)
    }

    @Test
    fun aRoomThatNeverHadADrawingDoesNotShowItsLabelToTheOwnerWhileTheNewOneIsMade() {
        val drawn = labelled(bedroom).getValue(size)
        val room = setOf(Placement(size, both, desk))
        fun keeps(vararg held: HeldScene) = room.keeps(checkNotNull(drawn.look), room.toList()) { held.toList() }

        assertEquals(false, keeps())
        assertTrue(keeps(HeldScene(full = drawn.drawing(slot, now))))
    }

    @Test
    fun aTileWithoutALookCarriesNoRows() {
        assertNull(writes(old, HeldScene()).single().scene?.look)
        assertNull(writes(scene("GPU temperature", "of the workstation", "97%"), logged).single().scene_patch?.look)
    }

    @Test
    fun aPatchOverHalfTheSceneIsANewDrawing() {
        val content = writes(scene("Fan speed", "in the server room", "900"), logged).single()

        assertEquals(8, assertNotNull(content.scene).rev)
    }

    @Test
    fun aDrawingStillQueuedIsReplacedByANewOne() {
        val content = writes(scene("GPU temperature", "of the workstation", "97%"), logged.copy(logged = false)).single()

        assertNotEquals(7, assertNotNull(content.scene).rev)
    }

    @Test
    fun aWithdrawnSizeTakesItsPatchWithIt() {
        val held = logged.copy(patch = ScenePatch(tile = "gpu", cols = 2, rows = 1, rev = 7))

        val removed = planScenes(drawn(old), emptyMap(), mapOf(room to mapOf(slot to held)), now).map { it.content.tombstone?.removed }

        assertEquals(listOf(true, false), removed.map { it?.scene != null })
        assertEquals(listOf(false, true), removed.map { it?.scene_patch != null })
    }

    @Test
    fun aSlotTakesTenWritesAtOnceAndThenOneAMinute() {
        val budget = SceneBudget()
        fun spendAll(now: Duration) = generateSequence { if (budget.readyAt(room, slot) <= now) budget.spend(room, slot, now) else null }.count()

        assertEquals(10, spendAll(Duration.ZERO))
        assertEquals(0, spendAll(59.seconds))
        assertEquals(1, spendAll(1.minutes))
        assertEquals(10, spendAll(1.hours))
        assertTrue(budget.readyAt(room, SceneSlot("cpu", size)) <= Duration.ZERO)
    }

    @Test
    fun aRefusedWriteWaitsButAWithdrawalAndAForcedRoomDoNot() {
        fun plan(forced: Set<RoomId>, shown: Map<RoomId, Map<String, Set<Placement>>> = wanted) =
            planScenes(drawn(scene("97%")), shown, mapOf(room to mapOf(slot to logged)), now, forced = forced, allowed = { _, _ -> false })

        assertEquals(emptyList(), plan(emptySet()))
        assertNull(plan(setOf(room)).single().charged)
        assertNotNull(plan(emptySet(), emptyMap()).single().content.tombstone)
    }

    @Test
    fun aTileAnotherDeviceAlreadyShowsIsNotWritten() {
        val next = scene("97%")
        fun theirs(scene: Scene, at: Long) = mapOf(slot to Drawn(scene, Instant.fromEpochSeconds(at)).drawing(slot, now))
        fun plan(held: HeldScene, vararg others: Map<SceneSlot, SceneDrawing>, sizes: Set<TileSize> = setOf(size)) = planScenes(
            mapOf("gpu" to sizes.associateWith { Drawn(next, Instant.fromEpochSeconds(3)) }),
            mapOf(room to mapOf("gpu" to sizes.mapTo(HashSet()) { Placement(it) })),
            mapOf(room to mapOf(slot to held)),
            now,
            others = mapOf(room to others.toList()),
        )

        assertEquals(emptyList(), plan(HeldScene(), theirs(next, 1)))
        assertEquals(emptyList(), plan(logged, theirs(next, 1)))
        assertEquals(1, plan(logged, theirs(next, 0)).size)
        assertEquals(1, plan(logged, theirs(old, 2)).size)
        assertEquals(1, plan(logged).size)
        assertEquals(2, plan(HeldScene(), theirs(next, 1), sizes = setOf(size, TileSize(4, 2))).size)
    }
}
