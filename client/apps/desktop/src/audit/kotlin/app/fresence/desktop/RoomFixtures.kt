package app.fresence.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.demo.demoPackCode
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.SessionState
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.model.toInstant
import app.fresence.ui.builtinSources
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.PackPreviewState
import app.fresence.ui.media.LastRoomConfirm
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostMenuContent
import app.fresence.ui.media.PostState
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.firstHomeOwn
import app.fresence.ui.onboarding.firstStarterLayout
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleBytes
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.Sharing
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.JoinState
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.settings.DevicesState
import app.fresence.ui.settings.SettingsState
import app.fresence.ui.status.StatusState
import fresence.content.v1.DeviceKind
import fresence.content.v1.Ink
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.lang.reflect.Proxy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

const val ROOM_NAME = "Lisbon trip"

internal object IdleSharing : Sharing {
    override suspend fun share(text: String, image: ImageBitmap) = Unit

    override fun share(text: String) = Unit
}

class RoomsHomeHolders(val rooms: RoomsState, val status: StatusState) : AutoCloseable {
    override fun close() {
        status.close()
        rooms.close()
    }
}

fun withoutRooms(model: AppModel): AppModel {
    val mine = model.cards.getValue(Sample.friends).getValue(Sample.me)
    return model.copy(
        rooms = emptyList(),
        cards = mapOf(Sample.friends to mapOf(Sample.me to mine)),
        people = emptyMap(),
        config = model.config.copy(samples_gone = false),
    )
}

fun withFirstHome(model: AppModel): AppModel {
    val layout = checkNotNull(runBlocking { firstStarterLayout(DeviceKind.DEVICE_KIND_PHONE.builtinSources(), Sample.phone) })
    return firstHomeOwn(withoutRooms(model), layout, DemoClock().now())
}

fun withFirstHomeBattery(model: AppModel): AppModel {
    val home = withFirstHome(model)
    val mine = home.cards.getValue(Sample.friends).getValue(Sample.me)
    val battery = mine.elements.mapValues { (_, byId) -> byId.filterKeys { it.value == "battery" } }.filterValues { it.isNotEmpty() }
    return home.copy(cards = home.cards + (Sample.friends to (home.cards.getValue(Sample.friends) + (Sample.me to mine.copy(elements = battery)))))
}

fun AppModel.onlyTheo(): AppModel = cardsOf(listOf(Sample.me, Sample.theo))

fun AppModel.pileRoom(): AppModel = cardsOf(listOf(Sample.me, Sample.theo, Sample.maya))

// The other members stay in the room as gone, so the notes they stuck on Theo still fold while their cards are not drawn.
fun AppModel.cardsOf(order: List<AccountId>): AppModel = copy(
    rooms = rooms.map { view ->
        if (view.id == Sample.friends) {
            val (drawn, hidden) = view.members.partition { it.account in order }
            view.copy(members = drawn.sortedBy { order.indexOf(it.account) } + hidden.map { it.copy(gone = true) })
        } else {
            view
        }
    },
)

fun stickerId(seed: Int): ByteString = ByteArray(STICKER_ID_BYTES) { (seed * 37 + it * 11).toByte() }.toByteString()

fun AppModel.theoStack(count: Int, words: String? = null): AppModel {
    val (onTheo, rest) = feed.getValue(Sample.friends).partition { it.content.note?.target == Sample.theo.bytes }
    val stack = List(count) { i ->
        val sticker = onTheo[i % onTheo.size].content.note?.sticker
        val written = words?.let { listOf(StickerItem(ink = Ink.INK_BLUE, text = StickerText(it, 120, 300, 180, 0))) }
        val worded = if (written == null || sticker == null) sticker else sticker.copy(items = written)
        onTheo[i % onTheo.size].withSticker(stickerId(i), seq = i + 1L, sticker = worded)
    }
    return copy(feed = feed + (Sample.friends to rest + stack))
}

fun FeedEntry.withSticker(id: ByteString, seq: Long, sticker: Sticker? = content.note?.sticker): FeedEntry {
    val note = checkNotNull(content.note)
    return copy(slot = id, seq = seq, firstSeq = seq, content = content.copy(note = note.copy(sticker = checkNotNull(sticker).copy(id = id))))
}

fun AppModel.named(account: AccountId, name: String): AppModel {
    val room = cards.getValue(Sample.friends)
    val member = room.getValue(account)
    return copy(cards = cards + (Sample.friends to (room + (account to member.copy(card = member.card.copy(name = name))))))
}

