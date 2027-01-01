package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.cols
import app.fresence.card.tile.deviceKindName
import app.fresence.card.tile.rows
import app.fresence.card.tile.sourceName
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.DeviceInput
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSettingField
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTrouble
import app.fresence.model.scene.ownTileRef
import app.fresence.model.tiles.JournalSetup
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.factory_allow_line
import app.fresence.ui.resources.factory_trouble_approval
import app.fresence.ui.resources.factory_trouble_data
import app.fresence.ui.resources.factory_trouble_drawing
import app.fresence.ui.resources.factory_trouble_failed
import app.fresence.ui.resources.factory_trouble_hosts
import app.fresence.ui.resources.factory_trouble_reading
import app.fresence.ui.resources.factory_trouble_reading_from
import app.fresence.ui.resources.factory_trouble_reading_update
import app.fresence.ui.resources.factory_trouble_unallowed
import app.fresence.ui.resources.tile_day_starts
import app.fresence.ui.resources.tile_host_gets
import app.fresence.ui.resources.tile_host_gets_nothing
import app.fresence.ui.resources.tile_journal
import app.fresence.ui.resources.tile_review_line
import app.fresence.ui.resources.tile_tap_adds
import app.fresence.ui.resources.tile_tap_adds_unset
import app.fresence.ui.resources.tile_versions
import app.fresence.uikit.Disclosed
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.AllowedHost
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Scene
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

private val SAME_SCENE_WITHIN = 1.seconds
private const val TAP_ADDS = "tap_adds"
private const val DAY_STARTS = "day_starts"

@Composable
private fun EditorTiles.madeTile(widget: Widget): CustomTile? {
    val id = widget.ownTileRef?.element?.removePrefix(TILE_PREFIX) ?: return null
    val view by card.tiles.view.collectAsStateWithLifecycle()
    return view.tiles.firstOrNull { it.id == id }
}

@Composable
internal fun EditorTiles.madeName(widget: Widget): String? = madeTile(widget)?.name?.ifEmpty { null }

/**
 * The panel of a placed tile the user made: its settings, the devices it reads, its knobs and tones, then its versions.
 */
@Composable
internal fun OwnTilePanel(
    own: EditorTiles,
    widget: Widget,
    pickerOf: @Composable (TileSettingField, FieldValue?, (FieldValue) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    devicesOf: @Composable (DeviceInput, List<ElementRef>?, (List<ElementRef>) -> Unit) -> Unit,
) {
    val tiles = own.card.tiles
    val tile = own.madeTile(widget) ?: return
    val size = TileSize(widget.cols, widget.rows)
    val setup = own.card.aheadOf(tile.id)?.look?.setup ?: tile.setup ?: TileSetup()
    val look = TileLook(tile.id, version = null, size = size, state = null, setup = setup)
    val looks = remember(tile.id) { MutableStateFlow(look) }
    SideEffect { looks.value = look }
    val preview by remember(looks) { tiles.tilePreview(looks).onEach { own.card.shownPreviews[tile.id] = it } }
        .collectAsStateWithLifecycle<TilePreview?>(own.card.shownPreviews[tile.id])
    val tones by remember(looks) { tiles.toneScenes(looks) }.collectAsStateWithLifecycle(emptyMap())
    DisposableEffect(widget.id) { onDispose { own.card.flush() } }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        val hosts = (tile.trouble as? TileTrouble.AwaitsHosts)?.hosts
        if (hosts == null) TileTroubleLine(own, tile)
        val said = preview ?: return@Column
        key(tile.id) {
            Column {
                TileSourceBanner(said.sources, Modifier.padding(bottom = 8.dp))
                Disclosed(hosts) { shown ->
                    HostsToAllow(shown, said.settings, { own.card.allowHosts(tile.id, shown) }, Modifier.padding(bottom = 8.dp))
                }
                if (said.settings.isNotEmpty()) {
                    TileSettingFields(said.settings, { name, value -> own.card.setSetting(tile.id, name, value) }, picker = pickerOf)
                }
            }
        }
        said.inputs.forEach { input ->
            devicesOf(input, setup.devices[input.id]) { own.card.tune(look.copy(setup = setup.copy(devices = setup.devices + (input.id to it)))) }
        }
        KnobList(
            said.knobs.map { it.showing(setup.knobs[it.id]) },
            said.moves,
            setup.living,
            onKnob = { knob, value -> own.card.tune(look.copy(setup = setup.copy(knobs = setup.knobs + (knob to value)))) },
            onMotion = { own.card.tune(look.copy(setup = setup.copy(living = it))) },
        )
        if (said.toned) TonePanel(setup.tone, tones, { own.card.tune(look.copy(setup = setup.copy(tone = it))) })
        Column {
            key(tile.id) { TileSourceLine(said.sources) }
            PanelRows(own, tile, widget.id, pickerOf)
        }
    }
}

