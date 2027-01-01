package app.fresence.client.identity

import app.fresence.client.integrations.EditableAccount
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.client.store.ConfigStore
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.accountKey
import app.fresence.model.assembleEntries
import app.fresence.model.cardFor
import app.fresence.model.entries
import app.fresence.model.laterAdd
import app.fresence.model.laterUsed
import app.fresence.model.leavingAt
import app.fresence.model.mergeCard
import app.fresence.model.mergeSavedCard
import app.fresence.model.named
import app.fresence.model.tileIds
import app.fresence.model.tileRefusal
import app.fresence.model.toWire
import app.fresence.model.withFallback
import app.fresence.model.withoutLeftovers
import fresence.content.v1.AccountEntry
import fresence.content.v1.Avatar
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Device
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Instant

private const val NAME_SECRET_BYTES = 32

class OwnWrite(val seq: Long, val content: Content)

// own is the last write of the object this device made, which a later one of another own device may have replaced.
internal class LoggedObject(val key: String, val seq: Long, val content: Content, val own: OwnWrite? = null, val valueSeq: Long = seq)

private val REMOVAL_WINS = setOf("custom_tiles", "tile_versions", "tile_setups", "tile_grants")

internal val AccountEntry.isRemoval: Boolean get() = content == null && private_content == null

private val Content.yieldsToRemoval: Boolean get() = account?.let { it.name in REMOVAL_WINS && !it.isRemoval } == true

private val Content.yieldsToTheLog: Boolean
    get() = yieldsToRemoval || account?.private_content?.tile_zone != null || repeats_done != null || tile_input != null

// A queued object. An edit of a card or a saved card carries the logged one it changed and that object's log seq, 0 if none.
// An edit of an object of REMOVAL_WINS carries the valueSeq alone.
// madeOver is the write of the object that was queued then, which an edit of a card contains.
internal class AccountWrite(
    val content: Content,
    val base: Long = 0,
    val baseCard: Card? = null,
    val baseSaved: SavedCard? = null,
    val madeOver: Content? = null,
) {
    val merges: Boolean get() = baseCard != null || baseSaved != null || content.repeats_seq == 0L && content.yieldsToTheLog

    // No time in the object is later than the server's when it leaves, so a fast clock blocks no later use.
    fun leavingAt(now: Instant): AccountWrite {
        content.tile_input?.let { input ->
            val lowered = input.leavingAt(now)
            return if (lowered == input) this else AccountWrite(content.copy(tile_input = lowered), base)
        }
        val entry = content.account ?: return this
        val private = entry.private_content ?: return this
        val zone = private.tile_zone ?: return this
        if (zone.used_at?.let { it > now.toWire() } != true) return this
        val lowered = private.copy(tile_zone = zone.copy(used_at = now.toWire()))
        return AccountWrite(content.copy(account = entry.copy(private_content = lowered)), base, baseCard, baseSaved, madeOver)
    }

    // The write as it leaves over the newest logged object, the same instance when the log changes nothing in it. Null when
    // a removal the edit never saw, a later used zone or a later RepeatsDone is there. An own write logged past the base is
    // an earlier edit this one was made on top of.
    fun over(newest: LoggedObject?): AccountWrite? {
        val earlier = newest?.own?.takeIf { it.seq > base }?.content
        return when {
            baseSaved != null -> savedOver(baseSaved, newest, earlier)
            baseCard != null -> cardOver(baseCard, newest, earlier)
            newest == null -> this
            else -> takeUnless { foldRank(newest.content, content) > 0 || removedUnseen(newest, earlier) }
        }
    }

    private fun removedUnseen(newest: LoggedObject, earlier: Content?): Boolean = content.yieldsToRemoval &&
        newest.content.account?.isRemoval == true && newest.valueSeq > base && newest.content != earlier

    private fun cardOver(before: Card, newest: LoggedObject?, earlier: Content?): AccountWrite? {
        val from = earlier?.account?.card ?: before
        val mine = content.account?.card ?: return this
        val entry = newest?.content?.account ?: return this
        val theirs = entry.card ?: return takeUnless { newest.seq > base && newest.content != earlier }
        if (theirs == from) return this
        return AccountWrite(Content(account = entry.withCard(mergeCard(from, mine, theirs))), newest.seq, theirs)
    }

    private fun savedOver(before: SavedCard, newest: LoggedObject?, earlier: Content?): AccountWrite? {
        val from = earlier?.account?.savedCard ?: before
        val mine = content.account?.savedCard ?: return this
        val entry = newest?.content?.account ?: return this
        val theirs = entry.savedCard ?: return takeUnless { newest.seq > base && newest.content != earlier }
        if (theirs == from) return this
        return AccountWrite(Content(account = entry.withSaved(mergeSavedCard(from, mine, theirs))), newest.seq, baseSaved = theirs)
    }
}

