package app.fresence.desktop.snapshot

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.roomsHome
import app.fresence.model.AppModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.ui.settings.ViewPage
import app.fresence.ui.settings.ViewState
import com.materialkolor.material3.dynamicColorScheme
import org.junit.Rule
import kotlin.test.Test

private const val WIDTH = 390
private const val HEIGHT = 844
private const val SETTLED_MS = 11_000L
private const val SNOW = "seasonal-look#snow-settles-and-stops/room-opened"
private const val TURNED_OFF = "seasonal-look#the-holiday-look-follows-the-calendar/turned-off"
private val DynamicSeed = Color(0xFFE5006E)

@OptIn(ExperimentalTestApi::class)
class SeasonSnapshotTest {
    @get:Rule
    val rule = SnapshotRule("SeasonSnapshotTest")

    private val platform = SnapshotPlatform()

    private fun meAndTheo(model: AppModel): AppModel = model.copy(
        rooms = model.rooms.map { room ->
            if (room.id == Sample.friends) room.copy(members = room.members.filter { it.account == Sample.me || it.account == Sample.theo }) else room
        },
    )

    private fun snowAtRest(dark: Boolean, scheme: ColorScheme? = null) = rule.screen(
        WIDTH,
        HEIGHT,
        dark = dark,
        scheme = scheme,
        make = roomsHome(Sample.friends, edit = ::meAndTheo),
        act = { mainClock.advanceTimeBy(SETTLED_MS) },
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeason provides Season.NEW_YEAR) {
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
        }
    }

    @Test
    @Snapshot(SNOW)
    fun snowAtRestDark() = snowAtRest(dark = true)

    @Test
    @Snapshot(SNOW)
    fun snowAtRestLight() = snowAtRest(dark = false)

    @Test
    @Snapshot(SNOW)
    fun snowAtRestDynamic() = snowAtRest(dark = true, dynamicColorScheme(seedColor = DynamicSeed, isDark = true))

    @Test
    @Snapshot(TURNED_OFF)
    fun holidayLookOff() = rule.screen(
        WIDTH,
        HEIGHT,
        dark = true,
        make = { scope -> ViewState(SampleAgent(DemoClock())).also { it.setSeason(false) } },
        check = TextsLaidOut,
    ) { ViewPage(it, platform, onBack = {}) }
}