@Composable
internal fun OwnTileRemoval(own: EditorTiles, widget: Widget, modifier: Modifier = Modifier) {
    val tile = own.madeTile(widget) ?: return
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        { own.card.askToRemove(tile.id, tile.name) },
        modifier.fillMaxWidth().padding(16.dp).height(48.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.surfaceContainerHigh, contentColor = colors.error),
    ) {
        Text(stringResource(Res.string.action_remove))
    }
}

@Composable
private fun HostsToAllow(hosts: List<AllowedHost>, settings: List<TileSettingField>, onAllow: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val labels = settings.associate { it.name to it.label }
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(colors.surfaceContainerHigh).padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(Res.string.factory_trouble_hosts), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        hosts.forEach { asked ->
            val gets = asked.settings.joinToString { name -> labels[name].orEmpty().ifEmpty { name } }
            Column {
                Text(asked.host, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (gets.isEmpty()) stringResource(Res.string.tile_host_gets_nothing) else stringResource(Res.string.tile_host_gets, gets),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        FilledTonalButton(onAllow, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(Res.string.factory_allow_line)) }
    }
}

@Composable
internal fun TileTroubleLine(own: EditorTiles, tile: CustomTile, modifier: Modifier = Modifier) {
    val trouble = tile.trouble ?: return
    Column(modifier) {
        Text(troubleText(own, trouble), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (trouble !is TileTrouble.AwaitsApproval || own.field == null) return@Column
        TextButton({ own.card.reviewLines(tile.id, trouble.lines) }) {
            Text(stringResource(Res.string.tile_review_line))
        }
    }
}

@Composable
private fun PanelRows(
    own: EditorTiles,
    tile: CustomTile,
    widget: String,
    pickerOf: @Composable (TileSettingField, FieldValue?, (FieldValue) -> Unit) -> Unit,
) {
    val open = own.openJournal
    val spec by remember(tile.id) { own.card.journal.spec(tile.id) }.collectAsStateWithLifecycle(null)
    val journal = open?.takeIf { spec != null }
    val field = own.field?.takeIf { tile.versions.size > 1 }
    val setup = spec?.setup
    if (setup == null && journal == null && field == null) return
    Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
        setup?.let { key(tile.id) { JournalSetupRows(own.card, tile.id, it, spec?.unit.orEmpty(), pickerOf) } }
        journal?.let { PanelRow("list_alt", stringResource(Res.string.tile_journal)) { it(tile.id) } }
        field?.let { PanelRow("history", stringResource(Res.string.tile_versions), tile.versions.size.toString()) { it.versionsOf = widget } }
    }
}

@Composable
private fun JournalSetupRows(
    card: CardTiles,
    tile: String,
    setup: JournalSetup,
    unit: String,
    pickerOf: @Composable (TileSettingField, FieldValue?, (FieldValue) -> Unit) -> Unit,
) {
    val amount = tapAddsField(setup, stringResource(Res.string.tile_tap_adds), stringResource(Res.string.tile_tap_adds_unset), unit)
    val start = TileSettingField(DAY_STARTS, "time", stringResource(Res.string.tile_day_starts), FieldValue(time = setup.dayStarts))
    TileSettingFields(
        listOf(amount, start),
        { name, value ->
            if (name == TAP_ADDS) {
                card.setTapAdds(tile, value?.number)
            } else {
                value?.time?.let { card.setDayStart(tile, it) }
            }
        },
        picker = pickerOf,
    )
}

internal fun tapAddsField(setup: JournalSetup, label: String, unset: String, unit: String): TileSettingField {
    val own = setup.own?.let(::numberText)
    return TileSettingField(
        TAP_ADDS,
        "number",
        label,
        setup.tapAdds?.let { FieldValue(number = it) },
        hint = own ?: unset,
        unit = if (own == null && setup.tapAdds == null) "" else unit,
        min = setup.min,
        max = setup.max,
    )
}

@Composable
private fun PanelRow(icon: String, label: String, count: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainerHigh)
            .pressable(onClick = onClick)
            .padding(16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Symbol(icon, size = 24.dp)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        count?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant) }
        Symbol("chevron_right", size = 24.dp)
    }
}

