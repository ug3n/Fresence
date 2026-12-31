package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorSavingChaosTest : MainClockTest() {
    @Test
    fun twitchyEditsLeavesAndOtherDeviceWritesEndWithTheLastValidCard() = runTestOnMain {
        val random = Random(0x5A71)
        val sample = SampleAgent(DemoClock())
        sample.setLayout(detail = listOf(SavedImage, SavedText))
        val agent = HeldAgent(sample)
        val saves = closing(EditorSaves(agent))
        var editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        val counts = IntArray(10)
        repeat(160) { step ->
            val operation = if (step < counts.size) step else random.nextInt(counts.size)
            counts[operation]++
            when (operation) {
                0 -> editor.ui.layout.detail.indexOfFirst { it.text != null }.takeIf { it >= 0 }?.let { index ->
                    for (text in listOf("s", "st", "step $step")) {
                        val tile = editor.ui.layout.detail[index]
                        editor.submit(EditorEdit.TileChange(GridKind.DETAIL, tile.id, tile.copy(text = TextTile(text = text))))
                        advanceTimeBy(random.nextLong(0, 200))
                        runCurrent()
                    }
                }
                1 -> editor.ui.layout.detail.indexOfFirst { it.image != null }.takeIf { it >= 0 }?.let { index ->
                    val tile = editor.ui.layout.detail[index]
                    val url = if (random.nextBoolean()) "http://broken/$step" else "https://example.com/$step"
                    editor.submit(EditorEdit.TileChange(GridKind.DETAIL, tile.id, tile.copy(image = tile.image!!.copy(url = url))))
                }
                2 -> if (editor.ui.layout.detail.isNotEmpty()) {
                    val index = random.nextInt(editor.ui.layout.detail.size)
                    val before = editor.ui.layout
                    editor.submit(EditorEdit.Tiles(before, before.copy(detail = before.detail.filterIndexed { i, _ -> i != index })))
                }
                3 -> editor.select(if (editor.ui.scope == EditorScope.Main) EditorScope.Room(Sample.friends) else EditorScope.Main)
                4 -> {
                    val room = (editor.ui.scope as? EditorScope.Room)?.room
                    editor.close()
                    editor = closing(EditorState(agent, emptyList(), room, saves))
                }
                5 -> editor.applySet("coder")
                6 -> {
                    editor.applySet("coder")
                    runCurrent()
                    editor.undo()
                }
                7 -> {
                    advanceTimeBy(EDITOR_SAVE_DELAY_MS)
                    runCurrent()
                }
                8 -> {
                    val target = editor.ui.scope
                    val remote = Layout(detail = listOf(SavedImage, SavedText.copy(text = TextTile(text = "remote $step"))))
                    sample.editAccount(null) { it.withLayout(target, remote) }
                }
                9 -> {
                    agent.offline = !agent.offline
                    editor.ui.layout.detail.takeIf { it.isNotEmpty() }?.moved(0, 3, 3, GridKind.DETAIL)?.let { moved ->
                        editor.editBy { it.copy(detail = moved) }
                    }
                }
            }
            advanceTimeBy(random.nextLong(0, 900))
            runCurrent()
            val content = agent.model.value.me!!.content
            assertTrue(
                (listOfNotNull(content.main_card) + content.room_cards.values).all { card ->
                    card.layout?.problems(emptyList(), "")?.isEmpty() != false
                },
                "step $step published an invalid card",
            )
            if (!editor.saves.working) assertEquals(content.layoutOf(editor.ui.scope), editor.ui.layout, "step $step")
        }
        assertTrue(counts.all { it > 0 })
        agent.offline = false
        editor.leave()
        runCurrent()
        editor.select(EditorScope.Main)
        editor.editBy { Layout(detail = listOf(SavedImage, SavedText.copy(text = TextTile(text = "last valid")))) }
        val lastValid = editor.ui.layout
        val remoteLast = Layout(detail = listOf(SavedText.copy(text = TextTile(text = "last remote"))))
        sample.updateLayout { remoteLast }
        runCurrent()
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        val saved = agent.layout()
        assertTrue(saved == lastValid || saved == remoteLast)
        assertFalse(editor.saves.working)
        assertEquals(saved, editor.ui.layout)
    }

    @Test
    fun refusedValuesAndTilesBackBySyncLeaveNothingLostOrUnexplained() = runTestOnMain {
        val random = Random(0x3E7A)
        val sample = SampleAgent(DemoClock())
        val own = WireWidget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "water")), id = "water").at(0, 1, 2, 1)
        val programs = mapOf("water" to TileProgram(code = "water"))
        sample.setLayout(detail = listOf(SavedImage, SavedText, own))
        sample.editAccount(null) { it.copy(tiles = programs) }
        val agent = HeldAgent(sample)
        val saves = closing(EditorSaves(agent))
        var editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        var label = SavedText.label
        var placed = true
        var refused = false
        val done = IntArray(5)
        fun Layout.text() = detail.single { it.id == SavedText.id }
        fun type(next: String) {
            editor.submit(EditorEdit.TileChange(GridKind.DETAIL, SavedText.id, editor.ui.layout.text().copy(label = next)))
            label = next
            refused = false
        }
        repeat(120) { step ->
            val operation = random.nextInt(done.size)
            when (operation) {
                0 -> type("typed $step")
                1 -> {
                    agent.hold()
                    type("sent $step")
                    advanceTimeBy(EDITOR_SAVE_DELAY_MS)
                    runCurrent()
                    val newer = random.nextBoolean()
                    if (newer) type("newer $step")
                    agent.failHeld(ClientError.Limit("too_large", null))
                    refused = !newer
                }
                2 -> if (editor.ui.layout.detail.any { it.id == own.id }) {
                    editor.cardTiles.remove("water")
                    placed = false
                    refused = false
                } else {
                    return@repeat
                }
                3 -> if (!placed && !saves.working) {
                    sample.editAccount(null) { it.copy(tiles = programs) }
                    sample.updateLayout { it.copy(detail = it.detail + own) }
                    placed = true
                } else {
                    return@repeat
                }
                4 -> {
                    editor.close()
                    runCurrent()
                    assertEquals(refused, saves.events.any { it is EditorEvent.Reverted }, "step $step")
                    saves.events.forEach(saves::consumed)
                    if (refused) label = agent.layout().text().label
                    refused = false
                    editor = closing(EditorState(agent, emptyList(), null, saves))
                }
            }
            done[operation]++
            advanceTimeBy(random.nextLong(0, 900))
            runCurrent()
            if (saves.working && editor.ui.refusal == null) return@repeat
            assertEquals(refused, editor.ui.refusal != null, "step $step")
            assertEquals(placed, agent.layout().detail.any { it.id == own.id }, "step $step")
            assertEquals(label, (if (refused) editor.ui.layout else agent.layout()).text().label, "step $step")
        }
        assertTrue(done.all { it > 5 })
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertEquals(refused, saves.working)
    }

    private class Placed(val scope: EditorScope, val claims: Set<String>, val write: CompletableDeferred<Unit>) {
        var written: Boolean? = null

        fun answer(ok: Boolean) {
            written = ok
            if (ok) write.complete(Unit) else write.completeExceptionally(ClientError.Failed("tile_refused"))
        }
    }

    @Test
    fun noTileIsSentWhileItsWriteIsPendingOrAfterItFailed() = runTestOnMain {
        val random = Random(0x71E5)
        val sample = SampleAgent(DemoClock())
        sample.setLayout(detail = listOf(SavedImage, SavedText))
        val agent = HeldAgent(sample)
        val saves = closing(EditorSaves(agent))
        var editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        val friends = EditorScope.Room(Sample.friends)
        val placed = mutableListOf<Placed>()
        val history = mutableListOf<Layout>()
        var seen = agent.model.value.me!!.content
        var checked = 0
        var undone = 0
        var versions = 0
        fun change(next: Layout) {
            history += editor.ui.layout
            editor.submit(EditorEdit.Tiles(editor.ui.layout, next, PushOutOffer(PushedOut(1))))
        }
        fun undoes(context: String) {
            val offered = editor.pill != null
            val scope = editor.ui.scope
            val main = saves.layout(EditorScope.Main)
            editor.undo()
            if (offered) undone++
            if (offered && scope != EditorScope.Main) assertEquals(main, saves.layout(EditorScope.Main), "$context, main card")
            assertNull(editor.pill, context)
            val once = editor.ui.layout
            editor.undo()
            assertEquals(once, editor.ui.layout, "$context, pressed twice")
        }
        fun check(context: String) {
            val pending = placed.filter { it.written == null }.mapTo(HashSet()) { it.scope }
            val kept = placed.filter { it.written == true }.flatMapTo(HashSet()) { it.claims }
            val forbidden = placed.flatMapTo(HashSet()) { it.claims } - kept - setOf(SavedImage.id, SavedText.id)
            for (content in agent.written.drop(checked)) {
                for (scope in pending) assertEquals(seen.slot(scope), content.slot(scope), "$context sent a pending $scope")
                val ids = (listOfNotNull(content.main_card) + content.room_cards.values).flatMap { it.layout?.ids.orEmpty() }
                assertEquals(emptyList(), ids.filter { it in forbidden }, context)
                seen = content
            }
            checked = agent.written.size
        }
        repeat(400) { step ->
            val tiles = editor.ui.layout.detail
            when (random.nextInt(14)) {
                0, 1 -> {
                    val write = CompletableDeferred<Unit>()
                    val own = if (random.nextBoolean()) "mine" else "other"
                    val col = random.nextInt(4)
                    val row = random.nextInt(4)
                    val plan = saves.placeOwn(editor.ui.scope, "n$step", write, col, row, own, random.nextInt(1, 3))
                    if (plan != null) placed += Placed(editor.ui.scope, setOf(plan.id, "n$step"), write)
                }
                2 -> placed.filter { it.written == null }.randomOrNull(random)?.answer(random.nextBoolean())
                3 -> if (tiles.isNotEmpty()) change(editor.ui.layout.without(setOf(tiles.random(random).id)))
                4 -> history.removeLastOrNull()?.let { editor.submit(EditorEdit.Tiles(editor.ui.layout, it)) }
                5 -> if (tiles.isNotEmpty()) {
                    tiles.moved(random.nextInt(tiles.size), random.nextInt(4), random.nextInt(4), GridKind.DETAIL)
                        ?.let { change(editor.ui.layout.copy(detail = it)) }
                }
                6 -> editor.select(if (editor.ui.scope == EditorScope.Main) friends else EditorScope.Main)
                7 -> if (random.nextBoolean()) editor.applySet("coder") else undoes("step $step")
                8 -> if (random.nextInt(3) == 0) {
                    editor.useMainCard()
                } else {
                    val room = (editor.ui.scope as? EditorScope.Room)?.room
                    val left = editor
                    left.leave()
                    assertNull(left.pill, "step $step, left")
                    left.close()
                    editor = closing(EditorState(agent, emptyList(), room, saves))
                }
                9, 10 -> undoes("step $step")
                11 -> {
                    agent.customTiles.placeTile(TileLook("coffee", 1, TileSize(2, 2), state = null, setup = TileSetup()), approvedLines = emptyList())
                    editor.cardTiles.putNewest("coffee")?.let {
                        editor.submit(EditorEdit.Version(it))
                        versions++
                    }
                }
                else -> advanceTimeBy(EDITOR_SAVE_DELAY_MS)
            }
            advanceTimeBy(random.nextLong(0, 900))
            runCurrent()
            check("step $step")
        }
        placed.filter { it.written == null }.forEach { it.answer(false) }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        check("end")
        assertTrue(placed.count { it.written == true } > 5 && placed.count { it.written == false } > 5)
        assertTrue(undone > 10 && versions > 5, "undone $undone, versions $versions")
        assertFalse(editor.saves.working)
        assertEquals(agent.model.value.me!!.content.layoutOf(editor.ui.scope), editor.ui.layout)
    }
}