internal interface AccountObjects {
    val changedGroups: Flow<ByteString>
    val unsentChanged: Flow<Any>

    fun logged(group: ByteString): List<LoggedObject>

    fun unsent(group: ByteString): Map<String, AccountWrite>

    // Calls queued once the writes are on disk, then waits for the server. Throws QueueMoved with nothing queued when a write
    // that one of these was made over is no longer queued as it was.
    suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit)
}

internal class QueueMoved : Exception()

// Positive when the first content of an object stands over the second whatever their log order, negative when it gives
// way, 0 when the log decides.
internal fun foldRank(one: Content, other: Content): Int =
    foldRank(one.account?.private_content?.tile_zone, other.account?.private_content?.tile_zone, ::laterUsed).takeIf { it != 0 }
        ?: foldRank(one.repeats_done, other.repeats_done, ::laterAdd)

private fun <T : Any> foldRank(one: T?, other: T?, later: (T?, T?) -> T?): Int = when {
    one == null || other == null || one == other -> 0
    later(one, other) == one -> 1
    else -> -1
}

internal fun List<LoggedObject>.newestByKey(): Map<String, LoggedObject> = groupBy { it.key }.mapValues { (_, writes) ->
    writes.reduce { held, next ->
        val rank = foldRank(next.content, held.content)
        if (rank > 0 || rank == 0 && next.seq > held.seq) next else held
    }
}

private const val MAIN_CARD = "main_card"
private const val ROOM_CARDS = "room_cards"

private val AccountEntry.card: Card?
    get() = when (name) {
        MAIN_CARD -> content?.main_card
        ROOM_CARDS -> content?.room_cards?.get(key)
        else -> null
    }

private val AccountEntry.savedCard: SavedCard?
    get() = private_content?.saved_cards?.get(key)

private fun AccountEntry.withSaved(card: SavedCard): AccountEntry = copy(private_content = private_content?.copy(saved_cards = mapOf(key to card)))

private fun AccountEntry.withCard(card: Card): AccountEntry = copy(
    content = content?.let { if (name == MAIN_CARD) it.copy(main_card = card) else it.copy(room_cards = mapOf(key to card)) },
)

// What a room without a card of its own shows, as the card an edit of it starts from. The name stays the main card's.
private fun inherited(main: Card?): Card = (main ?: Card()).copy(name = "")

private enum class WriteTurn { OPENS, CARDS, CLOSES }

/**
 * The entries an edit writes, a removed one with no content. Another device may read half of them: a tile moved between a
 * card and the open ones is then in both, never in neither.
 */
internal fun entriesToWrite(was: Map<String, AccountEntry>, now: Map<String, AccountEntry>): List<AccountEntry> =
    now.filter { (key, entry) -> was[key] != entry }.entries.sortedBy { (key, entry) -> entry.turnOver(was[key]) }.map { it.value } +
        (was - now.keys).values.map { AccountEntry(name = it.name, key = it.key) }

private fun AccountEntry.turnOver(before: AccountEntry?): WriteTurn {
    val open = content?.open_tiles?.get(key) ?: return WriteTurn.CARDS
    val rooms = before?.content?.open_tiles?.get(key)?.rooms.orEmpty()
    return if (open.rooms.containsAll(rooms)) WriteTurn.OPENS else WriteTurn.CLOSES
}

