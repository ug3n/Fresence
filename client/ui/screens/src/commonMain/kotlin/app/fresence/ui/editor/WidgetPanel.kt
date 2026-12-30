@file:Suppress("ktlint:compose:multiple-emitters-check", "ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.DeviceKindGlyph
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.accessoryIcon
import app.fresence.card.tile.builtinSymbol
import app.fresence.card.tile.deviceKindName
import app.fresence.card.tile.kind
import app.fresence.card.tile.outline
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.showsIcon
import app.fresence.card.tile.showsLabel
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
import app.fresence.card.tile.takesShape
import app.fresence.card.tile.timeMode
import app.fresence.card.tile.usedBackground
import app.fresence.model.BATTERY_ROWS_MAX
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.computerElements
import app.fresence.model.holdsDate
import app.fresence.model.rowCount
import app.fresence.model.scene.hasLook
import app.fresence.protocol.CARD_URL_MAX_CHARS
import app.fresence.ui.editor.battery.AddAccessory
import app.fresence.ui.editor.battery.BatteryChoices
import app.fresence.ui.editor.city.CityChoice
import app.fresence.ui.editor.city.CityField
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.OwnTilePanel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_background_url
import app.fresence.ui.resources.editor_battery_keeps_one
import app.fresence.ui.resources.editor_battery_no_room
import app.fresence.ui.resources.editor_chess_user
import app.fresence.ui.resources.editor_link_too_long
import app.fresence.ui.resources.editor_plain_look
import app.fresence.ui.resources.editor_time_mode
import app.fresence.ui.resources.editor_url
import app.fresence.ui.resources.problem_chess_user
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FieldShape
import app.fresence.uikit.LocalZone
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.time.shortSpanText
import fresence.content.v1.Background
import fresence.content.v1.BatteryTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.OnMissing
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.Command
import fresence.media.v1.Kind
import kotlinx.datetime.LocalDate
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

private val PanelGap = 8.dp
internal val ShapeGlyph = 18.dp
internal val ShapeGlyphEdge = 2.dp
private val RoundedGlyphCorner = 5.dp

class PanelContent(
    val shape: ValueShape? = null,
    val battery: BatteryChoices = BatteryChoices(),
    val computerUnavailable: Set<String> = emptySet(),
    val command: Command? = null,
    val supportsCommands: Boolean = false,
    val backdropMissing: Boolean = false,
    val examples: List<ValueExample> = emptyList(),
    val chessUser: String? = null,
    private val flights: FlightLookup? = null,
    val problems: Set<Problem> = emptySet(),
    val refusal: app.fresence.model.ClientError? = null,
    val preview: (Widget) -> WidgetView = { WidgetView(it, WidgetState.Unknown, null) },
    val room: Dp? = null,
    val cardCell: Dp? = null,
    val own: EditorTiles? = null,
    private val city: CityChoice? = null,
) {
    fun flightFields(widget: Widget) = widget.flight?.let { flight -> flights?.let { flight to it } }

    fun cityFor(widget: Widget) = city.takeIf { widget.kind == WidgetKind.WEATHER || widget.kind == WidgetKind.AIR }
}

class PanelActions(
    val onChange: (Widget) -> Unit,
    val onBatteryToggle: (ByteString) -> Unit = {},
    val onAccessoryToggle: (ElementRef) -> Unit = {},
    val onComputerToggle: (String) -> Unit = {},
    val onCommandChange: (Command) -> Unit = {},
    val onChessUserChange: ((String) -> Unit)? = null,
    val onExample: (name: String, example: Command) -> Unit = { _, _ -> },
    val onCityChange: (WeatherPlace?) -> Unit = {},
)

/** The panel as an item of the sheet list, so a swap composes only what the sheet shows. */
fun LazyListScope.widgetPanel(widget: Widget, content: PanelContent, actions: PanelActions, tile: Any) {
    if (widget.kind == WidgetKind.UNKNOWN) return
    item(PANEL_FIELDS_KEY) {
        key(tile) {
            PanelFields(widget, content, actions, tile, Modifier.padding(top = HeadTop))
        }
    }
}

private const val PANEL_FIELDS_KEY = "panel-fields"

private val HeadTop = 4.dp

@Composable
private fun PanelFields(widget: Widget, content: PanelContent, actions: PanelActions, tile: Any, modifier: Modifier = Modifier) {
    val refusal = content.refusal?.let { saveRefusalText(it) }
    val command = content.command
    val onChange = actions.onChange
    val onCommandChange = actions.onCommandChange
    val onChessUserChange = actions.onChessUserChange
    var typedBackgroundUrl by remember(tile) { mutableStateOf(widget.background?.url) }
    LaunchedEffect(widget.background) {
        widget.background?.takeIf { it.kind == BackgroundKind.URL }?.let { typedBackgroundUrl = it.url }
    }
    val onIcon: (String?) -> Unit = { onChange(widget.copy(icon = it.orEmpty())) }
    val mergedCommand = content.supportsCommands && command != null
    val shapes = PanelShapes.filter(widget::offers)
    val showsShape = widget.takesShape && shapes.size > 1
    val onShape: (TileShape) -> Unit = {
        onChange(widget.copy(shape = it.takeUnless { s -> s == TileShape.TILE_SHAPE_ROUNDED } ?: TileShape.TILE_SHAPE_UNSPECIFIED))
    }
    val onMissing = widget.on_missing.takeUnless { it == OnMissing.ON_MISSING_UNSPECIFIED } ?: OnMissing.ON_MISSING_HIDE
    val onMissingChange: (OnMissing) -> Unit = {
        onChange(widget.copy(on_missing = it.takeUnless { m -> m == OnMissing.ON_MISSING_HIDE } ?: OnMissing.ON_MISSING_UNSPECIFIED))
    }
    val showsMissing = widget.kind != WidgetKind.SEASON && !widget.ownsDate
    val opened = remember(tile) { widget }
    val valueShape = content.shape ?: builtinShape(widget.source)
    val faces = widget.faces(opened, valueShape, typedBackgroundUrl).takeIf { it.size > 1 }
    val strip: (@Composable (Modifier) -> Unit)? = faces?.let {
        { place ->
            if (content.room == null) {
                WrappedTileStrip(it, content.cardCell, content.preview, onChange, place)
            } else {
                TileStrip(it, it.minOf { face -> face.widget.faces(opened, valueShape, null).size }, content.preview, onChange, place)
            }
        }
    }
    val flightTile = widget.flight
    val dated: Pair<LocalDate?, (LocalDate) -> Unit>? = flightTile?.toEntry()?.let { e ->
        e.localDate to { d: LocalDate -> onChange(widget.copy(flight = flightTile.withEntry(e.withDate(d)))) }
    }
    StripOverFields(content.room?.let { it - HeadTop - PanelGap }, strip, modifier.padding(bottom = PanelGap)) {
        Column(Modifier.padding(horizontal = 16.dp).trimTop(PanelGap)) {
            val lone = widget.takeIf { content.room == null && faces == null && content.preview(it).state != WidgetState.Absent }
            Disclosed(lone, gap = PanelGap) { LoneCopy(it, content.preview) }
            Disclosed(widget.usedBackground?.takeIf { it.kind == BackgroundKind.URL }, gap = PanelGap) { background ->
                UrlField(background.url, Res.string.editor_background_url, Problem.BACKGROUND_URL.takeIf { it in content.problems }, refusal) {
                    onChange(widget.copy(background = background.copy(url = it.orEmpty())))
                }
            }
            if (showsShape || dated != null) {
                Box(Modifier.padding(top = PanelGap)) { ShapeAndDateTiles(widget, shapes.takeIf { showsShape }, onShape, dated?.first, dated?.second) }
            }
            if (widget.kind == WidgetKind.SEASON && (faces == null || content.room != null)) NothingToSet(widget.kind, Modifier.padding(top = PanelGap))
            val batteryRow = widget.battery?.takeIf { !content.battery.isEmpty }?.let { it to content }
            Disclosed(batteryRow, gap = PanelGap) { (battery, itsContent) ->
                BatteryChoice(battery, itsContent, actions)
            }
            Disclosed(widget.computer, gap = PanelGap) { computer ->
                val shown = computerElements.filter { it in computer.elements }.toSet()
                val locked = content.computerUnavailable
                SegmentedChoice(
                    computerElements,
                    computerElements.first(),
                    { sourceName(it) },
                    itemModifier = { if (it in locked && it !in shown) Modifier.alpha(0.38f) else Modifier },
                    multi = shown,
                ) { if (it !in locked) actions.onComputerToggle(it) }
            }
            ProgramFields(widget, content.own, onChange)
            Disclosed(widget.image, gap = PanelGap) { image ->
                UrlField(image.url, Res.string.editor_url, Problem.IMAGE_URL.takeIf { it in content.problems }, refusal) {
                    onChange(widget.copy(image = image.copy(url = it.orEmpty())))
                }
            }
            if (Problem.VALUE_SOURCE in content.problems) Text(stringResource(Problem.VALUE_SOURCE.label), color = MaterialTheme.colorScheme.error)
            Disclosed(onChessUserChange.takeIf { widget.kind == WidgetKind.CHESS }, gap = PanelGap) { ChessUserField(content.chessUser, refusal, it) }
            Disclosed(content.cityFor(widget), gap = PanelGap) { CityField(it, refusal, actions.onCityChange) }
            Disclosed(content.flightFields(widget), gap = PanelGap) { (flight, lookup) ->
                FlightBoxes(flight, lookup) { onChange(widget.copy(flight = it)) }
            }
            val zone = LocalZone.current
            Disclosed(widget.measure?.pickedMoment(zone), gap = PanelGap) { moment ->
                DateAndTime(moment) { picked -> onChange(widget.copy(measure = widget.measure?.at(picked, zone))) }
            }
            Disclosed(widget.text, gap = PanelGap) { text ->
                TextAndLabel(
                    text.text,
                    text.subtext,
                    widget.icon.ifEmpty { null },
                    { onChange(widget.copy(text = text.copy(text = it))) },
                    { onChange(widget.copy(text = text.copy(subtext = it))) },
                    onIcon,
                )
            }
            Disclosed(command?.takeIf { mergedCommand || content.examples.isNotEmpty() }, gap = PanelGap) { shown ->
                if (mergedCommand) {
                    CommandBox(
                        shown,
                        widget.label,
                        widget.icon.ifEmpty { null },
                        content.examples,
                        onCommandChange,
                        { onChange(widget.copy(label = it)) },
                        onIcon.takeIf { widget.picksIcon },
                        actions.onExample,
                    )
                } else {
                    Examples(shown, content.examples, actions.onExample)
                }
            }
            val hasLabel = command != null || widget.editsLabel
            val iconInLabel = widget.picksIcon && hasLabel
            Disclosed(Unit.takeIf { hasLabel && !mergedCommand && widget.kind != WidgetKind.BATTERY }, gap = PanelGap) {
                LabelBox(widget.label, widget.icon.ifEmpty { null }, { label -> onChange(widget.copy(label = label)) }, onIcon.takeIf { iconInLabel })
            }
            Disclosed(Unit.takeIf { widget.picksIcon && !iconInLabel && widget.text == null }, gap = PanelGap) {
                IconPicker(widget.icon.ifEmpty { null }) { onChange(widget.copy(icon = it.orEmpty())) }
            }
            Disclosed(
                Unit.takeIf {
                    content.shape == ValueShape.TIME && !widget.ownsDate && widget.shownForm != Form.FORM_TEXT
                },
                gap = PanelGap,
            ) { TimeModeField(widget, onChange) }
            Disclosed(onMissing.takeIf { showsMissing }, gap = PanelGap) { MissingRow(it, onMissingChange) }
        }
    }
}

// Every field of the column brings its own top gap, so the first one's gap is cut and the head above keeps the section spacing.
private fun Modifier.trimTop(trim: Dp): Modifier = layout { measurable, constraints ->
    val cut = trim.roundToPx()
    val placeable = measurable.measure(constraints)
    val height = (placeable.height - cut).coerceAtLeast(0)
    layout(placeable.width, height) { placeable.place(0, -cut) }
}.clipToBounds()

private class BatteryOption(
    val name: String,
    val kind: Any,
    val on: Boolean,
    val gone: Boolean,
    val unavailable: Boolean,
    val lastSeen: Instant?,
    val glyph: @Composable () -> Unit,
    val toggle: () -> Unit,
)

@Composable
private fun BatteryChoices.options(battery: BatteryTile, actions: PanelActions): List<BatteryOption> = devices.map { device ->
    val id = device.device_id
    BatteryOption(
        name = device.name.ifBlank { deviceKindName(device.kind) },
        kind = device.kind,
        on = id in battery.devices,
        gone = id in gone,
        unavailable = id in unavailable,
        lastSeen = lastSeen[id],
        glyph = { DeviceKindGlyph(device.kind) },
        toggle = { actions.onBatteryToggle(id) },
    )
} + accessories.map { accessory ->
    BatteryOption(
        name = accessory.name.ifBlank { deviceKindName(DeviceKind.DEVICE_KIND_UNSPECIFIED) },
        kind = accessory.kind,
        on = accessory.ref in battery.accessories,
        gone = accessory.gone,
        unavailable = accessory.unavailable,
        lastSeen = accessory.lastSeen,
        glyph = { Symbol(accessoryIcon(accessory.kind)) },
        toggle = { actions.onAccessoryToggle(accessory.ref) },
    )
}

private fun BatteryChoices.lacksRoom(options: List<BatteryOption>, full: Boolean): Boolean =
    adder?.hasRoom == false || !full && options.any { !it.on && it.unavailable }

@Composable
private fun BatteryOptionLabel(option: BatteryOption, bare: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        option.glyph()
        if (!bare) {
            val seen = option.lastSeen?.let { at ->
                shortSpanText(derivedAtMinute(at) { now -> now - at }).replace(" ", "")
            }
            Text(option.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            seen?.let { Text("· $it", maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun ProgramFields(widget: Widget, own: EditorTiles?, onChange: (Widget) -> Unit) {
    own?.let { Box(Modifier.padding(top = PanelGap)) { OwnTilePanel(it, widget) } }
    Disclosed(Unit.takeIf { widget.hasLook }, gap = PanelGap) {
        FilledTonalButton(onClick = { onChange(widget.copy(drawn = null)) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.editor_plain_look))
        }
    }
}

@Composable
private fun BatteryChoice(battery: BatteryTile, content: PanelContent, actions: PanelActions) {
    val options = content.battery.options(battery, actions)
    val shown = options.filter { it.on }.toSet()
    val live = shown.count { !it.gone }
    val full = battery.rowCount >= BATTERY_ROWS_MAX
    fun enabled(option: BatteryOption): Boolean = !option.unavailable && when {
        !option.on -> !full
        option.gone -> battery.rowCount > 1
        else -> live > 1
    }
    val bare = options.distinctBy { it.kind }.size == options.size && options.none { it.lastSeen != null }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (options.isNotEmpty()) {
            SegmentedChoice(
                options,
                options.first(),
                { it.name },
                multi = shown,
                item = { BatteryOptionLabel(it, bare) },
                isEnabled = { enabled(it) },
            ) { it.toggle() }
        }
        content.battery.adder?.let { AddAccessory(it, actions.onAccessoryToggle) }
        val reasons = listOfNotNull(
            Res.string.editor_battery_keeps_one.takeIf { shown.any { !enabled(it) && !it.unavailable } },
            Res.string.editor_battery_no_room.takeIf { content.battery.lacksRoom(options, full) },
        )
        reasons.forEach {
            Text(
                stringResource(it),
                Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UrlField(url: String?, label: StringResource, problem: Problem? = null, refusal: String? = null, onChange: (String?) -> Unit) {
    var tooLong by remember { mutableStateOf(false) }
    OutlinedTextField(
        shape = FieldShape,
        value = url.orEmpty(),
        onValueChange = {
            val link = it.trim()
            tooLong = link.length > CARD_URL_MAX_CHARS
            if (!tooLong) onChange(link.ifEmpty { null })
        },
        label = { Text(stringResource(label)) },
        isError = tooLong || problem != null || refusal != null,
        supportingText = when {
            tooLong -> ({ Text(pluralStringResource(Res.plurals.editor_link_too_long, CARD_URL_MAX_CHARS, CARD_URL_MAX_CHARS)) })
            refusal != null -> ({ Text(refusal) })
            else -> problem?.let { p -> { Text(stringResource(p.label)) } }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = leaveOnDone(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun TimeModeField(widget: Widget, onChange: (Widget) -> Unit) {
    val measure = widget.measure ?: return
    Field(stringResource(Res.string.editor_time_mode)) {
        SegmentedChoice(
            PanelTimeModes,
            widget.timeMode.takeUnless {
                it == TimeMode.TIME_MODE_UNSPECIFIED
            } ?: TimeMode.TIME_MODE_AUTO,
            { stringResource(it.label) },
        ) {
            val mode = it.takeUnless { m -> m == TimeMode.TIME_MODE_AUTO } ?: TimeMode.TIME_MODE_UNSPECIFIED
            onChange(widget.copy(measure = measure.copy(time_mode = mode)))
        }
    }
}

private val PanelShapes = listOf(
    TileShape.TILE_SHAPE_ROUNDED,
    TileShape.TILE_SHAPE_CIRCLE,
    TileShape.TILE_SHAPE_COOKIE,
    TileShape.TILE_SHAPE_CLOVER,
    TileShape.TILE_SHAPE_HEART,
)
private val PanelTimeModes = listOf(TimeMode.TIME_MODE_UNTIL, TimeMode.TIME_MODE_SINCE, TimeMode.TIME_MODE_AUTO)

private val Widget.editsLabel: Boolean get() = showsLabel || kind == WidgetKind.BATTERY

internal val Widget.picksIcon: Boolean get() = (showsIcon || kind == WidgetKind.TEXT) && source?.let(::builtinSymbol) == null

enum class BackgroundKind { MUSIC, GAME, PHOTO, CLIP, URL }

internal val Background.kind: BackgroundKind?
    get() = when {
        element?.element == MEDIA_ELEMENT -> BackgroundKind.MUSIC
        element?.element == GAME_ELEMENT -> BackgroundKind.GAME
        live == Kind.KIND_PHOTO -> BackgroundKind.PHOTO
        live == Kind.KIND_CLIP -> BackgroundKind.CLIP
        url != null -> BackgroundKind.URL
        else -> null
    }

internal val Widget.panelBackdropMissing: Boolean
    get() = showsSampleBackdrop

internal val Widget.backgroundKinds: List<BackgroundKind>
    get() = if (kind.showsSeries) listOf(BackgroundKind.URL) else BackgroundKind.entries

internal fun BackgroundKind.background(current: Background?, typedUrl: String?): Background {
    val source = when (this) {
        BackgroundKind.MUSIC -> MEDIA_ELEMENT
        BackgroundKind.GAME -> GAME_ELEMENT
        else -> null
    }
    return (current ?: Background()).copy(
        element = source?.let { (current?.element ?: ElementRef()).copy(element = it) },
        live = when (this) {
            BackgroundKind.PHOTO -> Kind.KIND_PHOTO
            BackgroundKind.CLIP -> Kind.KIND_CLIP
            else -> null
        },
        url = typedUrl.orEmpty().takeIf { this == BackgroundKind.URL },
    )
}

@Composable
private fun Field(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
internal fun ShapePicker(selected: TileShape, shapes: List<TileShape>, onSelect: (TileShape) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        shapes.forEachIndexed { i, shape ->
            val name = stringResource(shape.label)
            ToggleButton(
                checked = shape == selected,
                onCheckedChange = { onSelect(shape) },
                modifier = Modifier.weight(1f).semantics {
                    role = Role.RadioButton
                    this.selected = shape == selected
                    contentDescription = name
                },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    shapes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.tonalToggleButtonColors(),
            ) {
                Box(Modifier.size(ShapeGlyph).border(ShapeGlyphEdge, LocalContentColor.current, shape.glyph()))
            }
        }
    }
}

internal fun TileShape.glyph(): Shape = when (this) {
    TileShape.TILE_SHAPE_CIRCLE -> CircleShape
    TileShape.TILE_SHAPE_ROUNDED -> RoundedCornerShape(RoundedGlyphCorner)
    else -> outline()
}

@Composable
private fun ChessUserField(user: String?, refusal: String?, onChange: (String) -> Unit) {
    val invalid = user?.let(::isChessUser) == false
    OutlinedTextField(
        shape = FieldShape,
        value = user.orEmpty(),
        onValueChange = onChange,
        label = { Text(stringResource(Res.string.editor_chess_user)) },
        isError = invalid || refusal != null,
        supportingText = if (refusal != null) {
            ({ Text(refusal) })
        } else if (invalid) {
            ({ Text(stringResource(Res.string.problem_chess_user)) })
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = leaveOnDone(),
        modifier = Modifier.fillMaxWidth(),
    )
}

private val Widget.ownsDate: Boolean get() = measure?.holdsDate == true
