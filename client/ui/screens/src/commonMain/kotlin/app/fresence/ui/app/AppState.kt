package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.media.LogError
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.GoneReason
import app.fresence.model.LinkCodeSide
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.SessionState
import app.fresence.model.UpdateDownload
import app.fresence.model.isDeviceLink
import app.fresence.ui.LinkedCardCeiling
import app.fresence.ui.cameByCode
import app.fresence.ui.canLeaveForLinking
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.connection.TroubleGrace
import app.fresence.ui.editor.isPackLink
import app.fresence.ui.gone
import app.fresence.ui.keepsTheAccountItLeaves
import app.fresence.ui.leavesForGood
import app.fresence.ui.leavingToLink
import app.fresence.ui.linkedAccountLoaded
import app.fresence.ui.media.PostLine
import app.fresence.ui.media.PostRequest
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.model.TileAskRequest
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.LinkLeave
import app.fresence.ui.onboarding.roomsLostByLeaving
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.room.sticker.decodedPhoto
import app.fresence.ui.room.sticker.exchangeFaces
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Runner
import app.fresence.uikit.attempt
import app.fresence.uikit.resources.loadString
import fresence.local.v1.RemovalReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import kotlin.random.Random

sealed interface AppStage {
    // name: empty while the first launch makes the account.
    data class Home(val name: String) : AppStage

    // From the click that asks for a code until this device has the account another device added it to.
    data object Linking : AppStage

    data class UpdateRequired(val current: String, val needed: String, val update: UpdateAction) : AppStage

    data class SignedOut(val why: GoneReason) : AppStage
}

sealed interface UpdateAction {
    // No updater on this build: the store or the package manager updates the app.
    data object Unavailable : UpdateAction

    data object Ready : UpdateAction

    data class Running(val download: UpdateDownload?) : UpdateAction

    data object Failed : UpdateAction
}

private enum class UpdateRun { Idle, Running, Failed }

// A link from outside: https://<host>/join#..., fresence://join#..., a pack link (isPackLink) or a new device's code
// (isDeviceLink).
sealed interface IncomingLink {
    val text: String

    data class Invite(override val text: String) : IncomingLink

    data class Pack(override val text: String) : IncomingLink

    data class Device(override val text: String) : IncomingLink
}

private val BareInvites = setOf("fresence://join", "https://fresence.ug3n.com/join")

// Windows hands fresence://join#... over as fresence://join/#...
private fun String.withoutSlashBeforeFragment() = replace("/#", "#")

fun incomingLinkOf(text: String): IncomingLink? {
    val link = text.trim().withoutSlashBeforeFragment()
    return when {
        isPackLink(link) -> IncomingLink.Pack(link)
        "/join#" in link || link.trimEnd('/') in BareInvites -> IncomingLink.Invite(link)
        isDeviceLink(link) -> IncomingLink.Device(link)
        else -> null
    }
}

