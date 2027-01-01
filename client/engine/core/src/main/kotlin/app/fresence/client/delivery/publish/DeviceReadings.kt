package app.fresence.client.delivery.publish

import app.fresence.client.collect.HideRules
import app.fresence.client.collect.hideRulesOf
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.readingKey
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.identity.lists
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.pause
import app.fresence.model.ClientError
import app.fresence.model.PER_DEVICE
import app.fresence.model.StoredTile
import app.fresence.model.isAccessoryBattery
import app.fresence.model.openCards
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.placedTiles
import app.fresence.model.storedTile
import fresence.content.v1.Content
import fresence.content.v1.DeviceReading
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.HideSettings
import fresence.content.v1.Tombstone
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private val LEAST_GAP = 1.minutes
private const val MEDIA = "media"

// A refused value does not hold back its removal.
private data class Attempt(val id: String, val removal: Boolean)

private fun attemptOf(id: String, content: Content) = Attempt(id, content.reading == null)

// The readings the account's devices give each other for their tiles, as objects of the account group: one per device and
// element, replaced when the value changes, at most once a minute except a track, and removed once no tile of another
// device takes it. The removal of a reading that is asked for says there is nothing now, so it is written for one never sent
// too. No room gets any of them.
internal class DeviceReadings(
    private val env: CoreEnv,
    private val shown: StateFlow<IdentityState>,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val publisher: Publisher,
) {
    private val heldUntil = MutableStateFlow<Duration?>(null)
    private val pacedUntil = mutableMapOf<String, Duration>()
    private val refusedUntil = mutableMapOf<Attempt, Duration>()
    private var pacedUnder: HideSettings? = null

    val ofOthers: Flow<Map<ByteString, Map<String, Element>>> =
        merge(shown.map { }, store.changed.onSubscription { emit(ByteString.EMPTY) }.map { }).map { othersNow() }.distinctUntilChanged()

    private fun othersNow(): Map<ByteString, Map<String, Element>> {
        val me = shown.value as? IdentityState.Ready ?: return emptyMap()
        val hidden = hideRulesOf(me.content.hide)
        return store.all(me.group())
            .filter { it.author == me.account && it.device != me.device && me.chains.lists(me.account, it.device) }
            .mapNotNull { written -> written.content.saidUnder(hidden)?.let { written.device.bytes to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, elements) -> elements.associateBy { it.id } }
    }

    suspend fun run(): Unit = coroutineScope {
        val due = Channel<Unit>(Channel.CONFLATED)
        launch { publisher.givenChanges.collect { due.trySend(Unit) } }
        launch {
            heldUntil.filterNotNull().collectLatest { at ->
                env.pace.pause(at - env.pace.now())
                due.trySend(Unit)
            }
        }
        for (wake in due) heldUntil.value = pass()
    }

    /** When a value or a removal held back now may go, null while nothing is. */
    private suspend fun pass(): Duration? {
        val me = shown.value as? IdentityState.Ready ?: return null
        store.dropReadings(me.group()) { device -> me.chains[me.account]?.revoked(device) == true }
        val given = publisher.givenNow() ?: return null
        if (pacedUnder != me.content.hide) pacedUntil.clear()
        pacedUnder = me.content.hide
        val said = saidBy(me)
        val held = said.mapNotNull { (id, content) -> content.reading?.element?.let { id to it } }.toMap()
        val neverSaid = publisher.absentNow() - said.keys
        val removals = (held.keys + neverSaid - given.keys).associateWith { id -> removalOf(id) }
        val values = given.filter { (id, element) -> held[id]?.sameReading(element) != true }
            .mapValues { (_, element) -> Content(reading = DeviceReading(element = element)) }
        val now = env.pace.now()
        val (due, early) = (removals + values).entries.partition { (id, content) -> readyAt(id, content) <= now }
        for ((id, content) in due) send(me, id, content)
        return (early + due.filter { (id, content) -> attemptOf(id, content) in refusedUntil }).minOfOrNull { (id, content) -> readyAt(id, content) }
    }

    private fun readyAt(id: String, content: Content): Duration {
        val refused = refusedUntil[attemptOf(id, content)] ?: Duration.ZERO
        return if (content.reading == null) refused else maxOf(refused, pacedUntil[id] ?: Duration.ZERO)
    }

    private suspend fun send(me: IdentityState.Ready, id: String, content: Content) {
        refusedUntil -= attemptOf(id, content)
        try {
            writer.writeOrThrow(me.group().toByteArray(), content) { content.reading?.let { publisher.givenNow().gives(it) } != false }
            if (content.reading != null && id != MEDIA) pacedUntil[id] = env.pace.now() + LEAST_GAP
        } catch (e: ClientError) {
            env.log.info("device_reading_unsent", "kind" to id, cause = e)
            refusedUntil[attemptOf(id, content)] = env.pace.now() + LEAST_GAP
        }
    }

    // The last value or removal of each reading in the log and the queue of this device, a queued write counted as written.
    private fun saidBy(me: IdentityState.Ready): Map<String, Content> {
        val logged = store.all(me.group()).filter { it.author == me.account && it.device == me.device }.map { it.content }
        return (logged + writer.queued(me.group().toByteArray()))
            .filter { content -> objectKey(content)?.let(::readingKey) == true }
            .mapNotNull { content -> (content.tombstone?.removed ?: content).reading?.element?.let { it.id to content } }
            .toMap()
    }
}