internal fun madeOver(key: String, entry: AccountEntry, logged: Map<String, LoggedObject>, waiting: Content?): AccountWrite {
    val content = Content(account = entry)
    val saved = entry.savedCard
    if (saved != null) {
        val logged = logged[key]
        return AccountWrite(content, logged?.seq ?: 0, baseSaved = logged?.content?.account?.savedCard, madeOver = waiting)
    }
    val held = logged[key]
    if (entry.card == null) return AccountWrite(content, if (content.yieldsToRemoval) held?.valueSeq ?: 0 else 0)
    val none = if (entry.name == MAIN_CARD) {
        Card()
    } else {
        inherited(logged[accountKey(AccountEntry(name = MAIN_CARD))]?.content?.account?.card)
    }
    return AccountWrite(content, held?.seq ?: 0, held?.content?.account?.card ?: none, madeOver = waiting)
}

// A draft was made over basedOn, which the view may have passed since: each card takes from the draft only what the
// draft changed.
private fun AccountContent.withDraftedCards(basedOn: AccountContent, drafted: AccountContent, held: AccountContent): AccountContent {
    fun merged(base: Card?, mine: Card?, theirs: Card?, unchanged: Card?, none: Card): Card? = when {
        base != null && (theirs == null || mine == null) -> null
        mine == null -> unchanged
        theirs == null -> mine
        else -> mergeCard(base ?: none, mine, theirs)
    }
    val rooms = (room_cards.keys + drafted.room_cards.keys).mapNotNull { room ->
        val none = inherited(basedOn.main_card)
        merged(basedOn.room_cards[room], drafted.room_cards[room], held.room_cards[room], room_cards[room], none)?.let { room to it }
    }
    return copy(
        main_card = merged(basedOn.main_card, drafted.main_card, held.main_card, main_card, Card()),
        room_cards = rooms.toMap(),
    )
}

