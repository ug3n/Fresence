package app.fresence.desktop.snapshot

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.editorState
import app.fresence.desktop.renderImageLoader
import app.fresence.desktop.roomsHome
import app.fresence.desktop.withPostsOnDisk
import app.fresence.model.Agent
import app.fresence.model.RoomId
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.RequestPicture
import app.fresence.model.scene.RequestPictures
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorEdit
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.editor.fittedInto
import app.fresence.ui.factory.ASK_MENU_TAG
import app.fresence.ui.factory.AskState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.assertTextsLaidOut
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.annotation.DelicateCoilApi
import coil3.fetch.Fetcher
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import fresence.content.v1.Card
import fresence.content.v1.ComputerTile
import fresence.content.v1.Form
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.junit.Rule
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PHONE_WIDTH = 360
private const val COMPUTER_INDEX = 1
private const val WEATHER_INDEX = 4
private const val SEARCH_WAIT_MS = 10_000L
private const val PHOTO_INDEX = 5
private const val VPN_INDEX = 7
private const val ROOM_CARD_WIDTH_DP = 381f
private const val PHONE_HEIGHT = 760
private const val PANEL_HEIGHT = 1000
private const val DESKTOP_WIDTH = 1440
private const val DESKTOP_HEIGHT = 900
private const val FULL_HD_WIDTH = 1920
private const val FULL_HD_HEIGHT = 1080
private const val LAPTOP_WIDTH = 1366
private const val LAPTOP_HEIGHT = 768
private const val NARROW_WIDTH = 600
private const val NARROW_HEIGHT = 900
private const val SMALL_WINDOW_WIDTH = 420
private const val SMALL_WINDOW_HEIGHT = 700
private const val ASKED_CARD = "asked"
private const val ASKED_WORDS = "Карточка про ночной Токио"
private const val PICTURES_TIMEOUT_MS = 30_000L