fun roomsHome(room: RoomId?, samplesAt: Duration = Duration.ZERO, edit: (AppModel) -> AppModel = { it }): (CoroutineScope) -> RoomsHomeHolders = {
    val clock = DemoClock()
    val agent = SampleAgent(clock, edit(sampleModel(clock.now())))
    val rooms = RoomsState(agent, clock, samplesElapsed = samplesAt, awaitedJoin = AwaitedJoin())
        .also { state -> room?.let(state::select) }
    RoomsHomeHolders(rooms, StatusState(agent, clock, TimeZone.UTC))
}

fun roomPageState(
    room: RoomId = Sample.friends,
    name: String? = ROOM_NAME,
    prepare: suspend (SampleAgent) -> Unit = {},
    setup: (RoomPageState) -> Unit = {},
): (CoroutineScope) -> RoomPageState = {
    val clock = DemoClock()
    val agent = SampleAgent(clock)
    if (name != null) runBlocking { agent.setRoomName(room, name) }
    runBlocking { prepare(agent) }
    RoomPageState(agent, room, clock).also(setup)
}

fun joinState(room: String, inviter: String, refusal: ClientError? = null): (CoroutineScope) -> JoinState = { scope ->
    val newcomer = OnboardingAgent(DemoClock())
    runBlocking { newcomer.createAccount("Nika") }
    val agent = if (refusal == null) {
        newcomer
    } else {
        object : Agent by newcomer {
            override suspend fun join(link: String) = throw refusal
        }
    }
    JoinState(agent, demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, room, inviter)).also { if (refusal != null) it.join() }
}

fun failedPackPreviewState(error: ClientError): (CoroutineScope) -> PackPreviewState = { scope ->
    val clock = DemoClock()
    val sample = SampleAgent(clock)
    val pack = checkNotNull(sample.model.value.me).content.packs.first { it.id == "coder" }
    val agent = object : Agent by sample {
        override suspend fun openPack(code: String) = throw error
    }
    PackPreviewState(agent, "fresence://pack/" + demoPackCode(pack), clock)
}

fun invalidJoinState(): (CoroutineScope) -> JoinState = { JoinState(OnboardingAgent(DemoClock()), "see you at 8") }

val EditorSources = listOf("battery", "window")

const val SETTINGS_VERSION = "0.9.0"

private object IdleUpdater : Updater {
    override val download = MutableStateFlow<UpdateDownload?>(null)

    override suspend fun update(): String = error("not in a render")
}

private class StageAgent(session: SessionState) : Agent by unusedAgent() {
    override val updater: Updater = IdleUpdater
    override val model = MutableStateFlow(AppModel.initial(Config()).copy(session = session))
}

private fun unusedAgent(): Agent = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, _ ->
    error("a stage fixture does not call Agent.${method.name}")
} as Agent

fun stageAgent(session: SessionState): Agent = StageAgent(session)

private val PostsOnDiskWithin = 30.seconds

fun SampleAgent.withPostsOnDisk(): SampleAgent = also { agent ->
    val posts = agent.model.value.media.items.values.flatten().map { it.ref.id }.toSet()
    agent.mediaOnScreen(posts)
    runBlocking { withTimeout(PostsOnDiskWithin) { agent.model.first { model -> posts.all { it in model.media.files } } } }
}

fun editorState(room: RoomId?, sources: List<String> = EditorSources): (CoroutineScope) -> EditorState = { scope ->
    EditorState(SampleAgent(DemoClock()).withPostsOnDisk(), sources, room)
}

fun packPreviewState(missing: Set<String> = emptySet()): (CoroutineScope) -> PackPreviewState = { scope ->
    val clock = DemoClock()
    val original = sampleModel(clock.now())
    val me = checkNotNull(original.me)
    val pack = me.content.packs.first { it.id == "coder" }
    val recipient = original.copy(
        cards = original.cards.mapValues { (_, members) ->
            members.mapValues { (account, member) ->
                if (account != me.account) {
                    member
                } else {
                    member.copy(
                        elements = member.elements.mapValues { (_, elements) -> elements.filterKeys { it.value !in missing } },
                    )
                }
            }
        },
    )
    PackPreviewState(SampleAgent(clock, recipient), "fresence://pack/" + demoPackCode(pack), clock)
}

fun settingsState(): (CoroutineScope) -> SettingsState = { scope -> SettingsState(SampleAgent(DemoClock()), SETTINGS_VERSION) }

fun devicesState(edit: (AppModel) -> AppModel = { it }): (CoroutineScope) -> DevicesState = { scope ->
    val clock = DemoClock()
    DevicesState(SampleAgent(clock, edit(sampleModel(clock.now()))))
}

private const val LAPTOP_SEED = 77
private val LaptopAway = 26.hours

