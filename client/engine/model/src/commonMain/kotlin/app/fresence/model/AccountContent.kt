package app.fresence.model

import app.fresence.protocol.TILE_CODE_MAX_BYTES
import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_DRAFTS_MAX
import app.fresence.protocol.TILE_NAME_MAX_CHARS
import app.fresence.protocol.TILE_NOTE_MAX_CHARS
import app.fresence.protocol.TILE_PROGRAMS_MAX
import app.fresence.protocol.TILE_PROGRAM_MAX_BYTES
import app.fresence.protocol.TILE_SOURCE_MAX_BYTES
import app.fresence.protocol.TILE_STATE_MAX_BYTES
import app.fresence.protocol.TILE_WISHES_MAX
import app.fresence.protocol.TILE_WISH_MAX_CHARS
import com.squareup.wire.Instant
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.CustomTile
import fresence.content.v1.Device
import fresence.content.v1.HideSettings
import fresence.content.v1.Incognito
import fresence.content.v1.IntegrationKey
import fresence.content.v1.OpenTile
import fresence.content.v1.Pack
import fresence.content.v1.PersonSettings
import fresence.content.v1.PrivateContent
import fresence.content.v1.SavedCard
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileDraft
import fresence.content.v1.TileGrants
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileState
import fresence.content.v1.TileVersion
import fresence.content.v1.TileWish
import fresence.content.v1.TileZone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import fresence.content.v1.AccountContent as ContentBlob

// What the UI and the core edit: the "content" and "private" account data blobs as one value. Fields keep the names
// they have in the two messages; the unknown fields of each half are kept so another version's fields survive a save.
data class AccountContent(
    val avatars: Map<ByteString, ByteString> = emptyMap(),
    val main_card: Card? = null,
    val room_cards: Map<String, Card> = emptyMap(),
    val packs: List<Pack> = emptyList(),
    val packs_hidden: List<String> = emptyList(),
    val devices: List<Device> = emptyList(),
    val incognito: Incognito? = null,
    val room_incognito: Map<String, Incognito> = emptyMap(),
    val open_tiles: Map<String, OpenTile> = emptyMap(),
    val settings: PersonSettings? = null,
    val hide: HideSettings? = null,
    val slot_secret: ByteString = ByteString.EMPTY,
    val name_secret: ByteString = ByteString.EMPTY,
    val contentUnknownFields: ByteString = ByteString.EMPTY,
    val feedback_devices: Map<String, String> = emptyMap(),
    val feedback_seen: Map<String, Instant> = emptyMap(),
    val keys: List<IntegrationKey> = emptyList(),
    val tiles: Map<String, TileProgram> = emptyMap(),
    val tile_states: Map<String, TileState> = emptyMap(),
    val tile_drafts: Map<String, TileDraft> = emptyMap(),
    val tile_wishes: Map<String, TileWish> = emptyMap(),
    val tile_agent: TileAgentLink? = null,
    val saved_cards: Map<String, SavedCard> = emptyMap(),
    val sends_readings: Map<String, Boolean> = emptyMap(),
    val custom_tiles: Map<String, CustomTile> = emptyMap(),
    val tile_versions: Map<String, TileVersion> = emptyMap(),
    val tile_zone: TileZone? = null,
    val tile_setups: Map<String, TileSetup> = emptyMap(),
    val tile_grants: Map<String, TileGrants> = emptyMap(),
    val privateUnknownFields: ByteString = ByteString.EMPTY,
    val foreign: Map<String, AccountEntry> = emptyMap(),
) {
    val contentBlob: ContentBlob
        get() = ContentBlob(
            main_card = main_card,
            room_cards = room_cards,
            packs = packs,
            packs_hidden = packs_hidden,
            devices = devices,
            incognito = incognito,
            room_incognito = room_incognito,
            open_tiles = open_tiles,
            settings = settings,
            hide = hide,
            slot_secret = slot_secret,
            name_secret = name_secret,
            unknownFields = contentUnknownFields,
        )

    val privateBlob: PrivateContent
        get() = PrivateContent(
            feedback_devices = feedback_devices,
            feedback_seen = feedback_seen,
            keys = keys,
            tiles = tiles,
            tile_states = tile_states,
            tile_drafts = tile_drafts,
            tile_wishes = tile_wishes,
            tile_agent = tile_agent,
            saved_cards = saved_cards,
            sends_readings = sends_readings,
            custom_tiles = custom_tiles,
            tile_versions = tile_versions,
            tile_zone = tile_zone,
            tile_setups = tile_setups,
            tile_grants = tile_grants,
            unknownFields = privateUnknownFields,
        )

    fun withContent(blob: ContentBlob): AccountContent = assembleContent(blob, privateBlob).copy(avatars = avatars)

    fun withPrivate(blob: PrivateContent): AccountContent = assembleContent(contentBlob, blob).copy(avatars = avatars)
}

