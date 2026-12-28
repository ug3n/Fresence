package app.fresence.ui.editor

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.model.ClientError
import app.fresence.model.WidgetView
import app.fresence.model.computerElements
import app.fresence.model.holdsDate
import app.fresence.ui.editor.city.CityChoice
import app.fresence.ui.factory.OwnTilePanel
import app.fresence.ui.factory.RemakeCell
import app.fresence.ui.factory.remakable
import app.fresence.ui.platform.supportsCommands
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

internal val OwnExample.shape: ValueShape
    get() = when (kind) {
        ValueKind.TEXT -> ValueShape.TEXT
        ValueKind.DATE -> ValueShape.TIME
        else -> ValueShape.FILL
    }

internal fun LazyListScope.editorSheetContent(
    editing: CardEditing,
    env: EditorEnv,
    now: () -> Instant,
    zone: TimeZone,
    selection: EditorSelection,
    gallery: ShownGallery?,
    shownKind: GridKind,
    shownIndex: Int?,
    problems: List<TileProblem>,
    refusal: ClientError?,
    preview: (Widget) -> WidgetView,
    room: Dp?,
    cardCell: Dp? = null,
) {
    val platform = env.platform
    val shown = editing.shown
    if (gallery != null) {
        widgetGallery(
            desktop = platform.hasHover,
            inPane = room == null,
            layout = shown,
            shown = gallery,
            onPick = { kind, source, label, variant, at ->
                editing.offerAt(Addition(kind, source, label, open = at == null && room != null), variant, at)
            },
            onCreate = { name, icon, example, variant, at ->
                val id = valueIdFor(name, platform.builtinSources + editing.commands.map { it.id })
                val command = example.command?.command?.copy(id = id)
                val shape = example.shape
                val label = name.takeUnless { example.kind == ValueKind.DATE }.orEmpty()
                editing.offerAt(
                    Addition(
                        WidgetKind.MEASURE, id, label, open = at == null, icon = icon, command = command,
                        note = example.note(gallery.samples.note), shape = shape,
                        measure = if (example.kind == ValueKind.DATE) exampleDate(now(), zone) else null,
                    ),
                    variant,
                    at,
                )
            },
            onPickPushed = { pushed, at ->
                val entry = pushed.entry
                val addition = Addition(entry.kind, entry.source, pushed.name, open = at == null && room != null, shape = pushed.shape, device = pushed.device)
                editing.offerAt(addition, entry.variant, at)
            },
            onDeleteValue = { id -> editing.editCommands(editing.commands.filterNot { it.id == id }) },
            keys = env.keys,
        )
    } else if (shownIndex != null) {
        val shownWidgets = shown.widgets(shownKind)
        val widget = shownWidgets[shownIndex]
        val own = if (widget.battery != null) env.own() else OwnReadings()
        val gone = widget.battery?.let(own::batteryGone).orEmpty()
        val commandId = widget.source?.let(::commandOf)
        val source = commandId ?: widget.source
        val command = commandId?.let { id -> editing.commands.firstOrNull { it.id == id } }
        val shell = platform.commandShell
        val shape = if (widget.measure?.holdsDate == true) ValueShape.TIME else source?.let(editing::shapeOf)
        widgetPanel(
            widget = widget,
            tile = shownKind to widget.id,
            content = PanelContent(
                shape = shape,
                batteryDevices = own.batteryDevices + gone,
                batteryGone = gone.mapTo(mutableSetOf()) { it.device_id },
                batteryLastSeen = own.batteryLastSeen(now()),
                batteryUnavailable = own.batteryDevices.filter { shown.togglingBattery(shownKind, shownIndex, it.device_id) == null }
                    .mapTo(mutableSetOf()) { it.device_id },
                accessories = widget.battery?.let { battery ->
                    own.accessoryOptions(battery, now()) { shown.togglingAccessory(shownKind, shownIndex, it) == null }
                }.orEmpty(),
                computerUnavailable = widget.computer?.let {
                    computerElements.filterTo(mutableSetOf()) { part -> shown.togglingComputerPart(shownKind, shownIndex, part) == null }
                }.orEmpty(),
                command = command,
                supportsCommands = platform.supportsCommands,
                backdropMissing = widget.panelBackdropMissing,
                examples = if (command != null && shell != null) shell.examples() else emptyList(),
                chessUser = editing.chessUser.ifEmpty { null },
                flights = env.lookups?.flights,
                city = env.lookups?.let { CityChoice(editing.weatherPlace, it.places, platform.cityLocator, platform.hasHover) },
                problems = problems.concerning(shownKind, shownIndex, widget.id),
                refusal = refusal,
                preview = preview,
                room = room,
                cardCell = cardCell,
                own = env.tiles?.takeIf { widget.scene != null }?.let { own -> { OwnTilePanel(own, widget) } },
                remake = env.tiles?.takeIf { widget.remakable }?.let { own -> { size -> RemakeCell(widget, own, size) } },
            ),
            actions = PanelActions(
                onChange = { w -> editing.onEdit(EditorEdit.TileChange(shownKind, widget.id, w)) },
                onBatteryToggle = { device ->
                    shown.togglingBattery(shownKind, shownIndex, device)?.let { editing.edit(it) }
                },
                onAccessoryToggle = { accessory ->
                    shown.togglingAccessory(shownKind, shownIndex, accessory)?.let { editing.edit(it) }
                },
                onComputerToggle = { part ->
                    shown.togglingComputerPart(shownKind, shownIndex, part)?.let { editing.edit(it) }
                },
                onCommandChange = { next -> editing.onEdit(EditorEdit.CommandChange(next)) },
                onChessUserChange = { text: String -> editing.onEdit(EditorEdit.ChessUser(text.trim())) },
                onCityChange = { editing.onEdit(EditorEdit.City(it)) },
                onExample = { name, example ->
                    if (command != null) {
                        editing.onEdit(EditorEdit.TileChange(shownKind, widget.id, widget.copy(label = name)))
                        editing.onEdit(EditorEdit.CommandChange(example.copy(id = command.id, label = command.label)))
                    }
                },
            ),
        )
    }
}
