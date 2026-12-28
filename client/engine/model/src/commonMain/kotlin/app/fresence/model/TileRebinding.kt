package app.fresence.model

import app.fresence.model.scene.TILE_PREFIX
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import okio.ByteString

/** The readings each device has of its own; a tile that shows one is drawn by the device it was placed on. */
private val PER_DEVICE = setOf("battery", "cpu", "memory", "disk", "uptime", "app", "media", "game", "dnd", "time_zone")

private val HANDHELD = setOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET)

enum class TileReads { ANY, PER_DEVICE, SHELL }

fun tileReads(shell: String?, app: List<String>): TileReads = when {
    shell != null -> TileReads.SHELL
    app.any { it in PER_DEVICE } -> TileReads.PER_DEVICE
    else -> TileReads.ANY
}

/** A version of `tile` that reads another kind of thing than the one before it, written by `writer`. */
class TileRebinding(
    private val tile: String,
    private val program: TileProgram,
    private val reads: TileReads,
    private val writer: ByteString,
    private val placement: ByteString?,
) {
    /** `layout` with the tile's widgets on devices that can draw it; as it is while `account` runs another program. */
    fun on(account: AccountContent, layout: Layout): Layout = if (account.tiles[tile].isNewVersion()) moved(layout, tile, account) else layout

    fun onEveryCard(account: AccountContent): AccountContent = account.copy(
        main_card = account.main_card?.let { card -> card.copy(layout = card.layout?.let { on(account, it) }) },
        room_cards = account.room_cards.mapValues { (_, card) -> card.copy(layout = card.layout?.let { on(account, it) }) },
        saved_cards = account.saved_cards.mapValues { (_, card) -> onSaved(account, card) },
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
            val ref = scene?.ref?.takeIf { it.element == TILE_PREFIX + id } ?: return this
            return copy(scene = scene.copy(ref = ref.copy(device = device(ref.device, account))))
        }
        return layout.copy(row = layout.row.map { it.moved() }, detail = layout.detail.map { it.moved() })
    }

    private fun device(bound: ByteString, account: AccountContent): ByteString {
        val held = account.devices.firstOrNull { it.device_id == bound }
        return when (reads) {
            TileReads.ANY -> ByteString.EMPTY
            TileReads.PER_DEVICE -> if (held != null) bound else writer
            TileReads.SHELL -> if (held != null && held.kind !in HANDHELD) bound else placement ?: bound
        }
    }
}