@OptIn(ExperimentalTestApi::class)
class CardEditorSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-card-editor#editor-edits-the-main-card-or-a-room-card/main-card")
    fun mainCard() = editor(editorState(Sample.friends, platform.builtinSources)) { it.select(EditorScope.Main) }

    @Test
    @Snapshot("client-card-editor#editor-edits-the-main-card-or-a-room-card/room-on-the-main-card")
    fun roomOnTheMainCard() = editor(editorState(Sample.friends, platform.builtinSources), still = true)

    @Test
    @Snapshot("client-card-editor#editor-edits-the-main-card-or-a-room-card/room-with-its-own-card")
    fun roomWithItsOwnCard() = editor(editorState(Sample.weekend, platform.builtinSources))

    @Test
    @Snapshot("client-card-editor#editor-edits-the-main-card-or-a-room-card/only-room")
    fun onlyRoom() = editor({ scope ->
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val agent = SampleAgent(clock, model.copy(rooms = model.rooms.filter { it.id == Sample.friends })).withPostsOnDisk()
        EditorState(agent, platform.builtinSources, Sample.friends)
    })

    @Test
    @Snapshot("state-elements#unpublished-audiences-are-reported/section-over-the-limit")
    fun roomNotFullyPublished() = editor({ scope ->
        val clock = DemoClock()
        val agent = SampleAgent(clock, sampleModel(clock.now()).copy(unpublished = setOf(Sample.weekend))).withPostsOnDisk()
        EditorState(agent, platform.builtinSources, Sample.weekend)
    })

    @Test
    @Snapshot("state-elements#unpublished-audiences-are-reported/section-over-the-limit")
    fun roomNotFullyPublishedExplained() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { scope ->
        val clock = DemoClock()
        val agent = SampleAgent(clock, sampleModel(clock.now()).copy(unpublished = setOf(Sample.weekend))).withPostsOnDisk()
        EditorState(agent, platform.builtinSources, Sample.weekend)
    }, act = {
        onNodeWithContentDescription("Not all of this card reaches", substring = true).performClick()
        waitForIdle()
    }, check = SheetTextsLaidOut) { state -> CardEditor(state, platform, onBack = {}) }

    @Test
    @Snapshot("client-card-editor#sets-replace-the-edited-card/set-picked")
    fun setPicked() = editor(editorState(Sample.friends, platform.builtinSources)) { it.applySet(it.sets.first().id) }

    @Test
    @Snapshot("client-media#starter-packs-carry-a-photos-and-videos-tile/first-post-on-a-starter-card")
    fun starterSetFriends() = starterSet("friends")

    @Test
    @Snapshot("client-media#starter-packs-carry-a-photos-and-videos-tile/first-post-on-a-starter-card")
    fun starterSetDeveloper() = starterSet("developer")

    @OptIn(DelicateCoilApi::class)
    private fun starterSet(id: String) {
        val pictures = PendingPictures()
        SingletonImageLoader.setUnsafe { renderImageLoader(it, pictures) }
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.applySet(state.sets.first { it.id == id }.id)
            waitForIdle()
            waitUntil(timeoutMillis = PICTURES_TIMEOUT_MS) { pictures.settled }
        }, check = SheetTextsLaidOut) { state -> CardEditor(state, platform, onBack = {}) }
    }

    @Test
    @Snapshot("client-card-editor#hold-menu-on-the-own-card/hold-menu")
    fun holdMenu() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = roomsHome(Sample.friends),
        act = { holdOwnCard() },
        check = DialogTextsLaidOut,
    ) { home ->
        RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
    }

    @Test
    @Snapshot("client-card-editor#hold-menu-on-the-own-card/hide-choices")
    fun holdMenuHideChoices() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = roomsHome(Sample.friends), act = {
        holdOwnCard()
        onNodeWithText("Hide").performClick()
        waitForIdle()
    }, check = DialogTextsLaidOut) { home ->
        RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun tilePanel() = tilePanel(dark = true)

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun tilePanelLight() = tilePanel(dark = false)

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun notePanelAtMiddleStop() = panelAtMiddleStop("Back at six")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun notePanelAtFullStop() = panelAtFullStop("Back at six")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun musicPanelAtMiddleStop() = panelAtMiddleStop("Last Tram")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun musicPanelAtFullStop() = panelAtFullStop("Last Tram")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun batteryPanelAtMiddleStop() = panelAtMiddleStop("81%")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun batteryPanelAtFullStop() = panelAtFullStop("81%")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun stepsPanelAtMiddleStop() = panelAtMiddleStop("6,240")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun stepsPanelAtFullStop() = panelAtFullStop("6,240")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun weatherPanelAtMiddleStop() = panelAtMiddleStop("London")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun weatherPanelAtFullStop() = panelAtFullStop("London")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun photoPanelAtMiddleStop() = panelOf({ onAllNodesWithTag(GRID_TILE_TAG)[PHOTO_INDEX] })

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun photoPanelAtFullStop() = panelOf({ onAllNodesWithTag(GRID_TILE_TAG)[PHOTO_INDEX] }, dragSheetUp)

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun computerPanelAtMiddleStop() = panelAtMiddleStop("CPU")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun computerPanelAtFullStop() = panelAtFullStop("CPU")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun stampPanelAtMiddleStop() = panelAtMiddleStop("VPN")

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun stampPanelAtFullStop() = panelAtFullStop("VPN")

    private val dragSheetUp: DesktopComposeUiTest.() -> Unit = {
        onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).performTouchInput { swipeUp(centerY, centerY - 1200f, 300) }
    }

    private fun panelAtFullStop(tile: String) = panelAtMiddleStop(tile, dragSheetUp)

    private fun panelAtMiddleStop(tile: String, then: DesktopComposeUiTest.() -> Unit = {}) =
        panelOf({ onAllNodes(hasText(tile, substring = true) or hasContentDescription(tile)).onFirst() }, then)

    private fun panelOf(tile: DesktopComposeUiTest.() -> SemanticsNodeInteraction, then: DesktopComposeUiTest.() -> Unit = {}) =
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            tile().performClick()
            waitForIdle()
            then()
            waitForIdle()
        }, check = SheetTextsLaidOut) { state ->
            CardEditor(state, platform, onBack = {})
        }

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-panel")
    fun desktopTilePanel() = desktopTilePanel(dark = true, tile = null)

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-panel")
    fun desktopTilePanelLight() = desktopTilePanel(dark = false, tile = null)

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-panel")
    fun desktopTilePanelComputer() = desktopTilePanel(dark = true, tile = computerTile)

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-with-one-look")
    fun desktopTilePanelOneLook() = desktopTilePanel(dark = true, tile = null, at = COMPUTER_INDEX)

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-panel")
    fun desktopTilePanelWeather() = desktopTilePanel(dark = true, tile = null, at = WEATHER_INDEX)

    @Test
    @Snapshot("client-card-editor#city/dialog-on-desktop")
    fun desktopCitySearch() = desktopTilePanel(dark = true, tile = null, at = WEATHER_INDEX) { searchCity("Lu", answer = "Lundy") }

    @Test
    @Snapshot("client-card-editor#city/picked-city")
    fun citySearchPicked() = citySearch(dark = true, query = "", answer = "Londinium")

    @Test
    @Snapshot("client-card-editor#city/found")
    fun citySearchFoundLight() = citySearch(dark = false, query = "Lu", answer = "Lundy")

    @Test
    @Snapshot("client-card-editor#city/unknown-name")
    fun citySearchMissing() = citySearch(dark = true, query = "Qqq", answer = "No city called Qqq")

    private fun DesktopComposeUiTest.searchCity(query: String, answer: String) {
        onAllNodes(hasText("Londinium") and hasClickAction()).onLast().performClick()
        waitForIdle()
        if (query.isNotEmpty()) onNode(hasSetTextAction()).performTextInput(query)
        waitUntil(timeoutMillis = SEARCH_WAIT_MS) { onAllNodesWithText(answer).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun citySearch(dark: Boolean, query: String, answer: String) =
        rule.screen(PHONE_WIDTH, PANEL_HEIGHT, dark = dark, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            onAllNodesWithTag(GRID_TILE_TAG)[WEATHER_INDEX].performClick()
            waitForIdle()
            searchCity(query, answer)
            waitForIdle()
        }, check = SheetTextsLaidOut) { state -> CardEditor(state, platform, onBack = {}) }

    @Test
    @Snapshot("client-card-editor#tile-panel/desktop-tile-panel")
    fun desktopTilePanelNewYear() = desktopTilePanel(dark = true, tile = newYearTile, at = WEATHER_INDEX)

    @Test
    @Snapshot("client-card-editor#removing-a-tile/tile-removed-on-desktop")
    fun desktopTileRemoved() = desktopTilePanel(dark = true, tile = null) {
        onRoot().performKeyInput { pressKey(Key.Delete) }
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/no-tile-selected-on-desktop")
    fun desktopNoTileSelected() = desktopTilePanel(dark = true, tile = null, selects = false)

    @Test
    @Snapshot("client-card-editor#tile-panel/no-tile-selected-on-desktop")
    fun desktopNoTileSelectedLight() = desktopTilePanel(dark = false, tile = null, selects = false)

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-with-nothing-to-set")
    fun desktopNothingToSet() = desktopTilePanel(dark = true, tile = newYearTile)

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-with-nothing-to-set")
    fun tilePanelNothingToSet() = tilePanel(dark = true, tile = newYearTile)

    @Test
    @Snapshot("client-card-editor#an-invalid-edit-is-not-published/broken-image-link")
    fun brokenImageLink() = brokenImageLink(dark = true)

    @Test
    @Snapshot("client-card-editor#an-invalid-edit-is-not-published/broken-image-link")
    fun brokenImageLinkLight() = brokenImageLink(dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-at-full-hd")
    fun desktopEditorFullHd() = desktopEditor(FULL_HD_WIDTH, FULL_HD_HEIGHT)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopEditorLaptop() = desktopEditor(LAPTOP_WIDTH, LAPTOP_HEIGHT)

    @Test
    @Snapshot("client-card-editor#removing-a-tile/tile-removed-on-a-phone")
    fun phoneTileRemoved() = panelAtMiddleStop("VPN") { onNodeWithContentDescription("Remove").performClick() }

    @Test
    @Snapshot("client-card-editor#removing-a-tile/tile-removed-on-desktop")
    fun desktopUndoLeavesTilesOutRu() = laptopRu(Sample.friends) { state ->
        removeVpnTile(state)
        val last = state.ui.layout.detail.fittedInto(GridKind.DETAIL).last()
        val place = last.place!!
        state.submit(EditorEdit.TileChange(GridKind.DETAIL, last.id, last.copy(place = place.copy(col = place.col - 1, cols = place.cols + 1))))
        waitForIdle()
        state.undo()
    }

    @Test
    @Snapshot("client-card-editor#sets-replace-the-edited-card/set-picked")
    fun desktopRoomTakesTheMainCardRu() = laptopRu(Sample.weekend) { state -> state.useMainCard() }

    @Test
    @Snapshot("client-card-editor#removing-a-tile/tile-removed-on-desktop")
    fun desktopTileRemovedRu() = laptopRu(Sample.friends) { removeVpnTile(it) }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskFieldRu() = emptyAskField(dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskFieldLightRu() = emptyAskField(dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskOnePictureRu() = askField(ONE_PICTURE, dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskOnePictureLightRu() = askField(ONE_PICTURE, dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskPicturesRu() = askField(THREE_PICTURES, dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskPicturesLightRu() = askField(THREE_PICTURES, dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskPicturesSpreadRu() = askField(THREE_PICTURES, dark = true) { pointAtAskPictures() }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskPicturesSpreadLightRu() = askField(THREE_PICTURES, dark = false) { pointAtAskPictures() }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskAboutATileRu() = askAboutATile(dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun desktopAskAboutATileLightRu() = askAboutATile(dark = false)

    private fun askAboutATile(dark: Boolean) = askField(emptyList(), dark, words = "") { state ->
        val shown = state.ui.layout.row.fittedInto(GridKind.ROW) + state.ui.layout.detail.fittedInto(GridKind.DETAIL)
        onAllNodesWithTag(GRID_TILE_TAG)[shown.indexOfFirst { it.kind == WidgetKind.WEATHER }].performClick()
    }

    private fun emptyAskField(dark: Boolean) = askField(emptyList(), dark, words = "") {
        onNode(hasSetTextAction()).performClick()
    }

    private fun DesktopComposeUiTest.pointAtAskPictures() = onAllNodesWithContentDescription("Убрать фото").onLast().performMouseInput { moveTo(center) }

    private fun askField(
        pictures: List<SamplePicture>,
        dark: Boolean,
        words: String = "Вся карточка в стиле манги",
        then: DesktopComposeUiTest.(EditorState) -> Unit = {},
    ) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val ask = AskState(agent, Pictured(agent.customTiles), agent.customCards, clock)
        ask.type("", words)
        ask.addPictures("", pictures.map { picture -> suspend { picture.encoded() } })
        rule.screen(DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = dark, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitUntil { ask.pictures("").size == pictures.size }
            waitForIdle()
            then(state)
            waitForIdle()
        }, pointerHeld = true, check = TextsLaidOut) { state -> CardEditor(state, platform, onBack = {}, layoutClass = LayoutClass.DESKTOP, ask = ask) }
    }

    private fun DesktopComposeUiTest.removeVpnTile(state: EditorState) {
        state.select(EditorScope.Main)
        waitForIdle()
        onAllNodesWithTag(GRID_TILE_TAG)[VPN_INDEX].performClick()
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Delete) }
        waitForIdle()
    }

    private fun laptopRu(room: RoomId, act: DesktopComposeUiTest.(EditorState) -> Unit) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        rule.screen(LAPTOP_WIDTH, LAPTOP_HEIGHT, dark = true, make = editorState(room, platform.builtinSources), act = { state ->
            act(state)
            waitForIdle()
        }, check = TextsLaidOut) { state -> CardEditor(state, platform, onBack = {}, layoutClass = LayoutClass.DESKTOP) }
    }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowAtRestRu() = narrowRu()

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowWordsTypedRu() = narrowRu { onNode(hasSetTextAction()).performTextInput("Сделай карточку в духе ночного Токио") }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowAgentAtWorkRu() = narrowRu(agent = { AskingAgent(it) })

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowTileChosenRu() = narrowRu(check = SheetTextsLaidOut) { onAllNodesWithTag(GRID_TILE_TAG)[WEATHER_INDEX].performClick() }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun smallWindowAtRestRu() = narrowRu(SMALL_WINDOW_WIDTH, SMALL_WINDOW_HEIGHT)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun smallWindowScrolledToTheEndRu() = narrowRu(SMALL_WINDOW_WIDTH, SMALL_WINDOW_HEIGHT) { scrollToTheEnd() }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowScrolledToTheEndRu() = narrowRu { scrollToTheEnd() }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowThreeLinesTypedRu() = narrowRu {
        onNode(hasSetTextAction()).performTextInput("Сделай карточку в духе ночного Токио\nнеоновые вывески и мокрый асфальт\nпогода крупно, музыка под ней")
    }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowAgentMenuRu() = narrowRu(check = { assertTextsLaidOut(scope = hasTestTag(ASK_MENU_TAG)) }) {
        onNode(hasSetTextAction()).performTextInput("Сделай карточку в духе ночного Токио")
        waitForIdle()
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)).performClick()
    }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowRoomWithItsOwnCardRu() = narrowRu(room = Sample.weekend)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowTileVersionsRu() = narrowTileVersionsRu(dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowTileVersionsLightRu() = narrowTileVersionsRu(dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowUndoWithWordsTypedRu() = narrowRu {
        onAllNodesWithTag(GRID_TILE_TAG)[VPN_INDEX].performClick()
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Delete) }
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("Сделай карточку в духе ночного Токио")
    }

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowAskFieldRu() = narrowPicturesRu(emptyList(), dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowOnePictureLightRu() = narrowPicturesRu(ONE_PICTURE, dark = false)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowPicturesRu() = narrowPicturesRu(THREE_PICTURES, dark = true)

    @Test
    @Snapshot("client-card-editor#desktop-editor-layout/editor-on-a-laptop")
    fun narrowWindowPicturesSpreadRu() = narrowPicturesRu(THREE_PICTURES, dark = true) { pointAtAskPictures() }

    private fun narrowPicturesRu(pictures: List<SamplePicture>, dark: Boolean, then: DesktopComposeUiTest.() -> Unit = {}) = narrowRu(
        agent = { sample ->
            object : Agent by sample {
                override val customTiles: CustomTiles = Pictured(sample.customTiles)
            }
        },
        dark = dark,
        pictures = pictures,
    ) {
        onNode(hasSetTextAction()).performClick()
        onNode(hasSetTextAction()).performTextInput("Вся карточка в стиле манги")
        waitForIdle()
        then()
    }

    private fun DesktopComposeUiTest.scrollToTheEnd() {
        onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
    }

    private fun narrowRu(
        width: Int = NARROW_WIDTH,
        height: Int = NARROW_HEIGHT,
        agent: (SampleAgent) -> Agent = { it },
        room: RoomId? = null,
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
        dark: Boolean = true,
        pictures: List<SamplePicture> = emptyList(),
        act: DesktopComposeUiTest.() -> Unit = {},
    ) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        rule.screen(width, height, dark = dark, make = {
            AskedEditor(agent(SampleAgent(DemoClock()).withPostsOnDisk()), platform, room ?: Sample.friends)
        }, act = { editor ->
            if (room == null) editor.state.select(EditorScope.Main)
            editor.ask.addPictures("", pictures.map { picture -> suspend { picture.encoded() } })
            waitUntil { editor.ask.pictures("").size == pictures.size }
            waitForIdle()
            act()
            waitForIdle()
        }, pointerHeld = pictures.isNotEmpty(), check = check) { editor ->
            CardEditor(editor.state, platform, onBack = {}, onFactory = {}, ask = editor.ask)
        }
    }

    private fun narrowTileVersionsRu(dark: Boolean) = narrowRu(agent = { it.withOwnCup() }, check = SheetTextsLaidOut, dark = dark) {
        onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
        waitForIdle()
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Версии"))
        onNodeWithText("Версии").performClick()
    }

    private fun desktopEditor(width: Int, height: Int) =
        rule.screen(width, height, dark = true, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            assertCardAtRoomSize()
            assertGalleryInColumns()
            assertBarOnTheTabsLineAndOverTheCard()
        }, check = TextsLaidOut) { state -> CardEditor(state, platform, onBack = {}, layoutClass = LayoutClass.DESKTOP) }

    private fun DesktopComposeUiTest.assertCardAtRoomSize() {
        val tiles = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map { it.boundsInRoot }
        val cardWidth = (tiles.maxOf { it.right } - tiles.minOf { it.left }) / density.density
        assertTrue(cardWidth >= ROOM_CARD_WIDTH_DP, "card is $cardWidth dp wide, a room card is $ROOM_CARD_WIDTH_DP dp")
    }

    private fun DesktopComposeUiTest.assertGalleryInColumns() {
        val labels = listOf("Computer", "Uptime").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertTrue(labels[1].left > labels[0].left, "the gallery lists Computer and Uptime in one column: $labels")
    }

    private fun DesktopComposeUiTest.assertBarOnTheTabsLineAndOverTheCard() {
        val tab = onNodeWithText("Tiles").fetchSemanticsNode().boundsInRoot
        val main = onNodeWithText("All rooms").fetchSemanticsNode().boundsInRoot
        val room = onNodeWithText("Friends").fetchSemanticsNode().boundsInRoot
        val drift = abs(main.center.y - tab.center.y) / density.density
        assertTrue(drift <= 2f, "the bar is $drift dp off the line of the tabs")
        val tiles = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map { it.boundsInRoot }
        val card = (tiles.minOf { it.left } + tiles.maxOf { it.right }) / 2
        val aside = abs((main.left + room.right) / 2 - card) / density.density
        assertTrue(aside <= 2f, "the room switch stands $aside dp aside from the middle of the card")
    }

    @OptIn(DelicateCoilApi::class)
    private fun brokenImageLink(dark: Boolean) {
        SingletonImageLoader.setUnsafe { renderImageLoader(it) { add(RefusedHttp) } }
        rule.screen(PHONE_WIDTH, PANEL_HEIGHT, dark = dark, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            val first = state.ui.layout.row.fittedInto(GridKind.ROW).first()
            state.submit(EditorEdit.TileChange(GridKind.ROW, first.id, Widget(image = ImageTile(url = "http://example.com/cat.png"), place = first.place)))
            waitForIdle()
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            waitForIdle()
        }, check = SheetTextsLaidOut) { state -> CardEditor(state, platform, onBack = {}) }
    }

    private val computerTile = { place: Place ->
        Widget(computer = ComputerTile(device = Sample.theoPc.bytes, elements = listOf("cpu", "memory")), place = place)
    }

    private val newYearTile = { place: Place ->
        Widget(season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027), forms = listOf(Form.FORM_GLOBE), place = place)
    }

    private fun tilePanel(dark: Boolean, tile: ((Place) -> Widget)? = null, then: DesktopComposeUiTest.() -> Unit = {}) =
        rule.screen(PHONE_WIDTH, PANEL_HEIGHT, dark = dark, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            tile?.let { state.replaceFirstTile(it) }
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            waitForIdle()
            then()
            waitForIdle()
        }, check = SheetTextsLaidOut) { state -> CardEditor(state, platform, onBack = {}) }

    private fun desktopTilePanel(dark: Boolean, tile: ((Place) -> Widget)?, selects: Boolean = true, at: Int = 0, then: DesktopComposeUiTest.() -> Unit = {}) =
        rule.screen(DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = dark, make = editorState(Sample.friends, platform.builtinSources), act = { state ->
            state.select(EditorScope.Main)
            waitForIdle()
            tile?.let { if (at == WEATHER_INDEX) state.replaceWeather(it) else state.replaceFirstTile(it) }
            waitForIdle()
            if (selects) onAllNodesWithTag(GRID_TILE_TAG)[at].performClick()
            waitForIdle()
            then()
            waitForIdle()
        }, check = TextsLaidOut) { state -> CardEditor(state, platform, onBack = {}, layoutClass = LayoutClass.DESKTOP) }

    private fun EditorState.replaceWeather(tile: (Place) -> Widget) {
        val weather = ui.layout.detail.fittedInto(GridKind.DETAIL).first { it.weather != null }
        submit(EditorEdit.TileChange(GridKind.DETAIL, weather.id, tile(weather.place!!)))
    }

    private fun EditorState.replaceFirstTile(tile: (Place) -> Widget) {
        val first = ui.layout.row.fittedInto(GridKind.ROW).first()
        submit(EditorEdit.TileChange(GridKind.ROW, first.id, tile(first.place!!)))
    }

    private fun editor(make: (CoroutineScope) -> EditorState, still: Boolean = false, act: (EditorState) -> Unit = {}) =
        (if (still) rule.still() else rule).screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = make, act = { act(it) }, check = TextsLaidOut) { state ->
            CardEditor(state, platform, onBack = {})
        }

    private fun DesktopComposeUiTest.holdOwnCard() {
        onAllNodesWithText(Sample.ME_NAME).onFirst().performTouchInput { longClick() }
        waitForIdle()
    }
}

