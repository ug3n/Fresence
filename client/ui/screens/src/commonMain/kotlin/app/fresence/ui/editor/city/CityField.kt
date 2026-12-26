package app.fresence.ui.editor.city

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.fresence.model.PLACE_QUERY_MIN
import app.fresence.model.PlaceSearch
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.editor.SettingTile
import app.fresence.ui.groupPosition
import app.fresence.ui.platform.CityLocator
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_city_by_ip
import app.fresence.ui.resources.editor_city_clear
import app.fresence.ui.resources.editor_city_denied
import app.fresence.ui.resources.editor_city_failed
import app.fresence.ui.resources.editor_city_locate
import app.fresence.ui.resources.editor_city_none
import app.fresence.ui.resources.editor_city_offline
import app.fresence.ui.resources.editor_city_pill_by_ip
import app.fresence.ui.resources.editor_city_search
import app.fresence.ui.resources.editor_city_unlocated
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.keepSheetOpenOnOverscroll
import app.fresence.uikit.rememberFocusOnShow
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration

private val CityDialogWidth = 420.dp
private val CityDialogHeight = 440.dp

class CityChoice(val picked: WeatherPlace?, val search: PlaceSearch, val locator: CityLocator?, val dialog: Boolean)

@Composable
internal fun CityField(city: CityChoice, refusal: String?, onPick: (WeatherPlace?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingTile(city.picked?.name ?: stringResource(Res.string.editor_city_pill_by_ip), { open = true }, Modifier.fillMaxWidth()) {
            Symbol("location_on", size = 18.dp)
        }
        refusal?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    if (open) CitySheet(city, onPick) { open = false }
}

@Composable
private fun CitySheet(city: CityChoice, onPick: (WeatherPlace?) -> Unit, onDismiss: () -> Unit) {
    var closing by remember { mutableStateOf(false) }
    FresenceSheet(
        onDismiss,
        withKeyboard = true,
        closing = closing,
        dialog = city.dialog,
        dialogWidth = CityDialogWidth,
        padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        spacing = 12.dp,
    ) {
        val height = if (city.dialog) Modifier.height(CityDialogHeight) else Modifier.fillMaxHeight()
        CitySearch(
            city,
            onPick = {
                onPick(it)
                closing = true
            },
            height,
        )
    }
}

@Composable
internal fun CitySearch(city: CityChoice, onPick: (WeatherPlace?) -> Unit, modifier: Modifier = Modifier) {
    val query = remember(city.search, city.locator) { CityQuery(city.search, city.locator) }
    LaunchedEffect(query) {
        snapshotFlow { query.text to query.near }
            .debounce { (text, _) -> if (text.trim().length < PLACE_QUERY_MIN) Duration.ZERO else TypingPause }
            .collectLatest { query.search() }
    }
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        CityQueryField(query, onPick)
        Column(
            Modifier.weight(1f).keepSheetOpenOnOverscroll().verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(12.dp),
        ) {
            CityShortcuts(city, query, onPick)
            CityAnswer(query.results, city.picked, onPick)
        }
    }
}

@Composable
private fun CityQueryField(query: CityQuery, onPick: (WeatherPlace?) -> Unit) {
    val focus = rememberFocusOnShow()
    OutlinedTextField(
        value = query.text,
        onValueChange = query::type,
        placeholder = { Text(stringResource(Res.string.editor_city_search)) },
        leadingIcon = { Symbol("search") },
        trailingIcon = if (query.text.isEmpty()) {
            null
        } else {
            {
                val clear = {
                    query.type("")
                    focus.requestFocus()
                    Unit
                }
                val label = stringResource(Res.string.editor_city_clear)
                Tooltip(label) {
                    IconButton(clear) { Symbol("close", contentDescription = label) }
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { query.best?.let(onPick) }),
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun CityShortcuts(city: CityChoice, query: CityQuery, onPick: (WeatherPlace?) -> Unit) {
    val runner = LocalRunner.current
    SettingsGroup {
        SettingsItem(
            if (city.locator == null) GroupPosition.SINGLE else GroupPosition.FIRST,
            "public",
            IconTone.NEUTRAL,
            stringResource(Res.string.editor_city_by_ip),
            summary = null,
            onClick = { onPick(null) },
            trailing = { PickedMark(city.picked == null) },
        )
        if (city.locator != null) {
            SettingsItem(
                GroupPosition.LAST,
                "my_location",
                IconTone.PRIMARY,
                stringResource(Res.string.editor_city_locate),
                summary = null,
                onClick = { if (!query.locating) runner.run("editor.city.locate", query::locate) },
                trailing = { if (query.locating) CircularProgressIndicator(Modifier.padding(end = 4.dp).size(20.dp), strokeWidth = 2.dp) },
            )
        }
    }
}

@Composable
private fun CityAnswer(results: CityResults, picked: WeatherPlace?, onPick: (WeatherPlace?) -> Unit) {
    when (results) {
        CityResults.Idle -> picked?.let { Places(listOf(it), picked, onPick) }
        is CityResults.Found -> Places(results.places, picked, onPick)
        is CityResults.Missing -> CityMessage(stringResource(Res.string.editor_city_none, results.name))
        CityResults.Offline -> CityMessage(stringResource(Res.string.editor_city_offline))
        CityResults.Failed -> CityMessage(stringResource(Res.string.editor_city_failed))
        CityResults.Denied -> CityMessage(stringResource(Res.string.editor_city_denied))
        CityResults.Unlocated -> CityMessage(stringResource(Res.string.editor_city_unlocated))
    }
}

@Composable
private fun Places(places: List<WeatherPlace>, picked: WeatherPlace?, onPick: (WeatherPlace?) -> Unit) {
    SettingsGroup {
        places.forEachIndexed { index, place ->
            SettingsItem(
                groupPosition(index, places.size),
                "location_on",
                IconTone.NEUTRAL,
                place.name,
                summary = place.area.ifEmpty { null },
                onClick = { onPick(place) },
                trailing = { PickedMark(place == picked) },
            )
        }
    }
}

@Composable
private fun PickedMark(picked: Boolean) {
    if (picked) Symbol("check", tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun CityMessage(text: String) {
    Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