fun assembleContent(content: ContentBlob, private: PrivateContent): AccountContent = AccountContent(
    main_card = content.main_card,
    room_cards = content.room_cards,
    packs = content.packs,
    packs_hidden = content.packs_hidden,
    devices = content.devices,
    incognito = content.incognito,
    room_incognito = content.room_incognito,
    open_tiles = content.open_tiles,
    settings = content.settings,
    hide = content.hide,
    slot_secret = content.slot_secret,
    name_secret = content.name_secret,
    contentUnknownFields = content.unknownFields,
    feedback_devices = private.feedback_devices,
    feedback_seen = private.feedback_seen,
    keys = private.keys,
    tiles = private.tiles,
    tile_states = private.tile_states,
    tile_drafts = private.tile_drafts,
    tile_wishes = private.tile_wishes,
    tile_agent = private.tile_agent,
    saved_cards = private.saved_cards,
    sends_readings = private.sends_readings,
    custom_tiles = private.custom_tiles,
    tile_versions = private.tile_versions,
    tile_zone = private.tile_zone,
    tile_setups = private.tile_setups,
    tile_grants = private.tile_grants,
    privateUnknownFields = private.unknownFields,
)

fun accountKey(entry: AccountEntry): String = if (entry.key.isEmpty()) "account/${entry.name}" else "account/${entry.name}/${entry.key}"

private fun contentEntry(field: String, key: String = "", value: ContentBlob) = AccountEntry(name = field, key = key, content = value)

private fun privateEntry(field: String, key: String = "", value: PrivateContent) = AccountEntry(name = field, key = key, private_content = value)