private class AskedEditor(agent: Agent, platform: SnapshotPlatform, room: RoomId) : AutoCloseable {
    val state = EditorState(agent, platform.builtinSources, room)
    val ask = AskState(agent, agent.customTiles, agent.customCards, DemoClock())

    override fun close() {
        ask.close()
        state.close()
    }
}

private fun SampleAgent.withOwnCup() = apply {
    runBlocking {
        val ref = customTiles.placeTile(TileLook("coffee", null, TileSize(2, 2), null, TileSetup()), approvedLines = emptyList())
        val cup = Widget(id = "cup", scene = SceneTile(ref = ref), place = Place(col = 0, row = 0, cols = 2, rows = 2))
        editAccount(null) { it.copy(main_card = Card(layout = Layout(detail = listOf(cup)))) }
    }
}

private class AskingAgent(sample: SampleAgent) : Agent by sample {
    private val tiles = listOf("coffee" to TileSize(2, 2), "water" to TileSize(2, 2), "gpu" to TileSize(4, 2))
    private val drawn = runBlocking {
        tiles.map { (tile, size) ->
            val previews = sample.customTiles.tilePreviews(flowOf(TileLook(tile, null, size, null, TileSetup()))).first()
            WorkTile(tile, size, SceneDrawing(tile = tile, scene = previews.getValue(size).scene, cols = size.cols, rows = size.rows))
        }
    }

