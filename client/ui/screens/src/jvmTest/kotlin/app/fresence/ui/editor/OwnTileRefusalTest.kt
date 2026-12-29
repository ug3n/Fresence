@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.describe
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.resources.loadString
import fresence.content.v1.ElementRef
import fresence.content.v1.SceneTile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import app.fresence.uikit.resources.Res as KitRes

private const val TILES_FULL = "You have 12 tiles of your own, remove one first"

private val refusal = ClientError.Limit("tiles_full", retryAfter = null)

private class OwnTileAccount(val sample: SampleAgent = SampleAgent(DemoClock())) {
    val answer = CompletableDeferred<Unit>()
    var places = 0
    var removals = 0
    var tunes = 0

    private val tiles = object : CustomTiles by sample.customTiles {
        override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
            places++
            answer.await()
            return sample.customTiles.placeTile(look, approvedLines)
        }

        override suspend fun removeCustomTile(tile: String) {
            removals++
            answer.await()
            sample.customTiles.removeCustomTile(tile)
        }

        override suspend fun tuneTile(look: TileLook) {
            tunes++
            answer.await()
            sample.customTiles.tuneTile(look)
        }
    }

    val agent = object : Agent by sample {
        override val customTiles = tiles
    }

    fun refuse() {
        loadRefusalStrings()
        answer.completeExceptionally(refusal)
    }

    // A string's first load runs on Dispatchers.Default, which the held clock does not wait for.
    private fun loadRefusalStrings() = runBlocking {
        describe(refusal)
        loadString(KitRes.string.action_copy)
    }

    fun putWaterOnTheCard() = runBlocking {
        val ref = sample.customTiles.placeTile(TileLook("water", version = null, size = TileSize(2, 1), state = null, setup = TileSetup()), emptyList())
        val me = checkNotNull(sample.model.value.me)
        val water = WireWidget(id = "water", scene = SceneTile(ref = ref.copy(device = me.device.bytes))).at(2, 0, 2, 1)
        sample.setLayout(row = listOf(water), detail = emptyList(), commands = emptyList())
    }

    fun emptyTheCard() = runBlocking { sample.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }

    fun waterOnTheCardFriendsSee() = checkNotNull(sample.model.value.me).content.layoutOf(EditorScope.Room(Sample.friends))
        .let { it.row + it.detail }.count { it.scene?.ref?.element == TILE_PREFIX + "water" }
}

class OwnTileRefusalTest : EditorCatalogScenes() {
    private fun ComposeUiTest.pass(millis: Long = 1000) = mainClock.advanceTimeBy(millis)

    private fun ComposeUiTest.holdTheNoticeTimer() {
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.gallery(account: OwnTileAccount) {
        showCardEditor(account.agent, startBrowsing = true, onFactory = {})
    }

    private fun ComposeUiTest.tapTheWaterOffer() {
        onNodeWithText("Water").performScrollTo().performClick()
    }

    private fun ComposeUiTest.showYourTiles() {
        onNode(hasScrollToKeyAction()).performScrollToKey("yours")
        pass()
    }

    private fun ComposeUiTest.editorInTheApp(account: OwnTileAccount) {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val state = AppState(account.agent, "0.30.1", actions) {}
        setContent { TestShell(state, BarePlatform(), actions, computer = false, editCards = flowOf(Unit)) }
        pass()
    }

    private fun ComposeUiTest.tapTheWaterTile() {
        val water = grids(wide = true).row.cellCenter(col = 2, row = 0, cols = 2, rows = 1)
        onRoot().performTouchInput { click(water) }
        pass()
    }

    private fun ComposeUiTest.openTheFactoryOfTheWaterTile() {
        tapTheWaterTile()
        onNodeWithText("Open in the Factory").performScrollTo().performClick()
        pass(2000)
    }

    private fun ComposeUiTest.assertRefusalShown() {
        onNodeWithText(TILES_FULL).assertExists()
        onNodeWithText("Copy").assertExists()
    }

    @Test
    fun addingAnOwnTileToAFullCardSaysWhyItWasRefused() {
        val account = OwnTileAccount().apply { refuse() }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            gallery(account)
            showYourTiles()
            val offer = onNodeWithText("Water").performScrollTo()
            pass()
            holdTheNoticeTimer()

            offer.performClick()
            pass()

            assertRefusalShown()
            assertEquals(0, account.waterOnTheCardFriendsSee())
        }
    }

