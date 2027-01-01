package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// The card a room shows: the room's own card or the main card for the layout and name, with devices and
// incognito (the account's or the room's, whichever ends later) always from the account content.
fun cardFor(content: AccountContent, room: RoomId): Card {
    val own = content.room_cards[room.bytes.hex()]
    val source = own ?: content.main_card ?: Card()
    val name = own?.name?.takeIf { it.isNotEmpty() } ?: content.main_card?.name.orEmpty()
    return Card(
        name = name,
        devices = content.devices,
        incognito = sealOf(content.incognito, content.room_incognito[room.bytes.hex()]),
        layout = source.layout.withOffCard(offCard(content.open_tiles, room.bytes, source.layout)),
    )
}

private fun Layout?.withOffCard(tiles: List<Widget>): Layout? = if (tiles.isEmpty()) this?.onCard() else (this ?: Layout()).copy(off_card = tiles)

// A room's own card gives up the copy of the name an earlier version left in it and shows the main card's.
fun AccountContent.named(name: String): AccountContent = copy(
    main_card = main_card?.copy(name = name),
    room_cards = room_cards.mapValues { (_, card) -> card.copy(name = "") },
)

private fun sealOf(account: Incognito?, room: Incognito?): Incognito? = when {
    account == null -> room
    room == null -> account
    else -> if (account.endsBefore(room)) room else account
}

private fun Incognito.endsBefore(other: Incognito): Boolean {
    val mine = until ?: return false
    val theirs = other.until ?: return true
    return mine.toInstant() < theirs.toInstant()
}

fun roomIncognitoInEffect(content: AccountContent, room: RoomId, now: Instant): Incognito? =
    content.room_incognito[room.bytes.hex()]?.takeIf { i -> i.until?.let { it.toInstant() > now } ?: true }

fun heldRooms(content: AccountContent, now: Instant): Set<String> =
    content.room_incognito.filterValues { i -> i.until?.let { it.toInstant() > now } ?: true }.keys

// Sets or clears the room's record and drops the ones that ended, so the map stays as long as the rooms held.
fun AccountContent.withRoomIncognito(room: RoomId, record: Incognito?, now: Instant): AccountContent {
    val key = room.bytes.hex()
    val live = heldRooms(this, now)
    val held = room_incognito.filterKeys { it in live && it != key }
    return copy(room_incognito = if (record == null) held else held + (key to record))
}

fun incognitoInEffect(content: AccountContent, now: Instant): Incognito? = content.incognito?.takeIf { i -> i.until?.let { it.toInstant() > now } ?: true }

fun com.squareup.wire.Instant.toInstant(): Instant = Instant.fromEpochSeconds(getEpochSecond(), getNano())

fun Instant.toWire(): com.squareup.wire.Instant = com.squareup.wire.ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong())

fun com.squareup.wire.Duration.toDuration(): Duration = getSeconds().seconds + getNano().nanoseconds

fun Duration.toWire(): com.squareup.wire.Duration = com.squareup.wire.durationOfSeconds(inWholeSeconds, (this - inWholeSeconds.seconds).inWholeNanoseconds)