// The account's data as application messages of the account group: the last write per object in log order is the value,
// from whichever own device it came. An object is one field, one map entry or one device of the account, and an edit
// writes only the objects it changed, so edits of different objects never meet. Two devices editing one object keep the
// later log entry, with these exceptions. The zone of the tiles is that of the later use, and a queued one is dropped for a
// later used one. A RepeatsDone is that of the later Add, and a queued one is dropped for it. An edit of an object of
// REMOVAL_WINS is dropped for a removal it never saw. A queued edit of a card or a saved card is merged over the newest
// before it leaves. An edit is in the outbox on disk before it is sent and is shown on top of the log until its write is in
// the log, so an edit made offline or cut short by a kill goes out when the connection returns.
internal class AccountData(
    env: CoreEnv,
    private val identity: Identity,
    private val objects: AccountObjects,
    private val random: RandomSource,
    private val config: ConfigStore,
    private val madeHere: (tiles: Set<String>) -> Unit = {},
) : EditableAccount {
    private val serial = Mutex()
    private val mutable = MutableStateFlow(AccountContent())

    override val content: StateFlow<AccountContent> = mutable.asStateFlow()

    init {
        val changedHere = objects.changedGroups.filter { it == groupOrNull() }
        env.scope.launch {
            merge(changedHere, objects.unsentChanged).collect { mutable.value = read() }
        }
    }

    override suspend fun edit(block: (AccountContent) -> AccountContent) = edit(null, block)

    suspend fun edit(basedOn: AccountContent?, block: (AccountContent) -> AccountContent) = inTurn { queued -> write(basedOn, queued, block) }

    suspend fun rename(name: String) = inTurn { queued ->
        if (held().content().main_card == null) {
            config.edit { it.copy(chosen_name = name) }
        } else {
            write(null, queued) { it.named(name) }
        }
    }

    suspend fun pickSet(index: Int, layout: suspend () -> Layout?) = inTurn { queued ->
        config.edit { it.copy(chosen_set = index) }
        if (held().content().main_card != null) {
            val picked = layout() ?: return@inTurn
            write(null, queued) { it.copy(main_card = it.main_card?.copy(layout = picked)) }
        }
    }

    // The turn ends when the edit is queued: the next one starts from it and never waits for the server.
    private suspend fun inTurn(edit: suspend (queued: () -> Unit) -> Unit) {
        val turn = Any()
        serial.lock(turn)
        try {
            edit { serial.unlock(turn) }
        } finally {
            if (serial.holdsLock(turn)) serial.unlock(turn)
        }
    }

    private suspend fun write(basedOn: AccountContent?, queued: () -> Unit, block: (AccountContent) -> AccountContent) {
        while (true) {
            try {
                return writeOverHeld(basedOn, queued, block)
            } catch (_: QueueMoved) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun writeOverHeld(basedOn: AccountContent?, queued: () -> Unit, block: (AccountContent) -> AccountContent) {
        val held = held()
        val before = held.content()
        val edited = block(before)
        val drafted = basedOn?.let { edited.withDraftedCards(it, block(it), before) } ?: edited
        val after = drafted.withoutLeftovers(before)
        tileRefusal(before, after)?.let { throw ClientError.Limit(it, null) }
        val now = after.entries
        val changed = buildList {
            for (entry in entriesToWrite(before.entries, now)) {
                val key = accountKey(entry)
                add(if (key in now) madeOver(key, entry, held.logged, held.waiting[key]?.content) else AccountWrite(Content(account = entry)))
            }
            for ((name, image) in after.avatars) {
                if (before.avatars[name] != image) add(AccountWrite(Content(avatar = Avatar(image = image, name = name))))
            }
        }
        madeHere((after.tileIds - before.tileIds).filterTo(HashSet()) { !held.knowsTile(it) })
        if (changed.isNotEmpty()) objects.write(group(), changed, queued)
    }

    // A removal stays in the log, so a tile put back after one is not new.
    private fun Held.knowsTile(tile: String): Boolean =
        listOf("tiles", "custom_tiles").map { accountKey(AccountEntry(name = it, key = tile)) }.any { it in logged || it in waiting }

    // The name and tiles given at creation and the name secret, unless already held. Only the creating device runs this;
    // a second maker of the secret would rename every avatar, so every other device waits for the objects a member device
    // sends it (LiveObjects).
    suspend fun nameAccount(fallback: String, layouts: List<Layout>) {
        edit { held ->
            val chosen = config.state.value
            val layout = layouts.getOrNull(chosen.chosen_set) ?: layouts.firstOrNull()
            held.copy(
                main_card = held.main_card ?: Card(name = chosen.chosen_name.ifEmpty { fallback }, layout = layout),
                name_secret = held.name_secret.takeIf { it.size > 0 } ?: random.bytes(NAME_SECRET_BYTES).toByteString(),
            )
        }
    }

    suspend fun listOwnDevice(entry: Device) {
        content.first { it.main_card != null }
        edit { held ->
            val listed = held.devices.any { it.device_id == entry.device_id }
            held.copy(
                devices = if (listed) held.devices else held.devices + entry,
                sends_readings = held.sends_readings + (entry.device_id.hex() to true),
            )
        }
    }

    private fun groupOrNull(): ByteString? = (identity.state.value as? IdentityState.Ready)?.let { ByteString.of(*accountGroupId(it.account)) }

    private fun group(): ByteArray = accountGroupId(identity.state.value.requireReady().account)

    private class Held(val logged: Map<String, LoggedObject>, val waiting: Map<String, AccountWrite>)

    // The queue is read first: a row leaves it only after the log holds its write.
    private fun held(): Held {
        val group = groupOrNull() ?: return Held(emptyMap(), emptyMap())
        val waiting = objects.unsent(group)
        return Held(objects.logged(group).newestByKey(), waiting)
    }

    private fun read(): AccountContent = held().content()

    fun roomCard(room: RoomId): Card? = read().takeIf { it.main_card != null }?.let { cardFor(it, room).withFallback() }

    private fun Held.content(): AccountContent {
        val loggedAvatars = logged.filterKeys { it.startsWith("avatar/") }.values.mapNotNull { it.content.avatar }
        val waitingAvatars = waiting.values.mapNotNull { it.content.avatar }
        val avatars = (loggedAvatars + waitingAvatars).associate { it.name to it.image }
        val loggedEntries = logged.filterKeys { it.startsWith("account/") }.mapValues { (_, write) -> write.content }
        val shown = waiting.filterKeys { it.startsWith("account/") }
            .mapNotNull { (key, write) -> write.over(logged[key])?.let { key to it.content } }
        val entries = (loggedEntries + shown).values.mapNotNull { it.account }
        return assembleEntries(entries).copy(avatars = avatars)
    }
}
