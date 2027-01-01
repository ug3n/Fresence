package app.fresence.ui.rooms.ask

import androidx.compose.runtime.Composable
import app.fresence.model.PlaceSearch
import fresence.content.v1.TilePlace
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** The app's pickers live in a layer above the rooms, so the app graph hands them in. */
interface AskPickers {
    fun label(date: LocalDate): String

    @Composable
    fun Date(date: LocalDate, onPick: (LocalDate) -> Unit, onClose: () -> Unit)

    @Composable
    fun Time(time: LocalTime, onPick: (LocalTime) -> Unit, onClose: () -> Unit)

    @Composable
    fun Place(picked: TilePlace?, search: PlaceSearch, onPick: (TilePlace) -> Unit, onClose: () -> Unit)
}
