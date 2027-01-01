package app.fresence.client

import app.fresence.client.delivery.DeliveredAccountObjects
import app.fresence.client.delivery.Delivery
import app.fresence.client.delivery.LiveObjects
import app.fresence.client.delivery.RepeatsDoneWriter
import app.fresence.client.delivery.RoomForwards
import app.fresence.client.delivery.StreamLink
import app.fresence.client.delivery.cards.Cards
import app.fresence.client.delivery.feed.Avatars
import app.fresence.client.delivery.feed.RoomFeed
import app.fresence.client.delivery.publish.SectionIntake
import app.fresence.client.delivery.publish.memberRooms
import app.fresence.client.identity.AccountData
import app.fresence.client.identity.AddedDevice
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.integrations.IntegrationKeyStore
import app.fresence.client.media.waitingContents
import app.fresence.client.pushed.PushedAccount
import app.fresence.client.pushed.PushedValues
import app.fresence.client.rooms.RememberedJoins
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.derived
import app.fresence.client.stickers.Stickers
import app.fresence.client.tiles.accountTileInputs
import app.fresence.client.tiles.records.TileRecordBook
import fresence.local.v1.Outbox
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlin.random.Random

internal class RoomDataGraph(base: BaseGraph, group: GroupGraph, photos: PhotoEncoder?) {
    private val env = base.env
    private val stores = base.stores
    private val identity = group.identity
    private val rooms = group.rooms
    private val writer = group.writer

    private val accountObjects = DeliveredAccountObjects(base.contentStore, writer)

    val addedDevice = AddedDevice(stores.mls, accountObjects, identity.state)

    val accountData = AccountData(env, identity, accountObjects, base.random, stores.config, addedDevice::made)

    val shown: StateFlow<IdentityState> = env.derived(identity.state, accountData.content) {
        (identity.state.value as? IdentityState.Ready)?.copy(content = accountData.content.value) ?: identity.state.value
    }

    val serverClock = base.serverClock

    val tileRecords = TileRecordBook(identity.state, base.contentStore, writer, serverClock, base.random, env.log, env.recordCopyWait)

    val intake = SectionIntake(env, identity, rooms, base.contentStore)

    val cards: Cards = Cards(env, shown, rooms, base.contentStore, writer, base.reconnect, accountData::roomCard)

    val rememberedJoins = RememberedJoins(env, stores.outbox, rooms, base.reconnect, cards::publish)

    val feed = RoomFeed(
        env, identity, rooms, base.contentStore, writer, serverClock, stores.sync, stores.outbox.state, Outbox::waitingContents,
    )

    val avatars = Avatars(env, identity, accountData, rooms, feed, base.reconnect, photos)

    val stickers = Stickers(env, identity, rooms, feed, stores.sync, base.random, serverClock)

    val liveObjects = LiveObjects(env, identity.state, rooms, base.contentStore, feed, base.reconnect)

    val repeatsDone = RepeatsDoneWriter(
        env, identity.state, rooms, base.contentStore, writer, liveObjects, addedDevice, { identity.crypto }, base.reconnect,
    )

    val roomForwards = RoomForwards(env, rooms, group.forwardSource, writer, base.reconnect)

    val integrationStore = IntegrationKeyStore(env, accountData, base.providers)

    val privacy = PrivacyFlow(env, shown)

    val pushed = PushedValues(env, stores.pushed, serverClock, ::pushedAccount)

    private fun pushedAccount(): PushedAccount? = (shown.value as? IdentityState.Ready)?.let {
        PushedAccount(it.content, it.device, memberRooms(rooms.state.value, it), privacy.at(it))
    }

    val delivery = Delivery(
        env, base.deliveryService, base.streamService,
        base.session, identity, rooms, stores.sync, serverClock, base.streamPolicy, Random.Default, base.answers, base.pool, base.reconnect,
    )

    private val linked = delivery.state.map { it.link !is StreamLink.Backoff }

    val tileInputs =
        accountTileInputs(identity.state, base.contentStore, writer, linked, base.platform.power, base.platform.device.kind, env.log)
}
