package app.fresence.ui.app

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.savedstate.serialization.SavedStateConfiguration
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import app.fresence.demo.DemoClock
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal fun homeRouteNames(): Set<String> = HomeRoute.serializer().descriptor.getElementDescriptor(1).elementDescriptors.map { it.serialName }.toSet()

@Serializable
@SerialName("app.fresence.ui.app.HomeRoute.Advanced")
private data object SavedAdvanced : NavKey

private class PageModel : ViewModel() {
    var cleared = false

    override fun onCleared() {
        cleared = true
    }
}

private class Seen {
    val models = mutableMapOf<String, PageModel>()
    val counters = mutableMapOf<String, MutableIntState>()
}

@OptIn(ExperimentalTestApi::class)
class HomeRouteTest {
    @Test
    fun everyRouteIsRegisteredForSavedState() {
        val module = HomeRoutesConfiguration.serializersModule
        val unregistered = HomeRoute.serializer().descriptor.getElementDescriptor(1).elementDescriptors
            .filter { module.getPolymorphic(NavKey::class, it.serialName) == null }
            .map { it.serialName }
        assertTrue(homeRouteNames().size > 20, "the route list is not read from the serializer: ${homeRouteNames()}")
        assertEquals(emptyList(), unregistered, "routes missing from HomeRoutesConfiguration")
    }

    @Test
    fun theBackStackWithArgumentRoutesSurvivesTheSavedStateRoundTrip() {
        val serializer = NavBackStackSerializer(PolymorphicSerializer(NavKey::class))
        val opened = listOf(
            HomeRoute.Home,
            HomeRoute.RoomPage("0a1b"),
            HomeRoute.Editor("0a1b", onRoom = true, tile = "clock"),
            HomeRoute.Report("R-1"),
        )
        val saved = encodeToSavedState(serializer, NavBackStack<NavKey>().apply { addAll(opened) }, HomeRoutesConfiguration)
        assertEquals(opened, decodeFromSavedState(serializer, saved, HomeRoutesConfiguration).toList())
    }

    @Test
    fun aStackSavedOnTheAdvancedPageRestoresOnTheAppPage() {
        val serializer = NavBackStackSerializer(PolymorphicSerializer(NavKey::class))
        val before = SavedStateConfiguration {
            serializersModule = SerializersModule { polymorphic(NavKey::class) { subclass(SavedAdvanced::class, SavedAdvanced.serializer()) } }
        }
        val saved = encodeToSavedState(serializer, NavBackStack<NavKey>().apply { add(SavedAdvanced) }, before)
        assertEquals(listOf<NavKey>(HomeRoute.App), decodeFromSavedState(serializer, saved, HomeRoutesConfiguration).toList())
    }

    @Test
    fun aPoppedPageKeepsItsSavedStateAndViewModelUntilItsLayerLeaves() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val seen = Seen()
        setContent { SeenHost(pages, seen) }
        pages.open(HomeRoute.Settings)
        waitForIdle()
        val model = seen.models.getValue("Settings")
        seen.counters.getValue("Settings").intValue = 5
        mainClock.autoAdvance = false
        pages.pop()
        mainClock.advanceTimeByFrame()
        assertTrue(tagged("route_Settings"), "the popped page left before its animation")
        assertFalse(model.cleared, "the view model was cleared while the popped page was still a layer")
        assertEquals(5, seen.counters.getValue("Settings").intValue)
        var frames = 0
        while (tagged("route_Settings") && frames++ < SETTLE) mainClock.advanceTimeByFrame()
        mainClock.autoAdvance = true
        waitForIdle()
        assertFalse(tagged("route_Settings"), "the page never left")
        assertTrue(model.cleared, "the view model outlived its layer")
        pages.open(HomeRoute.Settings)
        waitForIdle()
        assertNotSame(model, seen.models.getValue("Settings"))
        assertEquals(0, seen.counters.getValue("Settings").intValue, "the saved state outlived its layer")
    }

    @Test
    fun aPageOpenedAgainWhileLeavingKeepsItsSavedStateAndViewModel() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val seen = Seen()
        setContent { SeenHost(pages, seen) }
        pages.open(HomeRoute.Settings)
        waitForIdle()
        val model = seen.models.getValue("Settings")
        seen.counters.getValue("Settings").intValue = 5
        mainClock.autoAdvance = false
        pages.pop()
        mainClock.advanceTimeByFrame()
        pages.open(HomeRoute.Settings)
        mainClock.autoAdvance = true
        waitForIdle()
        assertSame(model, seen.models.getValue("Settings"))
        assertEquals(5, seen.counters.getValue("Settings").intValue)
        assertFalse(model.cleared)
    }

    @Test
    fun routesWithArgumentsGetTheirOwnTagStateAndViewModel() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val seen = Seen()
        setContent { SeenHost(pages, seen) }
        pages.open(HomeRoute.RoomPage("a"))
        pages.open(HomeRoute.RoomPage("b"))
        waitForIdle()
        assertTrue(tagged("route_RoomPage"))
        assertNotSame(seen.models.getValue("RoomPage(room=a)"), seen.models.getValue("RoomPage(room=b)"))
        assertNotNull(seen.counters["RoomPage(room=a)"])
        assertFalse(seen.models.getValue("RoomPage(room=a)").cleared)
    }

    @Test
    fun theEditorOpenedForAnotherRoomIsTheSamePageWithTheNewRoom() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val seen = Seen()
        val (first, second) = listOf(HomeRoute.Editor("a"), HomeRoute.Editor("b"))
        setContent { SeenHost(pages, seen) }
        pages.open(first)
        waitForIdle()
        val model = seen.models.getValue(first.toString())
        seen.counters.getValue(first.toString()).intValue = 5
        pages.open(HomeRoute.Packs)
        waitForIdle()
        pages.open(second)
        waitForIdle()
        assertEquals(listOf(HomeRoute.Home, second), pages.layers.toList())
        assertSame(model, seen.models.getValue(second.toString()))
        assertEquals(5, seen.counters.getValue(second.toString()).intValue)
        assertFalse(model.cleared)
    }

    @Test
    fun aSetOpensInTheFieldOfTheEditorOnAComputerWithAgentsAndOnThePageWithoutThem() {
        fun setsPage() = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Editor(), HomeRoute.Packs))
        val computer = setsPage()
        val shown = mutableListOf<Pair<String, Boolean>>()
        computer.openSet("set", correcting = true) { card, correcting -> shown += card to correcting }
        assertEquals(listOf("set" to true), shown)
        assertEquals<HomeRoute>(HomeRoute.Editor(), computer.top)

        val phone = setsPage()
        phone.openSet("set", correcting = true, inField = null)
        assertTrue(phone.top is HomeRoute.Factory)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.tagged(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @androidx.compose.runtime.Composable
    private fun SeenHost(pages: PageStack<HomeRoute>, seen: Seen) {
        TileTime(DemoClock().now()) {
            PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                seen.models[route.toString()] = viewModel { PageModel() }
                seen.counters[route.toString()] = rememberSaveable { mutableIntStateOf(0) }
            }
        }
    }

    private companion object {
        const val SETTLE = 120
    }
}