// The objects the value is made of, by object key: a field that holds its default has no object.
val AccountContent.entries: Map<String, AccountEntry>
    get() = buildList {
        main_card?.let { add(contentEntry("main_card", value = ContentBlob(main_card = it.onCard()))) }
        room_cards.forEach { (room, card) -> add(contentEntry("room_cards", room, ContentBlob(room_cards = mapOf(room to card.onCard())))) }
        if (packs.isNotEmpty()) add(contentEntry("packs", value = ContentBlob(packs = packs)))
        if (packs_hidden.isNotEmpty()) add(contentEntry("packs_hidden", value = ContentBlob(packs_hidden = packs_hidden)))
        devices.forEach { add(contentEntry("devices", it.device_id.hex(), ContentBlob(devices = listOf(it)))) }
        incognito?.let { add(contentEntry("incognito", value = ContentBlob(incognito = it))) }
        room_incognito.forEach { (room, value) -> add(contentEntry("room_incognito", room, ContentBlob(room_incognito = mapOf(room to value)))) }
        open_tiles.forEach { (id, tile) -> add(contentEntry("open_tiles", id, ContentBlob(open_tiles = mapOf(id to tile)))) }
        settings?.let { add(contentEntry("settings", value = ContentBlob(settings = it))) }
        hide?.let { add(contentEntry("hide", value = ContentBlob(hide = it))) }
        if (slot_secret.size > 0) add(contentEntry("slot_secret", value = ContentBlob(slot_secret = slot_secret)))
        if (name_secret.size > 0) add(contentEntry("name_secret", value = ContentBlob(name_secret = name_secret)))
        feedback_devices.forEach { (code, name) -> add(privateEntry("feedback_devices", code, PrivateContent(feedback_devices = mapOf(code to name)))) }
        feedback_seen.forEach { (code, at) -> add(privateEntry("feedback_seen", code, PrivateContent(feedback_seen = mapOf(code to at)))) }
        keys.groupBy { it.provider }.forEach { (provider, held) -> add(privateEntry("keys", provider, PrivateContent(keys = held))) }
        tiles.forEach { (id, program) -> add(privateEntry("tiles", id, PrivateContent(tiles = mapOf(id to program)))) }
        tile_states.forEach { (id, state) -> add(privateEntry("tile_states", id, PrivateContent(tile_states = mapOf(id to state)))) }
        tile_drafts.forEach { (key, draft) -> add(privateEntry("tile_drafts", key, PrivateContent(tile_drafts = mapOf(key to draft)))) }
        tile_wishes.forEach { (id, wish) -> add(privateEntry("tile_wishes", id, PrivateContent(tile_wishes = mapOf(id to wish)))) }
        tile_agent?.let { add(privateEntry("tile_agent", value = PrivateContent(tile_agent = it))) }
        saved_cards.forEach { (id, card) -> add(privateEntry("saved_cards", id, PrivateContent(saved_cards = mapOf(id to card.onCard())))) }
        sends_readings.forEach { (device, sends) -> add(privateEntry("sends_readings", device, PrivateContent(sends_readings = mapOf(device to sends)))) }
        custom_tiles.forEach { (id, tile) -> add(privateEntry("custom_tiles", id, PrivateContent(custom_tiles = mapOf(id to tile)))) }
        tile_versions.forEach { (key, version) -> add(privateEntry("tile_versions", key, PrivateContent(tile_versions = mapOf(key to version)))) }
        tile_zone?.let { add(privateEntry("tile_zone", value = PrivateContent(tile_zone = it))) }
        tile_setups.forEach { (id, setup) -> add(privateEntry("tile_setups", id, PrivateContent(tile_setups = mapOf(id to setup)))) }
        tile_grants.forEach { (id, grants) -> add(privateEntry("tile_grants", id, PrivateContent(tile_grants = mapOf(id to grants)))) }
    }.associateBy(::accountKey).let { known ->
        if (foreign.isEmpty()) known else (known.keys + foreign.keys).associateWith { key -> restated(known[key], foreign[key]) }
    }

// foreign holds, by object key, what a read entry carried that this version has no field for: its own and its content's
// unknown fields, or a whole object of a field this version lacks. Restating the objects puts it back.
private fun restated(known: AccountEntry?, foreign: AccountEntry?): AccountEntry {
    if (known == null) return foreign ?: error("no entry")
    if (foreign == null) return known
    val content = foreign.content?.let { (known.content ?: ContentBlob()).copy(unknownFields = it.unknownFields) }
    val private = foreign.private_content?.let { (known.private_content ?: PrivateContent()).copy(unknownFields = it.unknownFields) }
    return known.copy(
        content = content ?: known.content,
        private_content = private ?: known.private_content,
        unknownFields = foreign.unknownFields,
    )
}

private fun foreignPart(entry: AccountEntry): AccountEntry? {
    val content = entry.content?.unknownFields?.takeIf { it.size > 0 }?.let { ContentBlob(unknownFields = it) }
    val private = entry.private_content?.unknownFields?.takeIf { it.size > 0 }?.let { PrivateContent(unknownFields = it) }
    if (content == null && private == null && entry.unknownFields.size == 0) return null
    return AccountEntry(name = entry.name, key = entry.key, content = content, private_content = private, unknownFields = entry.unknownFields)
}

