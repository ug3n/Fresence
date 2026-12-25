package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.model.resolveCard
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Rule
import kotlin.test.Test
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class NewYearTileSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val zone = TimeZone.of("Europe/Berlin")
    private val moments = listOf("2026-12-09T12:00", "2026-12-31T15:00", "2027-01-02T10:00").map { LocalDateTime.parse(it).toInstant(zone) }

    private fun season(form: Form, col: Int, row: Int, size: Int, year: Int) = Widget(
        season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, year),
        forms = listOf(form),
        place = Place(col = col, row = row, cols = size, rows = size),
    )

    private fun tiles(dark: Boolean, year: Int = 2027, moments: List<Instant> = this.moments) = rule.scene(360, 1560, 3f) {
        fun view(vararg widgets: Widget) = resolveCard(
            Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)), layout = Layout(detail = widgets.toList())),
            setOf(Sample.desktop),
            emptyMap(),
            rule.now,
        ).detail
        val round = view(season(Form.FORM_GLOBE, 0, 0, 2, year), season(Form.FORM_TANGERINE, 2, 0, 2, year))
        val fir = view(season(Form.FORM_FIR, 0, 0, 3, year))
        val scheme = fallbackColorScheme(dark)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    moments.forEach { at ->
                        CompositionLocalProvider(LocalNow provides remember { mutableStateOf<Instant>(at) }, LocalZone provides zone) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CardGrid(round, GridKind.DETAIL, null, null)
                                CardGrid(fir, GridKind.DETAIL, null, null)
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("new-year-tile#the-tile-counts-to-the-viewer-s-new-year/last-day")
    fun daysHoursAndKeepsakeLight() = tiles(dark = false)

    @Test
    @Snapshot("new-year-tile#the-tile-counts-to-the-viewer-s-new-year/last-day")
    fun daysHoursAndKeepsakeDark() = tiles(dark = true)

    @Test
    @Snapshot("new-year-tile#the-tile-counts-to-the-viewer-s-new-year/last-day")
    fun fiveDigitDaysToTheLastAcceptedYearFit() = tiles(dark = false, year = 2100, moments = moments.take(1))
}
