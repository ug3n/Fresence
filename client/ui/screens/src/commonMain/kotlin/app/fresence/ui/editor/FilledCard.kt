package app.fresence.ui.editor

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import app.fresence.card.scene.LocalTileActs
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.rooms.CanvasesOnly
import app.fresence.ui.rooms.PersonCard
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.TileArt
import kotlinx.coroutines.CoroutineScope
import okio.ByteString
import kotlin.time.Instant

@Composable
fun FilledCard(
    name: String,
    layout: Layout,
    drawings: List<SceneDrawing>,
    now: Instant,
    scheme: ColorScheme,
    actions: CoroutineScope,
    modifier: Modifier = Modifier,
    canvases: Map<CanvasSlot, TileArt> = emptyMap(),
) {
    val person = remember(name, layout, drawings, now) { filledPerson(name, layout, drawings, now) }
    ShownCard(person, now, scheme, actions, modifier, canvases)
}

/** [person] as a room draws it, outside of the app's own window. */
@Composable
fun ShownCard(
    person: PersonUi,
    now: Instant,
    scheme: ColorScheme,
    actions: CoroutineScope,
    modifier: Modifier = Modifier,
    canvases: Map<CanvasSlot, TileArt> = emptyMap(),
) {
    val drawn = rememberUpdatedState(canvases)
    val acts = remember(drawn) { CanvasesOnly(drawn) }
    MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
        CompositionLocalProvider(
            LocalNow provides rememberUpdatedState(now),
            LocalRunner provides rememberRunner(actions),
            LocalContentColor provides scheme.onSurface,
            LocalTileActs provides acts,
        ) {
            PersonCard(person, modifier, showStickers = false, openAtStart = true)
        }
    }
}

private fun filledPerson(name: String, layout: Layout, drawings: List<SceneDrawing>, now: Instant): PersonUi {
    val scenes = drawings.observedBy(now).groupBy { it.tile }
    val samples = scenes.entries.fold(sampleElements(now)) { held, (tile, sizes) ->
        sceneElement(tile, sizes)?.let { held.withElement(it, now) } ?: held
    }
    val card = previewCard(layout, OwnReadings(), samples, now).card
    return PersonUi(
        AccountId(ByteString.EMPTY),
        me = true,
        card = card.copy(name = AccountName(name)),
        presence = MemberPresence.Online,
        live = samples.live,
    )
}

private fun List<SceneDrawing>.observedBy(now: Instant): List<SceneDrawing> = map { if (it.observed_at == null) it.copy(observed_at = now.toWire()) else it }
