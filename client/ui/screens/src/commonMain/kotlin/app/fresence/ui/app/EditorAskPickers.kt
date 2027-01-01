package app.fresence.ui.app

import androidx.compose.runtime.Composable
import app.fresence.model.PlaceSearch
import app.fresence.ui.editor.DatePick
import app.fresence.ui.editor.TimePick
import app.fresence.ui.editor.city.CityChoice
import app.fresence.ui.editor.city.CitySheet
import app.fresence.ui.editor.short
import app.fresence.ui.platform.Platform
import app.fresence.ui.rooms.ask.AskPickers
import fresence.content.v1.TilePlace
import fresence.content.v1.WeatherPlace
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

internal class EditorAskPickers(private val platform: Platform) : AskPickers {
    override fun label(date: LocalDate) = date.short()

    @Composable
    override fun Date(date: LocalDate, onPick: (LocalDate) -> Unit, onClose: () -> Unit) = DatePick(date, onPick, onClose)

    @Composable
    override fun Time(time: LocalTime, onPick: (LocalTime) -> Unit, onClose: () -> Unit) =
        TimePick(time, removable = false, onPick = { picked -> picked?.let(onPick) }, onClose = onClose)

    @Composable
    override fun Place(picked: TilePlace?, search: PlaceSearch, onPick: (TilePlace) -> Unit, onClose: () -> Unit) {
        val chosen = picked?.let { WeatherPlace(name = it.name, lat_e4 = it.lat_e4, lon_e4 = it.lon_e4) }
        CitySheet(
            CityChoice(chosen, search, platform.cityLocator, platform.hasHover),
            onPick = { found -> found?.let { onPick(TilePlace(name = it.name, lat_e4 = it.lat_e4, lon_e4 = it.lon_e4)) } },
            onDismiss = onClose,
        )
    }
}
