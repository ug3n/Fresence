package app.fresence.client.contract

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.integrations.KeyAnswer
import app.fresence.client.integrations.KeyProvider
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.demo.DemoClock
import app.fresence.demo.SAMPLE_REJECTED_KEY
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoPackCode
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.IQAIR
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.stickerStacks
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.ClockTile
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Paper
import fresence.content.v1.Place
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.flow.first
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

val clockSet = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile())))
private val starterSets = listOf(Layout(), clockSet)

const val GOOD_KEY = "good-key-1234"
const val REJECTED_KEY = SAMPLE_REJECTED_KEY

fun note(text: String = "hi") = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 400, 150))))

private fun AppModel.mediaIds(room: RoomId): Set<MediaId> = media.items[room].orEmpty().map { it.ref.id }.toSet()

private object CoreStand {
    val harness: NextHarness by lazy {
        NextHarness(spreadSources = true).also {
            it.start()
            Runtime.getRuntime().addShutdownHook(Thread { it.close() })
        }
    }
}

class CoreBackend : Backend {
    private val harness = CoreStand.harness
    private val devices = mutableListOf<TestDevice>()
    private val avatarImage = checkNotNull(javaClass.getResource("/photos/avatar.webp")).readBytes()
    private val keyProviders = mapOf(
        IQAIR to KeyProvider({ key -> if (key == REJECTED_KEY) KeyAnswer.Rejected else KeyAnswer.Ok(Unit) }, callsPerMinute = 30),
    )

    private fun device(name: String): TestDevice = harness.device(
        name,
        keyProviders = keyProviders,
        trimmer = { clip, _, _, _, into -> clip.copyTo(into) },
        photos = PhotoEncoder { _, _, _, _, _ -> avatarImage },
        starterLayouts = { starterSets },
    ).also { devices += it }

    override val agentsShareAServer = true

    override fun agent(): Agent = device("Contract")

    override suspend fun scene(): Scene {
        val ann = device("Ann")
        ann.createAccount("Ann")
        val annId = checkNotNull(ann.awaitModel(SLOW) { it.me != null }.me).account
        val room = ann.createRoom("Home")
        ann.awaitModel(SLOW) { m -> m.rooms.any { it.id == room && !it.joining } }
        val bob = device("Bob")
        bob.createAccount("Bob")
        val bobId = checkNotNull(bob.awaitModel(SLOW) { it.me != null }.me).account
        bob.join(ann.invite(room, maxUses = 1, ttl = 1.hours))
        ann.awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.members.any { it.account == bobId } }
        bob.awaitModel(SLOW) { m -> m.rooms.any { it.id == room && !it.joining } }
        ann.awaitModel(SLOW) { m -> m.cards[room]?.get(bobId)?.sealed == false }
        return Scene(
            me = ann,
            room = room,
            friend = bobId,
            friendSticksOnMe = {
                val sticker = bob.stick(room, annId, note("from Bob"))
                ann.awaitModel(SLOW) { m -> m.stickerStacks(room)[annId]?.shown?.any { it.sticker.id == sticker.id } == true }
                room to StickerId(sticker.id)
            },
            recipientMedia = { until ->
                bob.awaitModel(SLOW) { m -> until(m.mediaIds(room)) }.mediaIds(room)
            },
        )
    }

    override fun timePasses(by: Duration) = Unit

    override fun holdUploads(on: Boolean) = harness.setOffline(on)

    override suspend fun publishPack(pack: Pack): String {
        val publisher = device("Publisher")
        publisher.createAccount("Publisher")
        return publisher.publishPack(pack)
    }

    override suspend fun close() {
        devices.forEach { it.stop() }
    }
}

class SampleBackend : Backend {
    private val agents = mutableListOf<Pair<SampleAgent, DemoClock>>()

    private fun build(initial: AppModel?): SampleAgent {
        val clock = DemoClock()
        val agent = if (initial == null) SampleAgent(clock) else SampleAgent(clock, initial, starterLayouts = { starterSets })
        return agent.also { agents += it to clock }
    }

    override val agentsShareAServer = false

    override fun agent(): Agent = build(AppModel.initial(Config()))

    override suspend fun scene(): Scene {
        val me = build(null)
        val account = checkNotNull(me.model.value.me).account
        return Scene(
            me = me,
            room = Sample.weekend,
            friend = Sample.maya,
            friendSticksOnMe = {
                val model = me.model.value
                val room = model.rooms.first { r -> model.stickerStacks(r.id)[account]?.shown?.isNotEmpty() == true }.id
                room to StickerId(model.stickerStacks(room).getValue(account).shown.first().sticker.id)
            },
            recipientMedia = { me.model.value.mediaIds(Sample.weekend) },
        )
    }

    override fun timePasses(by: Duration) = agents.forEach { (agent, _) -> agent.advance(by) }

    override fun holdUploads(on: Boolean) = agents.forEach { (agent, _) -> agent.uploadsHeld = on }

    override suspend fun publishPack(pack: Pack): String = demoPackCode(pack)

    override suspend fun close() = Unit
}
