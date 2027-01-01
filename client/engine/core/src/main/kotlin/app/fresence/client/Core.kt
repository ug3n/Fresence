package app.fresence.client

import app.fresence.client.catalog.Catalog
import app.fresence.client.catalog.FeedbackIds
import app.fresence.client.collect.Collector
import app.fresence.client.collect.DevicePower
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.PushTargets
import app.fresence.client.flights.FlightTables
import app.fresence.client.identity.AccountCreation
import app.fresence.client.identity.AccountDeletion
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.JoinRequest
import app.fresence.client.identity.Offer
import app.fresence.client.identity.ProvisionCode
import app.fresence.client.identity.Shown
import app.fresence.client.identity.Side
import app.fresence.client.identity.Staying
import app.fresence.client.identity.goneReason
import app.fresence.client.identity.linkCheck
import app.fresence.client.identity.parseProvisionCode
import app.fresence.client.identity.removal
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.media.ClipThumbnails
import app.fresence.client.media.ClipTrimmer
import app.fresence.client.media.Media
import app.fresence.client.media.PostArrival
import app.fresence.client.media.REASON_EXCHANGE_QUEUED
import app.fresence.client.refresh.HeldCard
import app.fresence.client.refresh.LookLags
import app.fresence.client.refresh.RefreshHost
import app.fresence.client.refresh.mark
import app.fresence.client.refresh.minutely
import app.fresence.client.rooms.Role
import app.fresence.client.rpc.shutDown
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.confirmed
import app.fresence.client.runtime.derived
import app.fresence.client.selfupdate.DetachedUpdater
import app.fresence.client.server.MovePhase
import app.fresence.client.server.ServerMove
import app.fresence.client.stickers.StickerArrival
import app.fresence.client.store.Stores
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileShell
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.DeviceId
import app.fresence.model.DeviceInfo
import app.fresence.model.FeedbackReport
import app.fresence.model.IntegrationsState
import app.fresence.model.InvitePreviewView
import app.fresence.model.InviteSeq
import app.fresence.model.JoinResult
import app.fresence.model.LinkCodeSide
import app.fresence.model.LocalFile
import app.fresence.model.MediaBytes
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.NoticeId
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.REASON_PROVISION_WRONG_SIDE
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.StickerId
import app.fresence.model.Updater
import app.fresence.model.UploadId
import app.fresence.model.avatarOf
import app.fresence.model.noteEndsAt
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.stickerStacks
import app.fresence.model.tiles.TileJournal
import app.fresence.model.withAvatar
import fresence.content.v1.Answer
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Sticker
import fresence.delivery.v1.PushProvider
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val flushOnClose = 2.seconds

// name is the platform in the Fresence-Client header: android, desktop-linux or desktop-windows. origin is the default
// server: the chosen one of server.pb replaces it, and an account keeps its own from keys.pb. An http default is a dev
// build and lets another http server be chosen. mediaDir holds the plaintext of live posts.
// tileShell runs the shell lines of custom tiles; a platform without one draws no such tile.
class CorePlatform(
    val name: String,
    val version: String,
    val updater: Updater?,
    val device: DeviceInfo,
    val origin: String,
    val mediaDir: File,
    val tileShell: TileShell? = null,
    val automaticUpdates: () -> Boolean = { true },
    val power: Flow<DevicePower> = flowOf(DevicePower()),
)

