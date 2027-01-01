package app.fresence.model

import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.asOwnTile
import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programRef
import app.fresence.model.scene.withProgramRef
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import okio.ByteString

/** The readings each device has of its own; a tile that shows one is drawn by one device. */
val PER_DEVICE = setOf("battery", "cpu", "memory", "disk", "uptime", "steps", "sleep", "app", "media", "game", "dnd", "time_zone")

private val HANDHELD = setOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET)
private val COMPUTERS = setOf(DeviceKind.DEVICE_KIND_LAPTOP, DeviceKind.DEVICE_KIND_DESKTOP)

/** The device kinds that have a reading; one not named here is there on every device. */
val READ_BY: Map<String, Set<DeviceKind>> = mapOf(
    "battery" to HANDHELD + DeviceKind.DEVICE_KIND_LAPTOP,
    "cpu" to COMPUTERS,
    "memory" to COMPUTERS,
    "disk" to COMPUTERS,
    "uptime" to COMPUTERS,
    "steps" to HANDHELD,
    "sleep" to HANDHELD,
    "dnd" to HANDHELD,
)

fun DeviceKind.mayRead(id: String): Boolean = this == DeviceKind.DEVICE_KIND_UNSPECIFIED || READ_BY[id]?.contains(this) != false

private fun DeviceKind.draws(shell: Boolean, app: List<String>) = !(shell && this in HANDHELD) && app.all(::mayRead)

/** `preferred` while it can draw the tile, else a device of the account that can, a phone first; null when none can. */
fun List<Device>.drawingDevice(preferred: ByteString, shell: Boolean, app: List<String>): ByteString? {
    val own = firstOrNull { it.device_id == preferred }
    if (own == null || own.kind.draws(shell, app)) return preferred
    return filter { it.kind != DeviceKind.DEVICE_KIND_UNSPECIFIED && it.kind.draws(shell, app) }.minByOrNull { it.kind.value }?.device_id
}

/** The one device that draws a tile which may take readings of the others: one that has them all, else one the others send them to. */
fun List<Device>.mixingDevice(preferred: ByteString, shell: Boolean, app: List<String>): ByteString? {
    val eachIsRead = app.all { drawingDevice(preferred, shell = false, listOf(it)) != null }
    return drawingDevice(preferred, shell, app) ?: drawingDevice(preferred, shell, emptyList()).takeIf { eachIsRead }
}

enum class TileReads { ANY, PER_DEVICE, SHELL }

fun tileReads(shell: String?, app: List<String>): TileReads = when {
    shell != null -> TileReads.SHELL
    app.any { it in PER_DEVICE } -> TileReads.PER_DEVICE
    else -> TileReads.ANY
}

/**
 * A version of `tile`, written by `writer`, that reads another kind of thing than the one before it or goes on a card as
 * another kind of widget: a program one under `programName`, or a scene one when that is null.
 */
class TileRebinding(
    private val tile: String,
    private val program: TileProgram,
    private val reads: TileReads,
    private val writer: ByteString,
    private val placement: ByteString?,
    private val app: List<String> = emptyList(),
    private val programName: String? = null,
) {
    /** `layout` with the tile's widgets on devices that can draw it; as it is while `account` runs another program. */
    fun on(account: AccountContent, layout: Layout): Layout = if (account.tiles[tile].isNewVersion()) moved(layout, tile, account) else layout

    fun onEveryCard(account: AccountContent): AccountContent = account.copy(
        main_card = account.main_card?.let { card -> card.copy(layout = card.layout?.let { on(account, it) }) },
        room_cards = account.room_cards.mapValues { (_, card) -> card.copy(layout = card.layout?.let { on(account, it) }) },
        saved_cards = account.saved_cards.mapValues { (_, card) -> onSaved(account, card) },
        open_tiles = account.open_tiles.mapValues { (_, open) ->
            open.copy(widget = open.widget?.let { on(account, Layout(off_card = listOf(it))).off_card.single() })
        },
    )

    private fun onSaved(account: AccountContent, card: SavedCard): SavedCard {
        val own = card.tiles.filter { (id, held) -> id.tileOrigin == tile.tileOrigin && held.isNewVersion() }.keys
        return own.fold(card) { saved, id ->
            saved.copy(layout = saved.layout?.let { moved(it, id, account) }, used = saved.used?.let { moved(it, id, account) })
        }
    }

    private fun TileProgram?.isNewVersion() = this != null && code == program.code && source == program.source

    private fun moved(layout: Layout, id: String, account: AccountContent): Layout {
        fun Widget.moved(): Widget {
            if (programRef?.element != TILE_PREFIX + id) return this
            val own = ownTileRef ?: return withProgramRef { if (reads == TileReads.ANY) it else it.copy(device = device(it.device, account)) }
            return asOwnTile(own.copy(device = device(own.device, account)), programName)
        }
        return layout.copy(
            row = layout.row.map { it.moved() },
            detail = layout.detail.map { it.moved() },
            off_card = layout.off_card.map { it.moved() },
        )
    }

    private fun device(bound: ByteString, account: AccountContent): ByteString {
        val held = account.devices.firstOrNull { it.device_id == bound }
        return when (reads) {
            TileReads.ANY -> ByteString.EMPTY
            TileReads.PER_DEVICE -> if (held != null && held.kind.draws(false, app)) bound else placement ?: writer
            TileReads.SHELL -> if (held != null && held.kind.draws(true, app)) bound else placement ?: bound
        }
    }
}