private fun TileKnob.showing(set: KnobValue?): TileKnob = when (this) {
    is TileKnob.Slider -> (set as? KnobValue.Amount)?.let { copy(value = it.value) } ?: this
    is TileKnob.Choice -> (set as? KnobValue.Word)?.let { copy(value = it.value) } ?: this
    is TileKnob.Switch -> (set as? KnobValue.Flag)?.let { copy(value = it.value) } ?: this
}

/** Own tiles drawn by the editor: `newer` than the card in every place, `missing` only in the sizes the card has no drawing of. */
internal data class TileStandIns(val newer: List<MadeTile> = emptyList(), val missing: List<MadeTile> = emptyList())

/**
 * The tiles just placed or being tuned are `newer` until the card draws them so; `held` is what the card has for a widget.
 * A tile another device draws is never `missing`: this device has no data for it, so the card's other size says more.
 */
@Composable
internal fun rememberTileStandIns(own: CardTiles, placed: List<Widget>, drawnHere: (Widget) -> Boolean, held: (Widget) -> Map<TileSize, Scene>): TileStandIns {
    val view by own.tiles.view.collectAsStateWithLifecycle()
    val latestPlaced by rememberUpdatedState(placed)
    val latestHeld by rememberUpdatedState(held)
    val latestDrawnHere by rememberUpdatedState(drawnHere)
    val lacking by remember {
        derivedStateOf {
            latestPlaced.filter { it.ownTile != null && latestDrawnHere(it) }
                .filter { widget -> latestHeld(widget).let { it.isNotEmpty() && widget.tileSize !in it } }
                .mapTo(mutableSetOf()) { it.ownTile }
        }
    }
    val ahead = own.ahead.map { it.look to it }
    val missing = view.tiles.filter { it.id in lacking && own.aheadOf(it.id) == null }
        .mapNotNull { tile -> tile.setup?.let { TileLook(tile.id, version = null, MadeTileSize, state = null, setup = it) to null } }
    val drawn = (ahead + missing).map { (look, ahead) ->
        key(look.tile) {
            val looks = remember { MutableStateFlow(look) }
            SideEffect { looks.value = look }
            val sketches by remember { own.tiles.tileSketches(looks) }.collectAsStateWithLifecycle(TileSketches())
            LaunchedEffect(ahead) {
                if (ahead?.written != true) return@LaunchedEffect
                val drawsIt = snapshotFlow {
                    latestPlaced.filter { it.ownTile == look.tile }
                        .mapNotNull { widget -> latestHeld(widget)[widget.tileSize]?.let { it == sketches.current[widget.tileSize]?.scene } }
                        .ifEmpty { null }?.all { it }
                }
                withTimeoutOrNull(SAME_SCENE_WITHIN) { drawsIt.first { it == true } }
                drawsIt.first { it != null }
                own.caughtUp(ahead)
            }
            val drawings = TILE_SIZES.mapNotNull { size ->
                val preview = sketches.held[size] ?: TilePreview()
                (preview.scene ?: ahead?.drawn?.get(size).takeIf { preview.problem == null })?.let { size to it }
            }
            MadeTile("", look, drawings.toMap(), art = sketches.art())
        }
    }
    return TileStandIns(drawn.take(ahead.size), drawn.drop(ahead.size))
}

internal val Widget.ownTile: String? get() = ownTileRef?.element?.takeIf { it.startsWith(TILE_PREFIX) }?.removePrefix(TILE_PREFIX)

internal val Widget.tileSize: TileSize get() = TileSize(cols, rows)

@Composable
private fun troubleText(own: EditorTiles, trouble: TileTrouble): String = when (trouble) {
    is TileTrouble.AwaitsApproval -> stringResource(if (own.field != null) Res.string.factory_trouble_unallowed else Res.string.factory_trouble_approval)

    is TileTrouble.AwaitsHosts -> stringResource(Res.string.factory_trouble_hosts)

    is TileTrouble.AwaitsReading -> when {
        trouble.toUpdate.isNotEmpty() ->
            stringResource(Res.string.factory_trouble_reading_update, sourceName(trouble.reading), trouble.toUpdate.joinToString())
        trouble.from.isEmpty() -> stringResource(Res.string.factory_trouble_reading, sourceName(trouble.reading))
        else -> stringResource(Res.string.factory_trouble_reading_from, sourceName(trouble.reading), trouble.from.joinToString())
    }

    is TileTrouble.AwaitsDrawing ->
        stringResource(Res.string.factory_trouble_drawing, trouble.drawer.name.ifBlank { deviceKindName(trouble.drawer.kind) })

    is TileTrouble.NoData -> stringResource(Res.string.factory_trouble_data, trouble.message)
    is TileTrouble.Failed -> stringResource(Res.string.factory_trouble_failed, trouble.message)
}