// The value the objects make; an object with an empty value, a removed one, adds nothing.
fun assembleEntries(entries: Collection<AccountEntry>): AccountContent {
    var blob = ContentBlob()
    var private = PrivateContent()
    val foreign = entries.mapNotNull { e -> foreignPart(e)?.let { accountKey(e) to it } }.toMap()
    for (entry in entries) {
        entry.content?.let { c ->
            blob = blob.copy(
                main_card = c.main_card ?: blob.main_card,
                room_cards = blob.room_cards + c.room_cards,
                packs = blob.packs + c.packs,
                packs_hidden = blob.packs_hidden + c.packs_hidden,
                devices = blob.devices + c.devices,
                incognito = c.incognito ?: blob.incognito,
                room_incognito = blob.room_incognito + c.room_incognito,
                open_tiles = blob.open_tiles + c.open_tiles,
                settings = c.settings ?: blob.settings,
                hide = c.hide ?: blob.hide,
                slot_secret = if (c.slot_secret.size > 0) c.slot_secret else blob.slot_secret,
                name_secret = if (c.name_secret.size > 0) c.name_secret else blob.name_secret,
            )
        }
        entry.private_content?.let { p ->
            private = private.copy(
                feedback_devices = private.feedback_devices + p.feedback_devices,
                feedback_seen = private.feedback_seen + p.feedback_seen,
                keys = private.keys + p.keys,
                tiles = private.tiles + p.tiles,
                tile_states = private.tile_states + p.tile_states,
                tile_drafts = private.tile_drafts + p.tile_drafts,
                tile_wishes = private.tile_wishes + p.tile_wishes,
                tile_agent = p.tile_agent ?: private.tile_agent,
                saved_cards = private.saved_cards + p.saved_cards,
                sends_readings = private.sends_readings + p.sends_readings,
                custom_tiles = private.custom_tiles + p.custom_tiles,
                tile_versions = private.tile_versions + p.tile_versions,
                tile_zone = laterUsed(private.tile_zone, p.tile_zone),
                tile_setups = private.tile_setups + p.tile_setups,
                tile_grants = private.tile_grants + p.tile_grants,
            )
        }
    }
    return assembleContent(blob, private).copy(foreign = foreign)
}

/** The reason an edit of the custom tiles and the saved cards is refused with; what another device already wrote stays. */
fun tileRefusal(before: AccountContent, after: AccountContent): String? {
    val drafts = after.tile_drafts.changedFrom(before.tile_drafts)
    val programs = after.tiles.changedFrom(before.tiles) + drafts.mapNotNull { it.program }
    return when {
        programs.any { it.code.encodeUtf8().size + it.source.encodeUtf8().size > TILE_CODE_MAX_BYTES } -> "tile_code_too_large"

        programs.any { it.name.length > TILE_NAME_MAX_CHARS || TileProgram.ADAPTER.encodedSize(it) > TILE_PROGRAM_MAX_BYTES } ->
            "tile_too_large"

        drafts.any { it.note.length > TILE_NOTE_MAX_CHARS } -> "tile_too_large"

        after.tile_states.changedFrom(before.tile_states).any { TileState.ADAPTER.encodedSize(it) > TILE_STATE_MAX_BYTES } ->
            "tile_state_too_large"

        after.looseTiles().let { loose -> loose.size > TILE_PROGRAMS_MAX && loose.any { it !in before.tiles } } -> "tiles_full"

        after.tile_wishes.changedFrom(before.tile_wishes).any { it.text.length > TILE_WISH_MAX_CHARS } -> "tile_wish_too_long"

        after.tile_wishes.size > TILE_WISHES_MAX && after.tile_wishes.keys.any { it !in before.tile_wishes } -> "tile_wishes_full"

        else -> customTileRefusal(before, after) ?: savedCardRefusal(before, after)
    }
}

private fun customTileRefusal(before: AccountContent, after: AccountContent): String? {
    val versions = after.tile_versions.changedFrom(before.tile_versions)
    val tiles = after.custom_tiles.changedFrom(before.custom_tiles) + versions.mapNotNull { it.tile }
    return when {
        tiles.any { it.code.size > TILE_CODE_MAX_PACKED_BYTES || it.source.encodeUtf8().size > TILE_SOURCE_MAX_BYTES } -> "tile_code_too_large"
        tiles.any { it.name.length > TILE_NAME_MAX_CHARS } || versions.any { it.note.length > TILE_NOTE_MAX_CHARS } -> "tile_too_large"
        !after.tile_setups.changedFrom(before.tile_setups).all { it.fits() } -> "tile_too_large"
        else -> null
    }
}

