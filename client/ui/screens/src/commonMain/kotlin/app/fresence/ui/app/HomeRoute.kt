package app.fresence.ui.app

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.savedstate.SavedState
import androidx.savedstate.serialization.SavedStateConfiguration
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import app.fresence.model.RoomId
import app.fresence.ui.factory.FactoryDraft
import app.fresence.ui.factory.FactoryVisit
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.Refusal
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.room.EditorVisit
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.settings.SettingsPane
import app.fresence.ui.settings.SettingsSection
import app.fresence.ui.settings.SettingsSubpage
import app.fresence.ui.settings.rememberSettingsPane
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.pageSurface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import okio.ByteString.Companion.decodeHex

@Serializable
internal sealed interface HomeRoute : NavKey {
    val name: String get() = pageName()
    val holdsCards: Boolean get() = false

    fun fadesOn(layout: LayoutClass): Boolean = false

    @Serializable data object Home : HomeRoute {
        override val holdsCards get() = true
    }

    @Serializable data class RoomPage(val room: String) : HomeRoute

    @Serializable data object Settings : HomeRoute

    @Serializable data object Rooms : HomeRoute

    @Serializable data object Advanced : HomeRoute

    @Serializable data object Profile : HomeRoute

    @Serializable data object Editor : HomeRoute {
        override fun fadesOn(layout: LayoutClass) = layout == LayoutClass.DESKTOP
    }

    @Serializable data object Packs : HomeRoute {
        override val holdsCards get() = true
    }

    @Serializable
    data class Factory(val tile: String, val cols: Int, val rows: Int, val from: String? = null, val request: String = "", val correcting: Boolean = false) :
        HomeRoute

    @Serializable data object Devices : HomeRoute

    @Serializable data object Hide : HomeRoute

    @Serializable data object Lifetimes : HomeRoute

    @Serializable data object View : HomeRoute

    @Serializable data object About : HomeRoute

    @Serializable data object Widgets : HomeRoute

    @Serializable data object Shortcuts : HomeRoute

    @Serializable data object ConnectShell : HomeRoute

    @Serializable data object Integrations : HomeRoute

    @Serializable data object Security : HomeRoute

    @Serializable data object Energy : HomeRoute

    @Serializable data object Licenses : HomeRoute

    @Serializable data object Reports : HomeRoute

    @Serializable data class Report(val code: String) : HomeRoute
}

internal fun ColorScheme.pageColor(route: HomeRoute): Color = if (route.holdsCards) pageSurface else surface

internal val HomePath: List<HomeRoute> = listOf(HomeRoute.Home)
internal val SettingsPath: List<HomeRoute> = listOf(HomeRoute.Home, HomeRoute.Settings)
internal val EditorPath: List<HomeRoute> = listOf(HomeRoute.Home, HomeRoute.Editor)
internal val ReportsPath: List<HomeRoute> = listOf(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About, HomeRoute.Reports)

internal val HomeRoutesConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(HomeRoute.Home::class)
            subclass(HomeRoute.RoomPage::class)
            subclass(HomeRoute.Settings::class)
            subclass(HomeRoute.Rooms::class)
            subclass(HomeRoute.Advanced::class)
            subclass(HomeRoute.Profile::class)
            subclass(HomeRoute.Editor::class)
            subclass(HomeRoute.Packs::class)
            subclass(HomeRoute.Factory::class)
            subclass(HomeRoute.Devices::class)
            subclass(HomeRoute.Hide::class)
            subclass(HomeRoute.Lifetimes::class)
            subclass(HomeRoute.View::class)
            subclass(HomeRoute.About::class)
            subclass(HomeRoute.Widgets::class)
            subclass(HomeRoute.Shortcuts::class)
            subclass(HomeRoute.ConnectShell::class)
            subclass(HomeRoute.Integrations::class)
            subclass(HomeRoute.Security::class)
            subclass(HomeRoute.Energy::class)
            subclass(HomeRoute.Licenses::class)
            subclass(HomeRoute.Reports::class)
            subclass(HomeRoute.Report::class)
        }
    }
}

