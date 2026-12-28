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
import app.fresence.ui.settings.SettingsSection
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
internal sealed interface HomeRoute : PageKey {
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

    /** [room] is the room it was opened from, null for Main; [onRoom] opens the card of that room and not Main; [tile] opens selected. */
    @Serializable
    data class Editor(val room: String? = null, val onRoom: Boolean = false, val tile: String? = null) : HomeRoute {
        constructor(visit: EditorVisit, onRoom: Boolean) : this(visit.room?.bytes?.hex(), onRoom, visit.tile)

        override val pageId: Any get() = "Editor"
        val from: RoomId? get() = room?.let { RoomId(it.decodeHex()) }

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

    @Serializable data object Agents : HomeRoute

    @Serializable data object Security : HomeRoute

    @Serializable data object Energy : HomeRoute

    @Serializable data object Licenses : HomeRoute

    @Serializable data object Reports : HomeRoute

    @Serializable data class Report(val code: String) : HomeRoute
}

// The pages a wide window draws beside the settings list; a narrow one gives each a page of its own.
internal val HomeRoute.inSettingsPane: Boolean
    get() = when (this) {
        HomeRoute.Profile, HomeRoute.Rooms, is HomeRoute.RoomPage, HomeRoute.Devices, HomeRoute.Lifetimes -> true
        HomeRoute.Advanced, HomeRoute.View, HomeRoute.Hide, HomeRoute.Integrations, HomeRoute.Agents, HomeRoute.Shortcuts -> true
        HomeRoute.About, HomeRoute.Security, HomeRoute.Energy, HomeRoute.Licenses -> true
        HomeRoute.Reports, is HomeRoute.Report, HomeRoute.Widgets, HomeRoute.ConnectShell -> true
        HomeRoute.Home, HomeRoute.Settings, is HomeRoute.Editor, HomeRoute.Packs -> false
        is HomeRoute.Factory -> false
    }

internal fun settingsPaneRun(path: List<HomeRoute>): List<HomeRoute> {
    val at = path.indexOf(HomeRoute.Settings)
    return if (at < 0) emptyList() else path.drop(at + 1).takeWhile { it.inSettingsPane }
}

/** What the wide settings page draws beside its list, read from the page stack. */
internal class SettingsPaneState(private val pages: PageStack<HomeRoute>) {
    // Kept while Settings leaves: the stack has dropped its run by then.
    private var kept: HomeRoute = HomeRoute.Profile

    private val run: List<HomeRoute> get() = settingsPaneRun(pages.entries)

    val shown: HomeRoute
        get() {
            if (HomeRoute.Settings in pages.entries) kept = run.lastOrNull() ?: HomeRoute.Profile
            return kept
        }

    val section: SettingsSection?
        get() {
            val first = run.firstOrNull() ?: shown
            return SettingsSection.entries.find { it.route() == first }
        }

    val nested: Boolean get() = run.size > 1

    fun select(section: SettingsSection) = pages.reset(SettingsPath + section.route())

    fun close() = pages.popPage()

    /** Puts the default section into the stack once the user works in it. */
    fun keep() {
        if (pages.top == HomeRoute.Settings) pages.reset(SettingsPath + HomeRoute.Profile)
    }
}

internal val ListDetailPages: (List<HomeRoute>) -> List<HomeRoute> = { path ->
    val run = settingsPaneRun(path).size
    if (run == 0) path else path.take(path.indexOf(HomeRoute.Settings) + 1) + path.drop(path.indexOf(HomeRoute.Settings) + 1 + run)
}

internal val ProfileBesideTheList: (List<HomeRoute>) -> HomeRoute? = { path ->
    HomeRoute.Profile.takeIf { HomeRoute.Settings in path && settingsPaneRun(path).isEmpty() }
}

internal val ListBesideDetail = PageArrangement(layout = ListDetailPages, beside = ProfileBesideTheList)

internal val OneByOne = PageArrangement<HomeRoute>(keeps = { it == HomeRoute.Settings })

internal fun SettingsSection.route(): HomeRoute = when (this) {
    SettingsSection.Profile -> HomeRoute.Profile
    SettingsSection.Rooms -> HomeRoute.Rooms
    SettingsSection.Devices -> HomeRoute.Devices
    SettingsSection.Media -> HomeRoute.Lifetimes
    SettingsSection.Shell -> HomeRoute.ConnectShell
    SettingsSection.Advanced -> HomeRoute.Advanced
    SettingsSection.About -> HomeRoute.About
}

internal fun ColorScheme.pageColor(route: HomeRoute): Color = if (route.holdsCards) pageSurface else surface

internal val HomePath: List<HomeRoute> = listOf(HomeRoute.Home)
internal val SettingsPath: List<HomeRoute> = listOf(HomeRoute.Home, HomeRoute.Settings)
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
            subclass(HomeRoute.Agents::class)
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
internal class HomeOpened(panel: String? = null, factoryDraft: FactoryDraft? = null, corrections: Map<String, String> = emptyMap()) {
    // The room page a computer shows beside the cards, as hex.
    var panel by mutableStateOf(panel)