    @Test
    fun aDoubleTapOnAnOwnTileInTheGalleryPlacesItOnce() {
        val account = OwnTileAccount().apply { emptyTheCard() }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            gallery(account)
            showYourTiles()

            tapTheWaterOffer()
            pass(100)
            tapTheWaterOffer()
            pass(100)

            assertEquals(1, account.places)

            account.answer.complete(Unit)
            pass(2000)

            assertEquals(1, account.places)
            assertEquals(1, account.waterOnTheCardFriendsSee())
        }
    }

    @Test
    fun aRefusedRemoveFromTheGallerySaysWhyAndKeepsTheTile() {
        val account = OwnTileAccount().apply {
            putWaterOnTheCard()
            refuse()
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            gallery(account)
            openMenuOf("Water")
            onNodeWithText("Remove").performClick()
            pass()
            holdTheNoticeTimer()

            onNodeWithText("Remove").performClick()
            pass()

            assertRefusalShown()
            assertEquals(1, account.waterOnTheCardFriendsSee())
            onNodeWithText("Water").assertExists()
        }
    }

    @Test
    fun aRefusedAddFromTheFactorySaysWhyAndStaysInTheFactory() {
        val account = OwnTileAccount(SampleAgent(DemoClock(), servesAgent = false)).apply {
            putWaterOnTheCard()
            refuse()
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            editorInTheApp(account)
            openTheFactoryOfTheWaterTile()
            holdTheNoticeTimer()

            onNodeWithContentDescription("Add to card").performClick()
            pass()

            assertEquals(1, account.places)
            assertRefusalShown()
            onNodeWithContentDescription("Add to card").assertExists()
        }
    }

    @Test
    fun aDoubleTapOnAddInTheFactoryPlacesTheTileOnce() {
        val account = OwnTileAccount(SampleAgent(DemoClock(), servesAgent = false)).apply { putWaterOnTheCard() }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            editorInTheApp(account)
            openTheFactoryOfTheWaterTile()

            onNodeWithContentDescription("Add to card").performClick()
            pass(100)
            onNodeWithContentDescription("Add to card").performClick()
            pass(100)

            assertEquals(1, account.places)
        }
    }

    @Test
    fun aRefusedRemoveFromTheFactorySaysWhyAndStaysInTheFactory() {
        val account = OwnTileAccount(SampleAgent(DemoClock(), servesAgent = false)).apply {
            putWaterOnTheCard()
            refuse()
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            editorInTheApp(account)
            openTheFactoryOfTheWaterTile()
            onNodeWithContentDescription("Remove").performClick()
            pass()
            holdTheNoticeTimer()

            onNodeWithText("Remove").performClick()
            pass()

            assertEquals(1, account.removals)
            assertRefusalShown()
            onNodeWithContentDescription("Add to card").assertExists()
        }
    }

    @Test
    fun aTuneRefusedAfterTheEditorIsLeftStillSaysWhy() {
        val account = OwnTileAccount().apply {
            putWaterOnTheCard()
            refuse()
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            editorInTheApp(account)
            tapTheWaterTile()
            holdTheNoticeTimer()

            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).onFirst()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
            pass(100)
            assertEquals(0, account.tunes)
            onNodeWithContentDescription("Back").performClick()
            pass()

            assertEquals(1, account.tunes)
            onNodeWithText("All rooms").assertDoesNotExist()
            assertRefusalShown()
        }
    }

    @Test
    fun aRemoveAcceptedAfterTheEditorIsLeftTakesTheTileOffTheCard() {
        val account = OwnTileAccount().apply { putWaterOnTheCard() }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            removeFromTheGalleryAndLeave(account)

            account.answer.complete(Unit)
            pass(2000)

            assertEquals(0, account.waterOnTheCardFriendsSee())
        }
    }

    @Test
    fun aRemoveRefusedAfterTheEditorIsLeftKeepsTheTileOnTheCard() {
        val account = OwnTileAccount().apply { putWaterOnTheCard() }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            removeFromTheGalleryAndLeave(account)
            holdTheNoticeTimer()

            account.refuse()
            pass(2000)

            assertRefusalShown()
            assertEquals(1, account.waterOnTheCardFriendsSee())
        }
    }

    private fun ComposeUiTest.removeFromTheGalleryAndLeave(account: OwnTileAccount) {
        editorInTheApp(account)
        val empty = grids(wide = true).row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
        onRoot().performTouchInput { click(empty) }
        pass()
        openMenuOf("Water")
        onNodeWithText("Remove").performClick()
        pass()

        onNodeWithText("Remove").performClick()
        pass(100)
        onNodeWithContentDescription("Back").performClick()
        pass(2000)

        assertEquals(1, account.removals)
        onNodeWithText("All rooms").assertDoesNotExist()
    }
}