private fun AccountContent.looseTiles(): List<String> = tiles.keys.filterNot(::heldBySet)

private fun <V> Map<String, V>.changedFrom(before: Map<String, V>): Collection<V> = filter { (key, value) -> before[key] != value }.values

/**
 * Adds the next version of the tile, or rewrites the one it `replaces`; the oldest versions of all tiles make room for a new one.
 * What the card shows becomes a version first when none holds it, as with a tile that came with a whole card.
 */
fun AccountContent.withDraft(tile: String, draft: TileDraft, replaces: Int? = null): AccountContent {
    if (replaces != null && draftKey(tile, replaces) in tile_drafts) return copy(tile_drafts = tile_drafts + (draftKey(tile, replaces) to draft))
    val placed = tiles[tile]?.untuned()?.takeIf { on -> tileVersions(tile).none { it.second.program?.untuned() == on } && draft.program?.untuned() != on }
    val kept = if (placed == null) this else withNext(tile, TileDraft(program = placed, put_at = draft.put_at))
    return kept.withNext(tile, draft)
}

/** The program without what the user sets on the card. */
fun TileProgram.untuned() = copy(knobs = null, living = null, tone = "", choices = emptyMap())

private fun AccountContent.withNext(tile: String, draft: TileDraft): AccountContent {
    val next = (tileVersions(tile).lastOrNull()?.first ?: 0) + 1
    val held = tile_drafts.entries.sortedByDescending { it.value.put_at?.getEpochSecond() ?: 0 }.take(TILE_DRAFTS_MAX - 1)
    return copy(tile_drafts = held.associate { it.key to it.value } + (draftKey(tile, next) to draft))
}

/** The versions of the tile by number, oldest first. */
fun AccountContent.tileVersions(tile: String): List<Pair<Int, TileDraft>> = tile_drafts.entries.mapNotNull { (key, draft) ->
    val number = key.substringAfterLast('/').toIntOrNull()
    if (number == null || key != draftKey(tile, number)) null else number to draft
}.sortedBy { it.first }

/** What the owner asked for over the versions of the tile, oldest first. Past the bound of a wish the first request and the newest ones stay. */
fun AccountContent.ownerWords(tile: String): String {
    val asked = (tileVersions(tile).map { it.second.program } + tiles[tile])
        .mapNotNull { program -> program?.request?.trim()?.takeIf { it.isNotEmpty() } }.distinct()
    val first = asked.firstOrNull() ?: return ""
    var left = TILE_WISH_MAX_CHARS - first.length
    val changes = asked.drop(1).asReversed().takeWhile { change ->
        left -= change.length + 1
        left >= 0
    }
    return (listOf(first) + changes.asReversed()).joinToString("\n")
}

private fun draftKey(tile: String, version: Int) = "$tile/$version"

/**
 * Drops what belonged to the tiles this edit removed. A state may arrive before its program, so one with no program
 * stays, and so does one of a tile that a saved card holds.
 */
fun AccountContent.withoutLeftovers(before: AccountContent): AccountContent {
    val removed = (before.tiles.keys + before.custom_tiles.keys).filterNot(::holdsTile).toSet()
    if (removed.isEmpty()) return this
    return copy(
        tile_states = tile_states - removed,
        tile_drafts = tile_drafts.filterKeys { it.substringBeforeLast('/') !in removed },
        tile_versions = tile_versions.filterKeys { it.substringBeforeLast('/') !in removed },
        tile_setups = tile_setups - removed,
        tile_grants = tile_grants - removed,
        tile_wishes = tile_wishes - removed,
        open_tiles = open_tiles.filterValues { it.widget?.program?.tile !in removed },
    )
}

private fun AccountContent.holdsTile(tile: String): Boolean = tile in tiles || tile in custom_tiles || heldBySet(tile) ||
    saved_cards.values.any { card -> card.custom_tiles.keys.any { it.tileOrigin == tile.tileOrigin } }