/** An element with its id alone when the device took the reading back or a rule set here hides it. */
private fun Content.saidUnder(hidden: HideRules): Element? {
    val sent = reading?.element ?: return tombstone?.removed?.reading?.element?.let { Element(id = it.id) }
    return if (hidden.hidesReading(sent)) Element(id = sent.id) else sent
}

// A rule set here applies before the device that sent the value has seen it.
private fun HideRules.hidesReading(element: Element): Boolean =
    element.media?.let(::hidesMedia) == true || element.game?.let { hidesGame(it.name, it.id) } == true || hides(element.app?.name)

private fun removalOf(id: String) = Content(tombstone = Tombstone(removed = Content(reading = DeviceReading(element = Element(id = id)))))

private fun IdentityState.Ready.group(): ByteString = accountGroupId(account).toByteString()

/** The readings of this device that placed tiles take where another device of the account draws them. */
internal fun IdentityState.Ready.askedByOwnDevices(): Set<String> {
    val others = chains[account]?.activeDevices().orEmpty().map { it.sign_key }.toSet() - device.bytes
    return content.openCards
        .flatMap { it.placedTiles() }
        .filter { ref -> if (ref.device.size == 0) others.isNotEmpty() else ref.device in others }
        .mapNotNull { content.storedTile(it.element.removePrefix(TILE_PREFIX)) }
        .flatMap { it.chosenReadings() }
        .filter { it.device == device.bytes && (it.element in PER_DEVICE || isAccessoryBattery(it.element)) }
        .mapTo(HashSet()) { it.element }
}

private fun StoredTile.chosenReadings(): List<ElementRef> = when (this) {
    is StoredTile.Old -> program.choices.values.flatMap { it.from }
    is StoredTile.New -> setup.choices.values.flatMap { it.from }
}

internal fun Map<String, Element>?.gives(reading: DeviceReading): Boolean = reading.element?.let { this?.get(it.id)?.sameReading(it) } == true

internal fun Map<String, Element>.forOwnDevices(asked: Set<String>): Map<String, Element> = filterKeys { it in asked }.mapValues { it.value.withoutUnused() }

/** Without what no tile gets. */
private fun Element.withoutUnused(): Element = copy(media = media?.copy(recent = emptyList()), game = game?.copy(today = emptyList()))

/** Whether the values are equal, whenever they were read and wherever in the track. */
private fun Element.sameReading(other: Element): Boolean = unread() == other.unread()

private fun Element.unread() = copy(observed_at = null, valid_for = null, media = media?.copy(position = null, position_at = null))