@Composable
internal fun rememberHomeBackStack(): NavBackStack<HomeRoute> = rememberSaveable(saver = HomeBackStackSaver) { NavBackStack<HomeRoute>(HomeRoute.Home) }

private val HomeBackStackSerializer = NavBackStackSerializer(HomeRoute.serializer())

private val HomeBackStackSaver = Saver<NavBackStack<HomeRoute>, SavedState>(
    save = { encodeToSavedState(HomeBackStackSerializer, it, HomeRoutesConfiguration) },
    restore = { decodeFromSavedState(HomeBackStackSerializer, it, HomeRoutesConfiguration) },
)

// What the home screen has open that its back stack does not hold.
@Stable
internal class HomeOpened(
    panel: String? = null,
    editorFrom: String = "",
    editorOnRoom: Boolean = false,
    editorTile: String? = null,
    factoryDraft: FactoryDraft? = null,
    corrections: Map<String, String> = emptyMap(),
) {
    // The room page a computer shows beside the cards, as hex.
    var panel by mutableStateOf(panel)

    // The room the editor was opened from as hex, empty for Main.
    var editorFrom by mutableStateOf(editorFrom)

    // Whether the editor opens on the card of that room, not on Main.
    var editorOnRoom by mutableStateOf(editorOnRoom)

    var editorTile by mutableStateOf(editorTile)

    var factoryDraft by mutableStateOf(factoryDraft)
        private set

    /** The unsent correction of each finished card, by card id. */
    var corrections by mutableStateOf(corrections)
        private set

    fun keepCorrection(correction: Pair<String, String>?) {
        val (card, words) = correction ?: return
        corrections = if (words.isBlank()) corrections - card else corrections + (card to words)
    }

    /** A new tile asked for again is the one still waiting for its answer. */
    fun factoryTile(visit: FactoryVisit): String? = visit.tile ?: factoryDraft?.takeIf { it.fresh && visit.request.isEmpty() }?.tile

    fun keepFactoryDraft(tile: String, draft: FactoryDraft?) {
        val held = factoryDraft
        if (draft == null) {
            if (held?.tile == tile) factoryDraft = null
        } else if (draft.handed || held?.handed != true || held.tile == draft.tile) {
            factoryDraft = draft
        }
    }

    companion object {
        val Saver = listSaver<HomeOpened, String?>(
            save = {
                val draft = it.factoryDraft
                val refused = draft?.refusal?.standing
                val pastedTask = (draft?.refusal is Refusal.Task).toString()
                val factory = listOf(draft?.tile, draft?.text, draft?.handed.toString(), draft?.fresh.toString(), pastedTask, refused?.words, refused?.answer)
                listOf(it.panel, it.editorFrom, it.editorOnRoom.toString(), it.editorTile) + factory +
                    it.corrections.flatMap { (card, words) -> listOf(card, words) }
            },
            restore = { saved ->
                val (panel, editorFrom, editorOnRoom, editorTile) = saved
                val (tile, text, handed, fresh, pastedTask) = saved.drop(4)
                val (words, answer) = saved.drop(9)
                val corrections = saved.drop(11).chunked(2).associate { (card, typed) -> card.orEmpty() to typed.orEmpty() }
                val standing = words?.let { Refusal.Answer.of(it, answer.orEmpty()) }
                val refusal = if (pastedTask.toBoolean()) Refusal.Task(standing) else standing
                val draft = tile?.let { FactoryDraft(it, text.orEmpty(), handed.toBoolean(), fresh.toBoolean(), refusal) }
                HomeOpened(panel, editorFrom.orEmpty(), editorOnRoom.toBoolean(), editorTile, draft, corrections)
            },
        )
    }
}