    var factoryDraft by mutableStateOf(factoryDraft)
        private set

    /** The unsent correction of each finished card and made tile, by its id. */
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
                listOf(it.panel) + factory +
                    it.corrections.flatMap { (card, words) -> listOf(card, words) }
            },
            restore = { saved ->
                val (tile, text, handed, fresh, pastedTask) = saved.drop(1)
                val (words, answer) = saved.drop(6)
                val corrections = saved.drop(8).chunked(2).associate { (card, typed) -> card.orEmpty() to typed.orEmpty() }
                val standing = words?.let { Refusal.Answer.of(it, answer.orEmpty()) }
                val refusal = if (pastedTask.toBoolean()) Refusal.Task(standing) else standing
                val draft = tile?.let { FactoryDraft(it, text.orEmpty(), handed.toBoolean(), fresh.toBoolean(), refusal) }
                HomeOpened(saved.first(), draft, corrections)
            },
        )
    }
}

// Moves the home screen: the back stack and what is open beside it.
@Stable
internal class HomeNavigator(val pages: PageStack<HomeRoute>, val opened: HomeOpened, private val rooms: RoomsState, private val computer: Boolean) {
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
                setOfNotNull((top as? HomeRoute.RoomPage)?.room?.let { RoomId(it.decodeHex()) })
            }
        }

    val atBareHome: Boolean get() = pages.top == HomeRoute.Home && panel == null

    // Also while its page is leaving, under the pages over it too.
    val editor: HomeRoute.Editor? get() = pages.layers.firstNotNullOfOrNull { it as? HomeRoute.Editor }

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

    fun openEditor(visit: EditorVisit = EditorVisit(), onRoom: Boolean = rooms.hasOwnCardIn(visit.room)) = pages.open(HomeRoute.Editor(visit, onRoom))

    fun reopenEditor(room: RoomId?) = openEditor(EditorVisit(room ?: rooms.ui.current), onRoom = room != null)

    fun openFactory(tile: String, visit: FactoryVisit) = pages.open(HomeRoute.Factory(tile, visit.size.cols, visit.size.rows, visit.from, visit.request))

    fun openSetCard(card: String, correcting: Boolean) = pages.open(HomeRoute.Factory(card, MadeTileSize.cols, MadeTileSize.rows, correcting = correcting))

    // A request from outside the app: an editor already on top keeps its room.
    fun showEditor(room: RoomId?) {
        if (pages.top !is HomeRoute.Editor) pages.reset(HomePath + HomeRoute.Editor(EditorVisit(room), rooms.hasOwnCardIn(room)))
    }

    fun showReports() = pages.reset(ReportsPath)
}

@Composable
internal fun rememberHomeNavigator(rooms: RoomsState, computer: Boolean): HomeNavigator {
    val pages = rememberPageStack(rememberHomeBackStack())
    val opened = rememberSaveable(saver = HomeOpened.Saver) { HomeOpened() }
    return remember(pages, opened, rooms, computer) { HomeNavigator(pages, opened, rooms, computer) }
}