fun withOfflineLaptop(model: AppModel): AppModel {
    val me = checkNotNull(model.me)
    val laptop = DeviceId(sampleBytes(LAPTOP_SEED))
    val seen = java.time.Instant.ofEpochSecond((DEMO_START - LaptopAway).epochSeconds)
    val card = model.cards.getValue(Sample.friends).getValue(me.account)
    val stale = card.elements.getValue(Sample.phone).mapValues { (_, element) -> element.copy(observed_at = seen) }
    val mine = card.copy(elements = card.elements + (laptop to stale))
    val cards = model.cards + (Sample.friends to (model.cards.getValue(Sample.friends) + (me.account to mine)))
    return model.copy(me = me.copy(devices = me.devices + DeviceView(laptop, DeviceName("Old laptop"), DeviceKind.DEVICE_KIND_LAPTOP)), cards = cards)
}

class PostHolders(val post: PostState, val outbox: OutboxState, val agent: Agent)

private fun withMorePosts(items: Map<RoomId, List<MediaItem>>, me: AccountId?, count: Int): Map<RoomId, List<MediaItem>> {
    val mine = items.getValue(Sample.friends).first { it.owner == me }
    val more = (1..count).map { n ->
        val id = MediaId(mine.ref.id.bytes.toByteArray().also { it[0] = (it[0] + n).toByte() }.toByteString())
        mine.copy(ref = mine.ref.copy(id = id), postedAt = mine.postedAt?.minus(n.hours), expiresAt = mine.expiresAt + n.hours)
    }
    return items + (Sample.friends to items.getValue(Sample.friends) + more)
}

private fun withMorePostCards(model: AppModel, count: Int): AppModel {
    val me = checkNotNull(model.me).account
    val card = model.cards.getValue(Sample.friends).getValue(me)
    val (device, own) = card.elements.entries.first { (_, byId) -> byId.values.any { it.photo != null } }
    val (id, element) = own.entries.first { it.value.photo != null }
    val photo = checkNotNull(element.photo)
    val more = (1..count).associate { n ->
        val mediaId = photo.media_id.toByteArray().also { it[0] = (it[0] + n).toByte() }.toByteString()
        val hours = n * SECONDS_PER_HOUR
        ElementId("${id.value}-more$n") to element.copy(
            id = "photo:${mediaId.hex()}",
            photo = photo.copy(media_id = mediaId, posted_at = photo.posted_at?.minusSeconds(hours), expires_at = photo.expires_at?.plusSeconds(hours)),
        )
    }

    @Suppress("ktlint:standard:max-line-length")
    val cards =
        model.cards + (Sample.friends to (model.cards.getValue(Sample.friends) + (me to card.copy(elements = card.elements + (device to (own + more))))))
    return model.copy(cards = cards)
}

private const val SECONDS_PER_HOUR = 3600L

fun postHolders(
    platform: Platform,
    withPosts: Boolean = true,
    withUploads: Boolean = true,
    morePosts: Int = 0,
    through: (Agent) -> Agent = { it },
): (CoroutineScope) -> PostHolders = { scope ->
    val clock = DemoClock()
    val base = sampleModel(clock.now())
    val seeded = if (withPosts && morePosts > 0) withMorePostCards(base, morePosts) else base
    val model = seeded.copy(
        media = seeded.media.copy(
            items = if (!withPosts) {
                emptyMap()
            } else if (morePosts > 0) {
                withMorePosts(base.media.items, base.me?.account, morePosts)
            } else {
                base.media.items
            },
            uploads = if (withPosts && withUploads) base.media.uploads else emptyList(),
        ),
    )
    val agent = SampleAgent(clock, model)
    runBlocking {
        agent.setRoomName(Sample.friends, ROOM_NAME)
        agent.setRoomName(Sample.weekend, "Saturday football and beers")
    }
    PostHolders(PostState(through(agent), Sample.friends, clock, platform.photoSources), OutboxState(through(agent)), through(agent))
}

fun mayasNewestPhoto(): MediaTarget {
    val photo = sampleModel(DemoClock().now()).cards.getValue(Sample.friends).getValue(Sample.maya).elements.values
        .flatMap { it.values }
        .filter { it.photo != null }
        .maxBy { it.photo?.posted_at?.toInstant() ?: error("photo without a time") }
    return MediaTarget(Sample.friends, Sample.maya, MediaId(photo.id.substringAfter(':').decodeHex()))
}

@Composable
fun PostMenuSheet(holders: PostHolders, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp), contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { PostMenuContent(holders.post, holders.outbox) }
    }
    LastRoomConfirm(holders.post)
}