// Moves the home screen: the back stack and what is open beside it.
@Stable
internal class HomeNavigator(
    val pages: PageStack<HomeRoute>,
    val settingsPane: SettingsPane,
    val opened: HomeOpened,
    private val rooms: RoomsState,
    private val computer: Boolean,
) {
    var panel: String?
        get() = opened.panel
        private set(room) {
            opened.panel = room
        }

    val roomsOnScreen: Flow<Set<RoomId>> =
        combine(rooms.uiState.map { it.current }, snapshotFlow { pages.top to panel }) { current, (top, beside) ->
            if (top == HomeRoute.Home) {
                setOfNotNull(current, beside?.let { RoomId(it.decodeHex()) })
            } else {
                val inSettings = settingsPane.shown?.takeIf { top == HomeRoute.Settings && it.page == SettingsSubpage.Room }?.arg
                setOfNotNull(((top as? HomeRoute.RoomPage)?.room ?: inSettings)?.let { RoomId(it.decodeHex()) })
            }
        }

    val atBareHome: Boolean get() = pages.top == HomeRoute.Home && panel == null

    val editorVisit: EditorVisit get() = EditorVisit(opened.editorFrom.takeIf { it.isNotEmpty() }?.let { RoomId(it.decodeHex()) }, opened.editorTile)

    val editorStart: RoomId? get() = editorVisit.room.takeIf { opened.editorOnRoom }

    val editorKey: String? get() = (opened.editorFrom + opened.editorTile.orEmpty()).takeIf { HomeRoute.Editor in pages.layers }

    fun home() {
        pages.reset(HomePath)
        panel = null
    }

    fun showRoom(room: RoomId) {
        home()
        rooms.select(room)
    }

    fun openRoomPage(room: RoomId) {
        if (computer) {
            panel = room.bytes.hex()
        } else {
            openListedRoom(room)
        }
    }

    fun openListedRoom(room: RoomId) = pages.open(HomeRoute.RoomPage(room.bytes.hex()))

    fun closePanel() {
        panel = null
    }

    fun openEditor(visit: EditorVisit = EditorVisit(), onRoom: Boolean = rooms.hasOwnCardIn(visit.room)) {
        aimEditor(visit, onRoom)
        pages.open(HomeRoute.Editor)
    }

    fun reopenEditor(room: RoomId?) = openEditor(EditorVisit(room ?: rooms.ui.current), onRoom = room != null)

    private fun aimEditor(visit: EditorVisit, onRoom: Boolean) {
        opened.editorFrom = visit.room?.bytes?.hex().orEmpty()
        opened.editorOnRoom = onRoom
        opened.editorTile = visit.tile
    }

    fun openFactory(tile: String, visit: FactoryVisit) = pages.open(HomeRoute.Factory(tile, visit.size.cols, visit.size.rows, visit.from, visit.request))

    fun openSetCard(card: String, correcting: Boolean) = pages.open(HomeRoute.Factory(card, MadeTileSize.cols, MadeTileSize.rows, correcting = correcting))

    // A request from outside the app: an editor already on top keeps its room.
    fun showEditor(room: RoomId?) {
        if (pages.top == HomeRoute.Editor) return
        aimEditor(EditorVisit(room), rooms.hasOwnCardIn(room))
        pages.reset(EditorPath)
    }

    fun showReports(layout: LayoutClass) {
        if (layout == LayoutClass.DESKTOP) {
            settingsPane.show(SettingsSection.About, SettingsSubpage.Reports)
            pages.reset(SettingsPath)
        } else {
            pages.reset(ReportsPath)
        }
    }
}

@Composable
internal fun rememberHomeNavigator(rooms: RoomsState, computer: Boolean): HomeNavigator {
    val pages = rememberPageStack(rememberHomeBackStack())
    val settingsPane = rememberSettingsPane()
    val opened = rememberSaveable(saver = HomeOpened.Saver) { HomeOpened() }
    return remember(pages, settingsPane, opened, rooms, computer) { HomeNavigator(pages, settingsPane, opened, rooms, computer) }
}