// The stage of the whole app from the session and the identity. The platform builds one per agent and closes it
// with the agent, so it outlives rotation and windows. onStartOver drops the gone account and builds the next agent.
class AppState(
    val agent: Agent,
    val version: String,
    private val actions: CoroutineScope,
    val devPage: (@Composable () -> Unit)? = null,
    // The host hands every AppState of the process the same one: a code outlives the account left for it.
    val linkCarry: LinkCarry = LinkCarry(),
    private val ownSeenMedia: SeenMedia? = null,
    sampleExchanges: StateFlow<Map<ByteString, ExchangeFace>> = MutableStateFlow(emptyMap()),
    decodePhoto: ((ByteArray) -> ImageBitmap?)? = null,
    private val onStartOver: suspend () -> Unit,
) {
    fun seenMediaOr(platform: SeenMedia?): SeenMedia? = ownSeenMedia ?: platform

    private val faces = MutableStateFlow(sampleExchanges.value)
    val exchanges: StateFlow<Map<ByteString, ExchangeFace>> = faces
    private val facesFollowing: Job = actions.launch {
        val sent = exchangeFaces(agent.model) { agent.decodedPhoto(it, decodePhoto) }
        combine(sent, sampleExchanges) { real, samples -> real + samples }.collect { faces.value = it }
    }

    private val run = MutableStateFlow(UpdateRun.Idle)
    private val download: StateFlow<UpdateDownload?> = agent.updater?.download ?: MutableStateFlow(null)

    private val keptTheLeftAccount = agent.model.value.keptTheLeftAccount()

    var ui: AppStage by mutableStateOf(
        stageOf(
            agent.model.value.stageInput(linkCarry.leave).let { if (keptTheLeftAccount) it.copy(awaitsLink = false) else it },
            UpdateRun.Idle,
            download.value,
        ),
    )
        private set

    private val following: Job = actions.launch {
        if (keptTheLeftAccount) attempt { endLinking() }
        val session = combine(agent.model.filterNot { it.erasing }, linkCarry.leaves, AppModel::stageInput).distinctUntilChanged()
        combine(session, run, download, ::stageOf).distinctUntilChanged().collect { ui = it }
    }

    var hasAccount: Boolean by mutableStateOf(agent.model.value.me != null)
        private set

    val linking: Boolean get() = ui == AppStage.Linking

    var leavingAccount: Boolean by mutableStateOf(agent.model.value.leavesForGood())
        private set

    var leaveStep: AccountLeaving? by mutableStateOf(agent.model.value.leavingToLink())
        private set

    var canLinkThisDevice: Boolean by mutableStateOf(agent.model.value.canLeaveForLinking())
        private set

    private val account: Job = actions.launch {
        agent.model.collect {
            hasAccount = it.me != null
            leavingAccount = it.leavesForGood()
            leaveStep = it.leavingToLink()
            canLinkThisDevice = it.canLeaveForLinking()
        }
    }

    var seasonOff: Boolean by mutableStateOf(agent.model.value.config.season_off)
        private set

    private val configFollowing: Job = actions.launch {
        agent.model.map { it.config.season_off }.distinctUntilChanged().collect { off ->
            seasonOff = off
        }
    }

    // The account this device closed to show a code, or left to move to another server, is dropped for the next agent.
    private val startingOver: Job = actions.launch {
        val left = agent.model.first { (it.session is SessionState.Gone && it.config.linking) || it.serverMoved || it.erasing }
        // The next agent of a linking device has no account: a kept removal would sign it out and start over again.
        if (left.config.linking) forgetRemoval()
        actions.launch { onStartOver() }
    }

    private suspend fun forgetRemoval() {
        agent.editConfig { it.copy(removed = RemovalReason.REMOVAL_REASON_UNSPECIFIED) }
    }

    private val linkWait: Job = actions.launch {
        agent.model.first { it.config.linking && it.me?.cameByCode() == true }
        // The example friends are for a new account, and this one's rooms and cards are read after its home opens.
        agent.editConfig { it.copy(samples_gone = true) }
        withTimeoutOrNull(LinkedCardCeiling) { awaitLinkedCardOrLastingTrouble() }
        endLinking()
    }

    private suspend fun awaitLinkedCardOrLastingTrouble() {
        do {
            val model = agent.model.first { it.linkedAccountLoaded() || it.connection.lost() }
            if (model.linkedAccountLoaded()) return
            val recovered = withTimeoutOrNull(TroubleGrace) {
                agent.model.first { it.linkedAccountLoaded() || !it.connection.lost() }
            }
        } while (recovered != null)
    }

    var watching: MediaTarget? by mutableStateOf(null)
        private set

    val awaitedJoin = AwaitedJoin()

    fun watch(target: MediaTarget) {
        awaitedJoin.end()
        watching = target
    }

    fun watched() {
        watching = null
    }

    val posts = PostLine()
    val posting: PostRequest? get() = posts.head

    suspend fun collectPosts(requests: Flow<PostRequest>, picker: MediaPicker?, runner: Runner) {
        val arrived = picker?.let { merge(it.taken, it.recovered).map(PostRequest::Share) } ?: emptyFlow()
        merge(requests, arrived).collect { request ->
            val refused = request.refused
            if (refused == null || !cannotCarry()) return@collect preparePost(request)
            val answer = ClipAnswer.refused(refused.notice)
            runner.tell(loadString(answer.text), NoticeKind.ERROR, answer.hold)
        }
    }

    // A refusal is only a message: waiting media keeps its slot, and with no room there is nothing to say it from.
    private fun cannotCarry() = posting != null || agent.model.value.rooms.isEmpty()

    fun preparePost(request: PostRequest) {
        awaitedJoin.end()
        posts.add(request)
    }

    var incoming: IncomingLink? by mutableStateOf(null)
        private set

    fun open(link: IncomingLink) {
        awaitedJoin.end()
        if (link is IncomingLink.Device && !addsNewDevice(link.text)) {
            incoming = null
            leaveAsked = emptyList()
            linkCarry.bring(link.text)
        } else {
            incoming = link
        }
    }

    fun pasted(text: String, invite: (String) -> Unit) {
        val link = incomingLinkOf(text)
        if (link is IncomingLink.Device) return open(link)
        if (hasAccount) invite(text) else open(IncomingLink.Invite(text.trim()))
    }

    private fun addsNewDevice(code: String): Boolean {
        if (linkShown || agent.model.value.me == null) return false
        return try {
            agent.linkCodeSide(code) == LinkCodeSide.NewDevice
        } catch (_: ClientError.InvalidCode) {
            false
        }
    }

    fun opened() {
        incoming = null
    }

    private val toShow = Channel<RoomId?>(Channel.CONFLATED)

    /** Null is home with the room it had. */
    val roomsToShow: Flow<RoomId?> = toShow.receiveAsFlow()

    fun show(room: RoomId) {
        toShow.trySend(room)
    }

    private val toAsk = Channel<TileAskRequest>(Channel.CONFLATED)
    val tilesToAsk: Flow<TileAskRequest> = toAsk.receiveAsFlow()

    fun ask(request: TileAskRequest) {
        awaitedJoin.end()
        toShow.trySend(null)
        toAsk.trySend(request)
    }

    var serverPicking: Long? by mutableStateOf(null)
        private set

    fun pickServer() {
        if (serverPicking == null) serverPicking = Random.nextLong()
    }

    fun serverPicked() {
        serverPicking = null
    }

    val linkShown: Boolean get() = linking || linkCarry.open

    var leaveAsked: List<RoomName> by mutableStateOf(emptyList())
        private set

    suspend fun startLinking(scans: Boolean, logWarn: LogError) {
        val running = linkCarry.leave
        if (running != null && running.code.isEmpty() && running.rooms.isNotEmpty()) {
            leaveAsked = running.rooms
            return
        }
        if (scans || running != null) return openLink()
        val rooms = agent.roomsLostByLeaving()
        if (rooms.isNotEmpty()) {
            leaveAsked = rooms.map { it.name }
        } else {
            openLink()
            leaveAndLink(logWarn)
        }
    }

    // A device that made its account at launch closes it before it shows a code to join another account.
    suspend fun leaveAndLink(logWarn: LogError) {
        if (linkCarry.leave != null) return
        try {
            linkCarry.leaving(agent, LinkLeave(leaveAsked), logWarn)
        } finally {
            leaveAsked = emptyList()
        }
    }

    // Takes the surfaces away and nothing else: an account already being left goes on.
    fun keepRooms() {
        leaveAsked = emptyList()
    }

    fun cancelLeaving() {
        if (!agent.cancelAccountDeletion()) return
        leaveAsked = emptyList()
        linkCarry.open = false
    }

    private fun openLink() {
        linkCarry.brought = false
        linkCarry.open = true
    }

    suspend fun stopLinking() {
        if (agent.model.value.leavesForGood()) return
        linkCarry.open = false
        linkCarry.arrived.value = null
        if (linkCarry.leave == null) endLinking()
    }

    private suspend fun endLinking() {
        agent.editConfig { if (linkCarry.leave == null) it.copy(linking = false) else it }
    }

    fun update() {
        val updater = agent.updater ?: return
        if (run.value == UpdateRun.Running) return
        run.value = UpdateRun.Running
        actions.launch {
            val outcome = attempt { updater.update() }
            run.value = if (outcome.isSuccess) UpdateRun.Idle else UpdateRun.Failed
        }
    }

    fun startOver() {
        if (ui !is AppStage.SignedOut) return
        actions.launch {
            forgetRemoval()
            onStartOver()
        }
    }

    fun close() {
        following.cancel()
        account.cancel()
        configFollowing.cancel()
        startingOver.cancel()
        linkWait.cancel()
        facesFollowing.cancel()
    }

    private fun stageOf(input: StageInput, running: UpdateRun, received: UpdateDownload?): AppStage = when (val session = input.session) {
        is SessionState.UpgradeRequired -> AppStage.UpdateRequired(version, session.minVersion, updateAction(running, received))
        is SessionState.Gone -> if (input.awaitsLink) AppStage.Linking else AppStage.SignedOut(session.why)
        else -> if (input.awaitsLink) AppStage.Linking else AppStage.Home(input.name.orEmpty())
    }

    private fun updateAction(running: UpdateRun, received: UpdateDownload?): UpdateAction = when {
        agent.updater == null -> UpdateAction.Unavailable
        running == UpdateRun.Running || received != null -> UpdateAction.Running(received)
        running == UpdateRun.Failed -> UpdateAction.Failed
        else -> UpdateAction.Ready
    }
}

private data class StageInput(val session: SessionState, val name: String?, val awaitsLink: Boolean)

private fun AppModel.stageInput(leave: LinkLeave?): StageInput {
    val stillHere = leave != null && me != null && !gone
    return StageInput(
        session,
        name = me?.let { it.content.main_card?.name.orEmpty() },
        awaitsLink = config.linking && !linkedAccountLoaded() && !stillHere && !keepsTheAccountItLeaves(),
    )
}

private fun AppModel.keptTheLeftAccount() = config.linking && me?.cameByCode() == false

private fun Connection.lost() = this == Connection.NoNetwork || this is Connection.ServerDown

internal val PostRequest.refused: TakenMedia.Rejected? get() = (this as? PostRequest.Share)?.media as? TakenMedia.Rejected
