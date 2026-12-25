package app.fresence.ui.app

import app.fresence.card.grid.CardGridChaosTest
import app.fresence.card.tile.ViewerModelChaosTest
import app.fresence.ui.editor.EditorCatalogChaosTest
import app.fresence.ui.editor.EditorCatalogPhoneChaosTest
import app.fresence.ui.editor.EditorResizeChaosTest
import app.fresence.ui.editor.EditorSheetChaosTest
import app.fresence.ui.editor.GridChaosTest
import app.fresence.ui.editor.PackPagerChaosTest
import app.fresence.ui.factory.FactoryVersionsChaosTest
import app.fresence.ui.media.PostFlowChaosTest
import app.fresence.ui.room.CardLongPressChaosTest
import app.fresence.ui.room.HoldMenuChaosTest
import app.fresence.ui.room.RoomPanelChaosTest
import app.fresence.ui.room.RoomSwipeTest
import kotlin.reflect.KClass

internal sealed interface TwitchyCoverage {
    class Twitched(val tests: List<KClass<*>>) : TwitchyCoverage

    class OptedOut(val reason: String) : TwitchyCoverage
}

private fun twitched(vararg tests: KClass<*>) = TwitchyCoverage.Twitched(tests.toList())

private fun optedOut(reason: String) = TwitchyCoverage.OptedOut(reason)

private const val PLAIN_PAGE = "rows, switches and vertical scroll only, no gesture of its own"
private const val NO_TWITCH_YET = "has its own gestures and no twitch test yet"

internal val TwitchyScreens: Map<KClass<out HomeRoute>, TwitchyCoverage> = mapOf(
    HomeRoute.Home::class to twitched(
        RoomSwipeTest::class,
        RoomPanelChaosTest::class,
        CardLongPressChaosTest::class,
        HoldMenuChaosTest::class,
        CardGridChaosTest::class,
        ViewerModelChaosTest::class,
        PageStackChaosTest::class,
        PostFlowChaosTest::class,
    ),
    HomeRoute.Editor::class to twitched(
        GridChaosTest::class,
        EditorResizeChaosTest::class,
        EditorCatalogChaosTest::class,
        EditorCatalogPhoneChaosTest::class,
        EditorSheetChaosTest::class,
    ),
    HomeRoute.Packs::class to twitched(PackPagerChaosTest::class),
    HomeRoute.Factory::class to twitched(FactoryVersionsChaosTest::class),
    HomeRoute.RoomPage::class to optedOut("RoomPage.kt $NO_TWITCH_YET"),
    HomeRoute.Profile::class to optedOut("the avatar crop $NO_TWITCH_YET"),
    HomeRoute.Report::class to optedOut("the screenshot markup $NO_TWITCH_YET"),
    HomeRoute.Settings::class to optedOut(PLAIN_PAGE),
    HomeRoute.Rooms::class to optedOut(PLAIN_PAGE),
    HomeRoute.Advanced::class to optedOut(PLAIN_PAGE),
    HomeRoute.Devices::class to optedOut(PLAIN_PAGE),
    HomeRoute.Hide::class to optedOut(PLAIN_PAGE),
    HomeRoute.Lifetimes::class to optedOut(PLAIN_PAGE),
    HomeRoute.View::class to optedOut(PLAIN_PAGE),
    HomeRoute.About::class to optedOut(PLAIN_PAGE),
    HomeRoute.Widgets::class to optedOut(PLAIN_PAGE),
    HomeRoute.Shortcuts::class to optedOut(PLAIN_PAGE),
    HomeRoute.ConnectShell::class to optedOut(PLAIN_PAGE),
    HomeRoute.Integrations::class to optedOut(PLAIN_PAGE),
    HomeRoute.Security::class to optedOut(PLAIN_PAGE),
    HomeRoute.Energy::class to optedOut(PLAIN_PAGE),
    HomeRoute.Licenses::class to optedOut(PLAIN_PAGE),
    HomeRoute.Reports::class to optedOut(PLAIN_PAGE),
)