    override val customCards: CustomCards = object : CustomCards by CustomCards.None {
        override val cards = MutableStateFlow(
            listOf(CustomCard(ASKED_CARD, "", null, CardMakeup.MIX, null, TileWishView.Working(ASKED_WORDS), theme = ASKED_WORDS)),
        )

        override fun cardInWork(card: String) = flowOf(if (card == ASKED_CARD) drawn else emptyList())
    }

    override val customTiles: CustomTiles = object : CustomTiles by sample.customTiles {
        override val tileAgentHost: TileAgentHost = object : TileAgentHost by checkNotNull(sample.customTiles.tileAgentHost) {
            override val state = MutableStateFlow<TileAgentState>(TileAgentState.Serving("", ""))
            override val run = MutableStateFlow<TileRun?>(TileRun.Drawing(ASKED_CARD, "Codex", DEMO_START - 70.seconds, DEMO_START))
        }
    }
}

private class PendingPictures : EventListener() {
    private val started = AtomicInteger()
    private val finished = AtomicInteger()
    val settled get() = started.get() > 0 && started.get() == finished.get()

    override fun onStart(request: ImageRequest) {
        started.incrementAndGet()
    }

    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
        finished.incrementAndGet()
    }

    override fun onError(request: ImageRequest, result: ErrorResult) {
        finished.incrementAndGet()
    }

    override fun onCancel(request: ImageRequest) {
        finished.incrementAndGet()
    }
}

