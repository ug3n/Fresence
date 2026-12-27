package app.fresence.ui.editor.city

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.ClientError
import app.fresence.model.PLACE_QUERY_MIN
import app.fresence.model.PlaceSearch
import app.fresence.ui.platform.CityFix
import app.fresence.ui.platform.CityLocator
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlin.math.PI
import kotlin.math.cos
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal val TypingPause = 300.milliseconds

internal sealed interface CityResults {
    data object Idle : CityResults

    data class Found(val places: List<WeatherPlace>) : CityResults

    data class Missing(val name: String) : CityResults

    data object Offline : CityResults

    data object Failed : CityResults

    data object Denied : CityResults

    data object Unlocated : CityResults
}

internal class CityQuery(private val places: PlaceSearch, private val locator: CityLocator?) {
    var text by mutableStateOf("")
        private set
    var near by mutableStateOf<CityFix.Found?>(null)
        private set
    var results by mutableStateOf<CityResults>(CityResults.Idle)
        private set
    var locating by mutableStateOf(false)
        private set
    private var answered = ""
    private var searching = false
    private var retries by mutableIntStateOf(0)

    val best: WeatherPlace? get() = (results as? CityResults.Found)?.places?.first()?.takeIf { answered == text.trim() }

    fun type(next: String) {
        text = next
        near = null
    }

    suspend fun follow() {
        snapshotFlow { Triple(text, near, retries) }
            .debounce { (name) -> if (name.trim().length < PLACE_QUERY_MIN) Duration.ZERO else TypingPause }
            .collectLatest { search() }
    }

    fun done(): WeatherPlace? {
        val unanswered = results == CityResults.Offline || results == CityResults.Failed
        if (unanswered && !searching) retries++
        return best
    }

    suspend fun search() {
        val name = text.trim()
        if (name.length < PLACE_QUERY_MIN) {
            results = CityResults.Idle
            return
        }
        val fix = near
        searching = true
        val answer: CityResults = try {
            attempt { places.searchPlaces(name) }.fold(
                { found ->
                    if (found.isEmpty()) {
                        CityResults.Missing(name)
                    } else {
                        CityResults.Found(if (fix == null) found else found.sortedBy(fix::squaredDistanceTo))
                    }
                },
                { if (it.asClientError() == ClientError.Offline) CityResults.Offline else CityResults.Failed },
            )
        } finally {
            searching = false
        }
        answered = name
        results = answer
    }

    suspend fun locate() {
        val locator = locator ?: return
        val typed = text
        locating = true
        try {
            val fix = attempt { locator.locate() }.getOrDefault(CityFix.Unavailable)
            if (text != typed) return
            when (fix) {
                is CityFix.Found -> {
                    near = fix
                    text = fix.city
                }
                CityFix.Denied -> results = CityResults.Denied
                CityFix.Unavailable -> results = CityResults.Unlocated
            }
        } finally {
            locating = false
        }
    }
}

private fun CityFix.Found.squaredDistanceTo(place: WeatherPlace): Double {
    val north = place.lat_e4 / 1e4 - latitude
    val east = ((place.lon_e4 / 1e4 - longitude + 540) % 360 - 180) * cos(latitude * PI / 180)
    return north * north + east * east
}
