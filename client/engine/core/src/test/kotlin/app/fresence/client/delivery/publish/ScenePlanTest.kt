package app.fresence.client.delivery.publish

import app.fresence.model.RoomId
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.patchedBy
import fresence.content.v1.Content
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.SceneText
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
private val wanted = mapOf(room to mapOf("gpu" to setOf(size)))

private fun scene(vararg texts: String) = Scene(version = 1, nodes = texts.mapIndexed { i, text -> SceneNode(id = "n$i", text = SceneText(text = text)) })

private val old = scene("GPU temperature", "of the workstation", "41%")

private fun drawn(scene: Scene) = mapOf("gpu" to mapOf(size to Drawn(scene, Instant.fromEpochSeconds(1))))

private val logged = HeldScene(full = drawn(old).getValue("gpu").getValue(size).drawing(slot).copy(rev = 7), logged = true)

private fun writes(next: Scene, held: HeldScene): List<Content> =
    planScenes(drawn(next), wanted, mapOf(room to mapOf(slot to held)), rev = { 8 }).map { it.content }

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
            rev = { 8 },
        ).map { it.content }

        assertEquals(emptyList(), plan(old))
        val patch = assertNotNull(plan(scene("GPU temperature", "of the workstation", "97%")).single().scene_patch)
        assertEquals(5, logged.full?.patchedBy(patch)?.state)
        assertEquals(5, plan(scene("Fan speed", "in the server room", "900")).single().scene?.state)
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

        val removed = planScenes(drawn(old), emptyMap(), mapOf(room to mapOf(slot to held))).map { it.content.tombstone?.removed }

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
        fun plan(forced: Set<RoomId>, shown: Map<RoomId, Map<String, Set<TileSize>>> = wanted) =
            planScenes(drawn(scene("97%")), shown, mapOf(room to mapOf(slot to logged)), forced = forced, allowed = { _, _ -> false })

        assertEquals(emptyList(), plan(emptySet()))
        assertNull(plan(setOf(room)).single().charged)
        assertNotNull(plan(emptySet(), emptyMap()).single().content.tombstone)
    }

    @Test
    fun aTileAnotherDeviceAlreadyShowsIsNotWritten() {
        val next = scene("97%")
        fun theirs(scene: Scene, at: Long) = mapOf(slot to Drawn(scene, Instant.fromEpochSeconds(at)).drawing(slot))
        fun plan(held: HeldScene, vararg others: Map<SceneSlot, SceneDrawing>, sizes: Set<TileSize> = setOf(size)) = planScenes(
            mapOf("gpu" to sizes.associateWith { Drawn(next, Instant.fromEpochSeconds(3)) }),
            mapOf(room to mapOf("gpu" to sizes)),
            mapOf(room to mapOf(slot to held)),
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