private enum class SamplePicture(val width: Int, val height: Int, val ground: Long, val mark: Long) {
    PORTRAIT(width = 120, height = 220, ground = 0xFFE8A0A8, mark = 0xFF2B2830),
    LANDSCAPE(width = 260, height = 140, ground = 0xFF7BB6A4, mark = 0xFFE7C26B),
    NEARLY_WHITE(width = 160, height = 160, ground = 0xFFFCFCFA, mark = 0xFFE4E2DE),
    NEARLY_BLACK(width = 160, height = 160, ground = 0xFF0B0A0E, mark = 0xFF211F26),
    ;

    fun encoded(): ByteArray = Surface.makeRasterN32Premul(width, height).use { surface ->
        val paint = Paint().apply { color = mark.toInt() }
        surface.canvas.clear(ground.toInt())
        surface.canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) * 0.3f, paint)
        surface.canvas.drawCircle(0f, 0f, minOf(width, height) * 0.25f, paint)
        surface.canvas.drawCircle(width.toFloat(), height.toFloat(), minOf(width, height) * 0.25f, paint)
        surface.makeImageSnapshot().use { checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes }
    }
}

private val ONE_PICTURE = listOf(SamplePicture.PORTRAIT)
private val THREE_PICTURES = listOf(SamplePicture.LANDSCAPE, SamplePicture.NEARLY_WHITE, SamplePicture.NEARLY_BLACK)

private class Pictured(of: CustomTiles) : CustomTiles by of {
    override val tileAgentHost: TileAgentHost = object : TileAgentHost by checkNotNull(of.tileAgentHost) {
        override val pictures = object : RequestPictures {
            override suspend fun read(bytes: ByteArray, held: Int) = PictureRead.Taken(RequestPicture(bytes))

            override suspend fun keep(request: String, at: Instant, pictures: List<RequestPicture>) = true

            override suspend fun forget(request: String) = Unit

            override suspend fun of(request: String) = emptyList<RequestPicture>()

            override suspend fun attached(request: String) = emptyList<RequestPicture>()
        }
    }
}

private object RefusedHttp : Fetcher.Factory<Uri> {
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
        if (data.scheme == "http" || data.scheme == "https") Fetcher { throw IOException("snapshot_http_refused") } else null
}