// The facade: builds the owners in dependency order and implements Agent over them.
class Core(
    private val env: CoreEnv,
    internal val stores: Stores,
    private val platform: CorePlatform,
    collector: Collector? = null,
    thumbnails: ClipThumbnails? = null,
    trimmer: ClipTrimmer? = null,
    photos: PhotoEncoder? = null,
    graph: CoreGraph = CoreGraph(),
    private val starterLayouts: suspend (DeviceId) -> List<Layout> = { emptyList() },
) : Agent {
    private val started = MutableStateFlow(false)
    private val closed = MutableStateFlow(false)
    private val base = BaseGraph(env, stores, platform, graph)
    internal val grpc get() = base.grpc
    internal val session get() = base.session

    private val group: GroupGraph =
        GroupGraph(base, inviterName = { accountData.content.value.main_card?.name.orEmpty() }, roomCard = { accountData.roomCard(it) })
    internal val identity get() = group.identity
    internal val rooms get() = group.rooms

    private val data: RoomDataGraph = RoomDataGraph(base, group, photos)
    internal val accountData get() = data.accountData
    internal val serverClock get() = data.serverClock
    internal val tileRecords get() = data.tileRecords
    internal val tileInputs get() = data.tileInputs
    internal val contentStore get() = base.contentStore
    internal val cards get() = data.cards
    internal val feed get() = data.feed
    internal val stickers get() = data.stickers
    internal val privacy get() = data.privacy
    val pushed get() = data.pushed
    internal val delivery get() = data.delivery

    // A Core born with the reason was erased before its stores opened: what is left then could not be deleted.
    private val bornRemoved = stores.config.state.value.removed.goneReason != null
    private val holdsFiles = { !bornRemoved && stores.keys.state.value.account_id.size > 0 }

    private val starterCard = MutableStateFlow<Card?>(null)
    private val ownCardBack = MutableStateFlow(false)
    private val publish = PublishGraph(base, group, data, collector, starterCard, ownCardBack, thumbnails, trimmer, photos, ::editConfig)
    val integrationKeys: IntegrationKeys get() = publish.integrationKeys
    internal val publisher get() = publish.publisher
    internal val tiles get() = publish.tiles
    internal val elements get() = publish.elements
    internal val media get() = publish.media

    private val creation = AccountCreation(identity, accountData, starterLayouts, ::listOwnDevice)

    private val pushTargets = PushTargets(env, base.feedService, base.session, identity.state, stores.sync, base.reconnect)

    private val move = ServerMove(
        env, stores, base.origin, platform.origin, base.userAgent, identity, rooms, data.rememberedJoins, delivery,
        accountName = { accountData.content.value.main_card?.name.orEmpty() },
    )

    private val deletion = AccountDeletion(env, base.reconnect, base.serverClock, identity::serverAnswers, identity::refuseSpentCode) { guard ->
        rooms.leaveAll(guard, dropJoins = data.rememberedJoins::left)
        identity.closeAccount(guard::pass)
    }

    val stickerArrivals: SharedFlow<StickerArrival> get() = stickers.arrivals

    val postArrivals: SharedFlow<PostArrival> get() = publish.posts.arrivals

    val tileBench: TileBench get() = tiles.bench

    override val integrations: StateFlow<IntegrationsState> get() = data.integrationStore.state

    override val customTiles: CustomTiles get() = tiles.custom
    override val tileJournal: TileJournal
        get() = OwnTileJournal(tileRecords, tiles::journalSpec) { room, by -> publish.tileRooms.people(RoomId(room), null)[by.hex()] }
    override val customCards: CustomCards get() = tiles.cards

    private val appUpdater: Updater? = platform.updater?.let { DetachedUpdater(it, env) }

    private val catalog: Catalog = Catalog(
        env,
        base.packService,
        base.mediaHttp,
        base.origin,
        FeedbackIds { (data.shown.value as? IdentityState.Ready)?.content?.feedback_devices?.keys.orEmpty() },
        appUpdater,
        platform.automaticUpdates,
    )

    private val cardLags = LookLags<CardKey>(serverClock)
    private val roomlessLags = LookLags<Unit>(serverClock)

    private val shownCards = env.derived(cards.state, elements, minutely, cardLags.due) {
        cardLags.mark(publish.refreshedValues.apply(cards.state.value, elements.value))
    }

    private val roomlessBehind = env.derived(data.shown, publisher.roomless, minutely, roomlessLags.due) {
        val id = data.shown.value
        val layout = (id as? IdentityState.Ready)?.content?.main_card?.layout
        roomlessLags.behind(mapOf(Unit to HeldCard(Card(layout = layout), roomlessOf(id, publisher.roomless.value))))[Unit].orEmpty()
    }

    private val network = MutableStateFlow<Network?>(null)

    override val model: StateFlow<AppModel> = ModelAssembly(
        env = env, origin = base.origin, streamPolicy = base.streamPolicy,
        config = stores.config.state, outbox = stores.outbox.state, sync = stores.sync.state,
        shown = data.shown, forks = identity.chains.forks, halted = base.session.halted, rooms = rooms.state,
        rememberedJoins = data.rememberedJoins.state, movePhase = move.phase, delivery = delivery.state, feed = feed.view,
        cards = shownCards, media = media.state, uploadsOf = media::uploadsOf, uploadSteps = media.uploadSteps,
        sendingOp = media.sendingOp, catalog = catalog.state,
        roomless = publisher.roomless, roomlessBehind = roomlessBehind, unpublished = publisher.unpublished, ownSections = { publisher.ownSections() },
        readingsElsewhere = publish.readingsElsewhere, sectionsElsewhere = publisher::sectionsElsewhere, acceptedSections = group.writer.acceptedSections,
        firstTries = publisher.firstTries, fullGroups = group.writer.fullGroups,
        network = network, pushed = pushed.values, accountLeaving = deletion.step, holdsFiles = holdsFiles, serverNow = serverClock::now,
    ).model

    override val updater: Updater? get() = appUpdater

    fun setPresent(present: Boolean) = delivery.setPresent(present)

    fun setRefreshHost(host: RefreshHost) = publish.refreshView.setHost(host)

    fun setTileAgentHost(host: TileAgentHost) {
        tiles.custom.tileAgentHost = host
    }

    override fun cardsOnScreen(cards: Set<CardKey>) = publish.refreshView.setCards(cards)

    override fun flightCallsign(number: String): String? = FlightTables.Bundled.callsign(number)

    override fun knownAirport(code: String): Boolean = FlightTables.Bundled.airport(code) != null

    fun setNetwork(network: Network) {
        if (this.network.getAndUpdate { network }?.handle != network.handle) media.networkChanged()
        delivery.setNetwork(network)
    }

    fun start() {
        delivery.activate()
        startCore()
    }

    private fun startCore() {
        if (move.phase.value == MovePhase.MOVED || started.getAndUpdate { true }) return
        env.scope.launch(env.dispatchers.default, CoroutineStart.UNDISPATCHED) {
            catchNonCancel({ e -> env.log.info("identity_start_failed", cause = e) }) { identity.start() }
        }
        env.scope.launch(env.dispatchers.default) { recordRemoval() }
        env.scope.launch(env.dispatchers.default) { identity.placeLinkedDevices(::roomGroups, rooms::retend) }
        pushTargets.start()
        delivery.start(passive = true)
        if (identity.state.value == IdentityState.NoAccount) {
            env.scope.launch(env.dispatchers.default) {
                starterCard.value = starterLayouts(DeviceId(ByteString.EMPTY)).firstOrNull()?.let { Card(layout = it) }
            }
        }
        publisher.start()
        media.start()
        publish.posts.start()
        rooms.start()
        cards.start()
        if (identity.state.value is IdentityState.Ready) {
            env.scope.launch(env.dispatchers.default) {
                catchNonCancel({ e -> env.log.info("own_device_listing_failed", cause = e) }) { listOwnDevice() }
            }
        }
        env.scope.launch(env.dispatchers.default) { group.writer.run() }
        env.scope.launch(env.dispatchers.default) { merge(identity.state.map { }, rooms.state.map { }).collect { group.writer.wake() } }
        env.scope.launch(env.dispatchers.default) { tileRecords.inherit() }
        feed.start()
        data.avatars.start()
        data.liveObjects.start()
        env.scope.launch(env.dispatchers.default) { data.repeatsDone.run() }
        data.roomForwards.start()
        stickers.start()
        publish.exchangeEnds.start()
        publish.exchangeTimer.start()
        val online = model.map { it.session == SessionState.Online }.distinctUntilChanged()
        data.rememberedJoins.start(online)
        env.scope.launch(env.dispatchers.default) { online.filter { it }.collect { resumeAccountCreation() } }
        publish.publicSources.start()
        publish.refreshScheduler.start()
        tiles.start()
        catalog.follow(model.map { it.session })
        launchOwnCardBack()
    }

    private fun roomGroups() = rooms.state.value.rooms.filterValues { !it.leaving }.keys.map { it.bytes }

    private suspend fun recordRemoval() {
        val why = combine(identity.state, stores.config.state, move.phase) { id, config, phase ->
            id.reasonToErase(holdsFiles(), config, phase)
        }.filterNotNull().first()
        editConfig { it.copy(removed = why.removal) }
    }

    private suspend fun arrive() = catchNonCancel({ e -> env.log.info("server_arrival_failed", cause = e) }) { move.arrive() }

    // Set only after the model holds the own card with values, so the roomless readings never empty the card first.
    private fun launchOwnCardBack() {
        env.scope.launch(env.dispatchers.default) {
            combine(data.shown, shownCards) { id, byRoom ->
                val account = (id as? IdentityState.Ready)?.account
                account != null && byRoom.values.any { it[account]?.elements.orEmpty().isNotEmpty() }
            }.collect { ownCardBack.value = it }
        }
    }

    suspend fun close() {
        if (closed.getAndUpdate { true }) return
        media.close()
        publish.posts.close()
        tiles.close()
        publisher.close()
        data.rememberedJoins.close()
        stickers.close()
        publish.exchangeEnds.close()
        publish.exchangeTimer.close()
        data.avatars.close()
        data.liveObjects.close()
        data.roomForwards.close()
        cards.close()
        delivery.close()
        rooms.close()
        identity.close()
        feed.close()
        val scopeJob = env.scope.coroutineContext.job
        if (currentCoroutineContext()[Job]?.isWithin(scopeJob) == true) scopeJob.cancel() else withContext(NonCancellable) { scopeJob.cancelAndJoin() }
        withContext(NonCancellable) { withTimeoutOrNull(flushOnClose) { stores.sync.flush() } }
        stores.close()
        catalog.close()
        shutDown(env.dispatchers.io, base.pool.under(base.http), base.http, base.mediaHttp)
    }

    suspend fun setPushTarget(provider: PushProvider, token: String) = pushTargets.set(provider, token)

    suspend fun clearPushTarget() = pushTargets.clear()

    // False when the wake ran out of time with something left to fetch or to send, so another one is worth its cost.
    suspend fun syncOnce(timeout: Duration): Boolean {
        if (move.phase.value == MovePhase.MOVED) return true
        val notifiedBefore = publish.posts.notifiedIds()
        startCore()
        val woke = env.clock.monotonic()
        val notified = delivery.syncOnce(timeout) {
            env.busy.awaitIdle()
            val items = media.itemsNow(publish.elementsNow())
            publish.posts.catchUp(items, (data.shown.value as? IdentityState.Ready)?.account, feed.syncedAt.value, notifiedBefore)
        }
        val left = timeout - (env.clock.monotonic() - woke)
        if (notified == null && withTimeoutOrNull(left) { delivery.awaitOnline() } == null) {
            return session.halted.value != null || identity.state.value !is IdentityState.Ready
        }
        val ids = notified.orEmpty().map { it.item.ref.id }
        val sent = coroutineScope {
            val read = async { withTimeoutOrNull(left) { delivery.awaitRetries() } ?: false }
            val objects = async { withTimeoutOrNull(left) { read.await().also { data.liveObjects.awaitSent() } } != null }
            val forwards = async { withTimeoutOrNull(left) { read.await().also { data.roomForwards.awaitSent() } } != null }
            withTimeoutOrNull(left) { media.awaitSettled(ids) }
            if (!objects.await()) env.log.info("sync_once_objects_unsent")
            if (!forwards.await()) env.log.info("sync_once_forwards_unsent")
            objects.await() && forwards.await() && read.await()
        }
        val pending = media.pending(ids)
        if (pending.isNotEmpty()) env.log.info("sync_once_media_pending", "media" to pending.size)
        return sent
    }

    override suspend fun editConfig(edit: (Config) -> Config) {
        stores.config.edit(edit)
    }

    override suspend fun createAccount(name: String) {
        if (name.isBlank()) throw ClientError.Failed("name_empty")
        move.staying { creation.create(name) }
        arrive()
    }

    private suspend fun resumeAccountCreation() = catchNonCancel({ e -> env.log.info("account_creation_not_resumed", cause = e) }) {
        if (move.staying { creation.resume() }) arrive()
    }

    private suspend fun listOwnDevice() {
        val device = (identity.state.value as? IdentityState.Ready)?.device ?: return
        accountData.listOwnDevice(
            fresence.content.v1.Device(
                device_id = device.bytes,
                name = platform.device.name.value,
                kind = platform.device.kind,
            ),
        )
    }

    override fun newDeviceCode(): Flow<String> = flow {
        val shown = identity.showNewDeviceCode()
        val offer = try {
            emit(shown.code.toText())
            identity.awaitOffer(shown)
        } catch (e: CancellationException) {
            withdraw(shown.code)
            throw e
        }
        env.scope.async(env.dispatchers.default) { completeLink(shown, offer) }.await()
    }.flowOn(env.dispatchers.default)

    private fun withdraw(code: ProvisionCode) {
        env.scope.launch(env.dispatchers.default) {
            catchNonCancel({ e -> env.log.info("device_code_not_withdrawn", cause = e) }) { identity.withdrawCode(code) }
        }
    }

    private suspend fun completeLink(shown: Shown, offer: Offer) {
        val linked = catchNonCancel({ e -> linkedDespite(e) }) {
            // A first account pass that lost to this link must not make its room in the joined account.
            identity.acceptOffer(shown, offer) { editConfig { it.copy(generated_name = "", chosen_name = "", chosen_set = 0) } }
        }
        if (!linked) return
        catchNonCancel({ e -> env.log.info("device_code_not_completed", cause = e) }) {
            identity.connect()
            listOwnDevice()
        }
    }

    private fun linkedDespite(failure: Exception): Boolean {
        env.log.info("device_code_not_completed", cause = failure)
        return identity.state.value is IdentityState.Ready || throw failure
    }

    override fun accountCode(): Flow<AccountCodeStep> = channelFlow {
        val shown = identity.showAccountCode()
        val confirmed = CompletableDeferred<Boolean>()
        var admission: Job? = null
        try {
            send(AccountCodeStep.Code(shown.code.toText()))
            val join = identity.awaitJoin(shown)
            val admit = env.scope.async(env.dispatchers.default, start = CoroutineStart.LAZY) {
                identity.admit(shown, join, ::joinRoomsWithNewDevice, stayingWhileAdding)
            }
            admission = admit
            send(AccountCodeStep.Request(linkCheck(shown.code, join.deviceKey)) { if (confirmed.complete(true)) admit.start() })
            val watching = launch { catchNonCancel({ e -> if (!confirmed.isCompleted) throw e }) { identity.watchCode(shown) } }
            confirmed.await()
            watching.cancel()
            admit.await()
        } finally {
            if (confirmed.complete(false)) {
                admission?.cancel()
                withdraw(shown.code)
            }
        }
    }.flowOn(env.dispatchers.default)

    override fun joinByCode(code: String): Flow<String> = flow {
        var posted: ProvisionCode? = null
        val confirmed = CompletableDeferred<Boolean>()
        var joining: Job? = null
        try {
            val request = identity.requestJoin(code) { posted = parseProvisionCode(code) }
            val join = env.scope.async(env.dispatchers.default) { completeJoin(request, confirmed) }
            joining = join
            emit(linkCheck(request.code, request.key.publicKey))
            join.await()
        } catch (e: CancellationException) {
            if (confirmed.complete(false)) {
                joining?.cancel()
                posted?.let(::withdraw)
            }
            throw e
        }
    }.flowOn(env.dispatchers.default)

    private suspend fun completeJoin(request: JoinRequest, confirmed: CompletableDeferred<Boolean>) {
        identity.completeJoin(request, { if (!confirmed.complete(true)) throw CancellationException() }) {
            editConfig { it.copy(generated_name = "", chosen_name = "", chosen_set = 0) }
        }
        catchNonCancel({ e -> env.log.info("device_code_not_completed", cause = e) }) {
            identity.connect()
            listOwnDevice()
        }
    }

    override fun linkCodeSide(code: String): LinkCodeSide {
        val parsed = parseProvisionCode(code)
        if (parsed.shownBy == Side.NEW) return LinkCodeSide.NewDevice
        if (parsed.server != base.origin) throw ClientError.InvalidCode("other_server")
        return LinkCodeSide.Account
    }

    override suspend fun addDevice(code: String) {
        // A code the account shows must not move this device to its server.
        if (parseProvisionCode(code).shownBy != Side.NEW) throw ClientError.InvalidCode(REASON_PROVISION_WRONG_SIDE)
        if (!move.movesForDeviceCode(code)) identity.addByNewCode(code, stayingWhileAdding, ::joinRoomsWithNewDevice)
    }

    private val stayingWhileAdding = Staying { move.staying(it) }

    // The device is in the account by now: a failure here is no failure of the linking.
    private suspend fun joinRoomsWithNewDevice() {
        catchNonCancel({ e -> env.log.info("new_device_not_in_rooms", cause = e) }) { rooms.refresh() }
    }

    override suspend fun useServer(address: String) = move.use(address)

    override suspend fun searchPlaces(query: String) = publish.publicSources.searchPlaces(query)

    override suspend fun revokeDevice(device: DeviceId) = env.confirmed { identity.revoke(device) }

    override suspend fun reconnectDevice(device: DeviceId) = rooms.readdToAccountGroup(device)

    override suspend fun deleteAccount() = env.confirmed {
        rooms.leaveAll(guard = null, dropJoins = data.rememberedJoins::left)
        identity.closeAccount()
    }

    override suspend fun deleteAccountOnceOnline(code: String?) = deletion.run(code?.let(identity::scannedAccountCode))

    override fun cancelAccountDeletion(): Boolean = deletion.cancel()

    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
        accountData.edit(basedOn, edit)
    }

    override suspend fun rename(name: String) = accountData.rename(name)

    override suspend fun pickStarterSet(index: Int) = creation.pickSet(index)

    override suspend fun retryPending(write: PendingWrite) {
        when (val target = write.target) {
            PendingTarget.Account, is PendingTarget.Sticker -> group.writer.sendAgain { targetOf(it) == target }
            is PendingTarget.Avatar, is PendingTarget.Media -> Unit
            is PendingTarget.Upload -> media.retry(target.id)
            is PendingTarget.Join -> data.rememberedJoins.retry(target.link)
        }
    }

    override suspend fun cancelPending(write: PendingWrite) {
        when (val target = write.target) {
            PendingTarget.Account, is PendingTarget.Sticker -> group.writer.discard { isShownAs(it, write) }
            is PendingTarget.Avatar -> Unit
            is PendingTarget.Upload -> media.cancel(target.id, orDelete = false)
            is PendingTarget.Join -> data.rememberedJoins.cancel(target.link)
            is PendingTarget.Media -> throw ClientError.NotAllowed("pending_not_cancellable")
        }
    }

    override suspend fun createRoom(name: String): RoomId = move.staying { rooms.create(name).also { cards.publish(it) } }
    override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String = rooms.invite(room, maxUses, ttl)
    override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = env.confirmed { rooms.revokeInvite(room, invite) }
    override fun previewInvite(link: String): InvitePreviewView = rooms.preview(link)
    override suspend fun join(link: String): JoinResult = if (move.movesForInvite(link)) JoinResult.Remembered else data.rememberedJoins.join(link)
    override suspend fun cancelJoin(link: String) = data.rememberedJoins.cancel(link)
    override suspend fun leave(room: RoomId) = env.confirmed {
        data.rememberedJoins.left(room)
        rooms.leave(room)
    }
    override suspend fun kick(room: RoomId, account: AccountId) = env.confirmed { rooms.kick(room, account) }
    override suspend fun setRoomName(room: RoomId, name: String) = rooms.setName(room, name)
    override suspend fun setAdmin(room: RoomId, account: AccountId, admin: Boolean) =
        env.confirmed { rooms.setRole(room, account, if (admin) Role.ADMIN else Role.MEMBER) }
    override suspend fun dismissRemoval(room: RoomId) = rooms.dismissRemoval(room)
    override suspend fun dismissRefusal(room: RoomId) = rooms.dismissRefusal(room)
    override suspend fun markNoticeRead(id: NoticeId) = delivery.notices.markRead(id)

    override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = stickers.stick(room, owner, sticker)
    override suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker =
        stickers.stick(room, owner, question) { media.askForPhoto(file, room, it) }
    override fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean) =
        publish.exchangeTimer.shownInFront(room, owner, id, viewfinder)
    override suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: LocalFile): UploadId {
        val now = model.value
        val asked = now.stickerStacks(room)[owner.takeIf { it == now.me?.account }]?.let { it.shown + it.waiting }?.find { it.sticker.id == id.bytes }
        val exchange = asked?.exchange ?: throw ClientError.NotFound("sticker")
        if (exchange.answer != null) throw ClientError.Failed(REASON_EXCHANGE_QUEUED)
        val endsAt = now.feed[room]?.find { it.author == asked.author && it.slot == id.bytes }?.noteEndsAt() ?: throw ClientError.NotFound("sticker")
        return media.answerWithPhoto(file, room, Answer(asked.author.bytes, id.bytes), MediaId(exchange.senderPhoto.media_id), endsAt)
    }
    override suspend fun peel(room: RoomId, id: StickerId) = stickers.peel(room, id)
    override suspend fun tear(room: RoomId, owner: AccountId, id: StickerId) = stickers.tear(room, owner, id) {
        publish.exchangeEnds.takeBack(room, it)
    }

    override suspend fun addIntegrationKey(provider: String, key: String) = data.integrationStore.add(provider, key)
    override suspend fun removeIntegrationKey(provider: String) = env.confirmed { data.integrationStore.remove(provider) }

    override suspend fun setAvatar(room: RoomId?, image: ByteString) {
        if (image.size > 0 && avatarOf(image) == null) throw ClientError.Failed("avatar_invalid")
        accountData.edit { content ->
            if (content.name_secret.size == 0) throw ClientError.Offline
            content.withAvatar(room, image)
        }
    }

    override suspend fun avatarPreview(path: String): ByteArray = data.avatars.preview(path)

    override suspend fun avatar(path: String, crop: CropRect): ByteArray = data.avatars.encode(path, crop)

    override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId =
        media.post(file, kind, rooms, ttl, notify, held = false)
    override suspend fun postHeld(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId =
        media.post(file, kind, rooms, ttl, notify, held = true)
    override suspend fun releaseUpload(id: UploadId) = media.releaseUpload(id)
    override suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean) = media.sendTrimmed(id, start, end, muted)
    override suspend fun retryUpload(id: UploadId) = media.retry(id)
    override suspend fun cancelUpload(id: UploadId) = media.cancel(id, orDelete = false)

    override suspend fun takeBackUpload(id: UploadId) = media.cancel(id, orDelete = true)
    override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = this.media.setRooms(media, rooms)
    override suspend fun deleteMedia(media: MediaId) = this.media.delete(media)
    override suspend fun notifyUpload(id: UploadId) = media.notifyUpload(id)
    override suspend fun openMedia(item: MediaRef): MediaBytes = MediaBytes(media.open(item))
    override fun mediaOnScreen(ids: Set<MediaId>) = media.onScreen(ids)
    override suspend fun openPack(code: String): Pack = catalog.openPack(code)
    override suspend fun feedback(): List<FeedbackReport> = catalog.feedback()
}

private fun Job.isWithin(ancestor: Job): Boolean = ancestor.children.any { it === this || isWithin(it) }
