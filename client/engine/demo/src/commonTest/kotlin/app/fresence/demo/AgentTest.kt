package app.fresence.demo

import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.ElementId
import app.fresence.model.JoinResult
import app.fresence.model.LocalFile
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.model.SessionState
import app.fresence.model.StickerId
import app.fresence.model.WidgetState
import app.fresence.model.isValid
import app.fresence.model.resolveCard
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTrouble
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.sceneFor
import app.fresence.model.stickerStacks
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.newcomer
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class AgentTest {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val model get() = agent.model.value

    @Test
    fun aPhoneDemoServesNoAgentSoItShowsNoAgentCommands() {
        assertNull(SampleAgent(clock, servesAgent = false).customTiles.tileAgentHost)
        assertNotNull(agent.customTiles.tileAgentHost)
    }

    @Test
    fun aRequestWithNoKindIsOpenUntilTheSampleAgentMakesATileOfIt() = runTest {
        val tiles = SampleAgent(clock, agentScope = backgroundScope).customTiles
        val id = tiles.newCustomTile()
        fun asked() = tiles.view.value.tiles.single { it.id == id }

        fun unnamed() = tiles.view.value.unnamed.map { it.id }

        tiles.ask(id, "something about tea", over = null, keepAs = "My card", makeup = CardMakeup.MIX)
        assertEquals(listOf(id), unnamed())
        assertEquals(emptyList(), tiles.view.value.tiles.filter { it.id == id })
        testScheduler.advanceTimeBy(3.seconds)
        assertEquals(emptyList(), unnamed())
        testScheduler.advanceTimeBy(3.seconds)

        assertEquals(listOf(1), asked().versions.map { it.number })
    }

    @Test
    fun anAskedTileWaitsIsWorkedOnAndComesBackAsAReadyTileThatSaysItIsTheDemo() = runTest {
        val demo = SampleAgent(clock, agentScope = backgroundScope)
        val id = demo.customTiles.newCustomTile()
        fun asked() = demo.customTiles.view.value.tiles.single { it.id == id }

        demo.customTiles.askForTile(id, "days until the trip")
        assertIs<TileWishView.Waiting>(asked().wish)
        testScheduler.advanceTimeBy(3.seconds)
        assertIs<TileWishView.Working>(asked().wish)
        testScheduler.advanceTimeBy(3.seconds)

        assertNull(asked().wish)
        assertEquals(listOf(1), asked().versions.map { it.number })
        assertEquals(READY_TILE_NOTE, asked().versions.single().note)
        val look = TileLook(id, 1, TileSize(2, 2), null, TileSetup())
        assertNotNull(demo.customTiles.tilePreview(flowOf(look)).first().scene)
    }

    @Test
    fun aDemoWithALinkedAgentMakesTheTileOfEachIdeaItOffers() = runTest {
        val tiles = SampleAgent(clock, agentScope = backgroundScope, servesAgent = false, agentConnected = true).customTiles
        assertEquals(TileAgentStatus.LISTENING, tiles.view.value.agent?.here)
        assertNull(tiles.tileAgentHost)

        val made = checkNotNull(tiles.view.first { it.ideas != null }.ideas).map { idea ->
            val id = tiles.newCustomTile()
            tiles.askForTile(id, idea.request)
            testScheduler.advanceTimeBy(6.seconds)
            val tile = tiles.view.value.tiles.single { it.id == id }
            assertTrue(tile.versions.single().note != READY_TILE_NOTE, idea.name)
            tiles.placeTile(TileLook(id, 1, TileSize(2, 2), null, TileSetup()), approvedLines = emptyList())
            assertNull(tiles.view.value.tiles.single { it.id == id }.trouble, idea.name)
            tile.name
        }

        assertEquals(listOf("GPU lava lamp", "Water", "Vacation countdown", "Review queue"), made)
    }

    @Test
    fun aDemoWithALinkedAgentSaysSoWhenItHasNoTileForTheRequest() = runTest {
        val tiles = SampleAgent(clock, agentScope = backgroundScope, servesAgent = false, agentConnected = true).customTiles
        val id = tiles.newCustomTile()

        tiles.askForTile(id, "a dragon")
        testScheduler.advanceTimeBy(6.seconds)

        assertEquals(READY_TILE_NOTE, tiles.view.value.tiles.single { it.id == id }.versions.single().note)
    }

    @Test
    fun aPlacedSampleTileSaysWhichVersionTheCardShows() = runTest {
        val look = TileLook("coffee", null, TileSize(2, 2), null, TileSetup())
        fun shown() = agent.customTiles.view.value.tiles.single { it.id == "coffee" }.onCard

        assertNull(shown())
        agent.customTiles.placeTile(look, approvedLines = emptyList())
        assertEquals(2, shown())
        agent.customTiles.placeTile(look.copy(version = 1), approvedLines = emptyList())
        assertEquals(1, shown())
        agent.customTiles.placeTile(look, approvedLines = emptyList())
        assertEquals(1, shown())
    }

    @Test
    fun aPlacedShellTileDrawsOnlyAfterItsLineIsApproved() = runTest {
        val look = TileLook("gpu", null, TileSize(4, 2), null, TileSetup())
        val line = agent.customTiles.tilePreview(flowOf(look.copy(version = 1))).first().unapproved.single()
        fun drawn() = model.cards.getValue(Sample.friends).getValue(Sample.me).elements.values.any { ElementId("tile_gpu") in it }

        agent.customTiles.placeTile(look.copy(version = 1), approvedLines = emptyList())
        assertIs<TileTrouble.AwaitsApproval>(agent.customTiles.view.value.tiles.single { it.id == "gpu" }.trouble)
        assertTrue(!drawn())

        agent.customTiles.approveTileLine("gpu", line)

        assertTrue(drawn())
    }

    @Test
    fun theCoffeeSitsOnTheOwnCardOnlyWhenTheDemoPlacesIt() = runTest {
        fun drawn() = model.cards.getValue(Sample.friends).getValue(Sample.me).elements.values.any { ElementId("tile_coffee") in it }
        fun placed() = model.cards.getValue(Sample.friends).getValue(Sample.me)
            .let { resolveCard(it.card, it.elements.keys, it.elements, clock.now()) }
            .detail.count { it.widget.scene != null && it.state is WidgetState.Shown }

        assertEquals(false to 0, drawn() to placed())
        agent.placeCoffee()

        assertEquals(true to 1, drawn() to placed())
        val scenes = model.cards.getValue(Sample.friends).getValue(Sample.me).elements.values.firstNotNullOf { it[ElementId("tile_coffee")]?.scene }
        assertEquals("cup", scenes.sceneFor(TileSize(4, 1))?.tap?.act)
        assertNotNull(agent.customTiles.actOnTile("coffee", "cup", null))
    }

    @Test
    fun editAccountReachesTheModelAndTheOwnCards() = runTest {
        agent.editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika K")) }

        assertEquals(8, model.me?.contentSeq)
        assertEquals("Nika K", model.cards.getValue(Sample.friends).getValue(Sample.me).card.name)
        assertEquals("Nika K", model.cards.getValue(Sample.office).getValue(Sample.me).card.name)
        assertEquals("Nika K", model.cards.getValue(Sample.weekend).getValue(Sample.me).card.name)
    }

    @Test
    fun aRoomsOwnCardSurvivesAMainCardEdit() = runTest {
        val own = model.me?.content?.room_cards?.getValue(Sample.weekend.bytes.hex())
        val before = model.cards.getValue(Sample.weekend).getValue(Sample.me).card.layout

        agent.editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika K", layout = Layout())) }

        assertEquals(own, model.me?.content?.room_cards?.getValue(Sample.weekend.bytes.hex()))
        assertEquals(before, model.cards.getValue(Sample.weekend).getValue(Sample.me).card.layout)
        assertEquals("Nika K", model.cards.getValue(Sample.weekend).getValue(Sample.me).card.name)
        assertEquals(Layout(), model.cards.getValue(Sample.office).getValue(Sample.me).card.layout)
    }

    @Test
    fun anEditThatChangesNothingKeepsTheSequence() = runTest {
        agent.editAccount(null) { it }

        assertEquals(7, model.me?.contentSeq)
    }

    @Test
    fun editConfigReachesTheModel() = runTest {
        agent.editConfig { it.copy(detect_dnd = false, players = listOf("vlc")) }

        assertEquals(listOf("vlc"), model.config.players)
        assertEquals(false, model.config.detect_dnd)
    }

    @Test
    fun theLiveItemsExpireWithTheClock() = runTest {
        val before = model.media.items.getValue(Sample.friends).size

        agent.advance(3.hours)
        assertEquals(before, model.media.items.getValue(Sample.friends).size)

        agent.advance(5.hours)
        assertTrue(model.media.items.getValue(Sample.friends).size < before)

        val card = model.cards.getValue(Sample.friends).getValue(Sample.me)
        val view = resolveCard(card.card, setOf(Sample.desktop, Sample.phone), card.elements, clock.now())
        val computer = assertIs<WidgetState.Shown>(view.row[1].state)
        assertTrue(computer.elements.getValue("cpu").stale)
    }

    @Test
    fun postAddsALiveItemToTheChosenRoomsOnly() = runTest {
        val before = model.media.items.getValue(Sample.weekend).size

        agent.post(LocalFile("/tmp/shot.jpg"), Kind.KIND_PHOTO, setOf(Sample.weekend), 2.hours, notify = true)

        val items = model.media.items.getValue(Sample.weekend)
        assertEquals(before + 1, items.size)
        val posted = items.first()
        assertEquals(Sample.me, posted.owner)
        assertEquals(clock.now() + 2.hours, posted.expiresAt)
        assertEquals(clock.now(), posted.notifyAt)
        assertTrue(model.media.items.getValue(Sample.friends).none { it.ref.id == posted.ref.id })
        val card = model.cards.getValue(Sample.weekend).getValue(Sample.me)
        assertTrue(card.elements.getValue(Sample.desktop).containsKey(ElementId("photo:" + posted.ref.id.bytes.hex())))
    }

    @Test
    fun aPostLeadsTheOwnPhotosTileAndLeavesWhenItExpires() = runTest {
        fun tile(): List<String> {
            val card = model.cards.getValue(Sample.friends).getValue(Sample.me)
            val view = resolveCard(card.card, setOf(Sample.desktop, Sample.phone), card.elements, clock.now())
            return assertIs<WidgetState.Shown>(view.detail.first { it.widget.photos != null }.state).elements.keys.toList()
        }
        val before = tile()

        agent.advance(5.seconds)
        agent.post(LocalFile("/tmp/shot.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false)

        val posted = model.media.items.getValue(Sample.friends).first()
        assertEquals("photo:" + posted.ref.id.bytes.hex(), tile().first())
        assertEquals(before.size + 1, tile().size)

        agent.advance(2.hours)
        assertTrue(tile().none { it == "photo:" + posted.ref.id.bytes.hex() })
    }

    @Test
    fun postIntoARoomStillWaitingForKeysIsRefused() = runTest {
        assertFailsWith<ClientError.NotAllowed> { agent.post(LocalFile("/x.jpg"), Kind.KIND_PHOTO, setOf(Sample.bookClub), 1.hours, false) }
    }

    @Test
    fun aPostedItemOpensToTheBytesOfASampleImage() = runTest {
        agent.post(LocalFile("/tmp/clip.mp4"), Kind.KIND_CLIP, setOf(Sample.friends), 1.hours, false)
        val item = model.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP && it.owner == Sample.me }

        val bytes = agent.openMedia(item.ref).source
        val buffer = okio.Buffer()
        bytes.read(buffer, 64)

        assertTrue(buffer.size > 0)
    }

    @Test
    fun aPostedClipPlaysTheRecordingNotASampleClip() = runTest {
        val recording = byteArrayOf(1, 2, 3)
        val demo = SampleAgent(clock, readFile = { path -> recording.takeIf { path == "blob:recording#t=0.0,2.0" } })
        demo.post(LocalFile("blob:recording#t=0.0,2.0"), Kind.KIND_CLIP, setOf(Sample.friends), 1.hours, false)
        val item = demo.model.value.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP && it.owner == Sample.me }

        val played = okio.Buffer()
        demo.openMedia(item.ref).source.read(played, 64)

        assertContentEquals(recording, played.readByteArray())
        demo.mediaOnScreen(setOf(item.ref.id))
        assertEquals("blob:recording#t=0.0,2.0", demo.model.first { item.ref.id in it.media.files }.media.files[item.ref.id])
    }

    @Test
    fun deletingAnOwnPostRemovesItAndAForeignOneIsRefused() = runTest {
        val mine = model.media.items.getValue(Sample.friends).first { it.owner == Sample.me }
        agent.deleteMedia(mine.ref.id)
        assertTrue(model.media.items.getValue(Sample.friends).none { it.ref.id == mine.ref.id })
        assertFailsWith<ClientError.NotFound> { agent.deleteMedia(mine.ref.id) }

        val friends = model.media.items.getValue(Sample.friends).first { it.owner == Sample.maya }
        assertFailsWith<ClientError.NotFound> { agent.deleteMedia(friends.ref.id) }
    }

    @Test
    fun uploadsRetryAndCancel() = runTest {
        agent.retryUpload(app.fresence.model.UploadId("up-failed"))
        assertIs<app.fresence.model.UploadStatus.Queued>(model.media.uploads.first { it.id.value == "up-failed" }.status)

        agent.cancelUpload(app.fresence.model.UploadId("up-queued"))
        assertTrue(model.media.uploads.none { it.id.value == "up-queued" })
        agent.cancelUpload(app.fresence.model.UploadId("up-queued"))
    }

    @Test
    fun roomManagementChangesTheModel() = runTest {
        val room = agent.createRoom("Climbing")
        assertEquals(setOf(Sample.me), model.cards.getValue(room).keys)

        agent.setRoomName(room, "Climbing club")
        assertEquals("Climbing club", model.rooms.last().name.value)

        agent.kick(Sample.friends, Sample.nora)
        val friends = model.rooms.first { it.id == Sample.friends }
        assertTrue(friends.members.none { it.account == Sample.nora })
        assertNull(model.cards.getValue(Sample.friends)[Sample.nora])

        agent.leave(Sample.weekend)
        assertTrue(model.rooms.none { it.id == Sample.weekend })
        assertNull(model.cards[Sample.weekend])
    }

    @Test
    fun everyMemberManagesARoomExceptRemovingHimself() = runTest {
        agent.kick(Sample.office, Sample.lena)
        assertTrue(model.rooms.first { it.id == Sample.office }.members.none { it.account == Sample.lena })
        agent.setRoomName(Sample.office, "Mine")
        assertEquals("Mine", model.rooms.first { it.id == Sample.office }.name.value)
        agent.invite(Sample.office, 1, 1.days)
        assertEquals("kick_self", assertFailsWith<ClientError.Failed> { agent.kick(Sample.office, Sample.me) }.reason)
    }

    @Test
    fun anInviteRoundTripsToAnotherDeviceAndTheNewcomerWaitsForKeys() = runTest {
        val link = agent.invite(Sample.friends, 3, 1.days)
        assertEquals(4, model.rooms.first().invites.size)
        val newcomerClock = DemoClock()
        val newcomer = OnboardingAgent(newcomerClock)
        newcomer.createAccount("Zed")

        val preview = newcomer.previewInvite(link)
        assertEquals("Friends", preview.roomName.value)
        assertEquals(Sample.ME_NAME, preview.inviterName.value)

        val room = (newcomer.join(link) as JoinResult.Joined).room
        assertEquals(Sample.friends, room)
        assertTrue(newcomer.model.value.rooms.single().joining)

        newcomer.advance(3.seconds)
        val joined = newcomer.model.value
        assertTrue(!joined.rooms.single().joining)
        val inviter = joined.rooms.single().members.first { it.account != joined.me!!.account }.account
        val card = joined.cards.getValue(room).getValue(inviter)
        val view = resolveCard(card.card, joined.people.getValue(inviter).devices.map { it.id }.toSet(), card.elements, newcomerClock.now())
        assertTrue(view.row.all { it.state is WidgetState.Shown })
    }

    @Test
    fun aRevokedOrGarbageInviteIsRefused() = runTest {
        val link = agent.invite(Sample.friends, 1, 1.days)
        val seq = model.rooms.first().invites.last().seq
        agent.revokeInvite(Sample.friends, seq)

        assertFailsWith<ClientError.NotFound> { agent.previewInvite(link) }
        assertFailsWith<ClientError.InvalidCode> { agent.previewInvite("https://fresence.example/join#not-an-invite") }
        assertFailsWith<ClientError.InvalidCode> { agent.previewInvite("") }
    }

    @Test
    fun aDeviceCodeAddsADeviceAndRevokingItRemovesIt() = runTest {
        val code = OnboardingAgent(DemoClock()).newDeviceCode().first()

        agent.addDevice(code)
        assertEquals(3, model.me?.devices?.size)
        assertEquals(3, model.me?.content?.devices?.size)

        val added = model.me?.devices?.last() ?: error("no device")
        agent.revokeDevice(added.id)
        assertEquals(2, model.me?.devices?.size)

        agent.revokeDevice(Sample.desktop)
        assertEquals(SessionState.Gone(app.fresence.model.GoneReason.DeviceRevoked), model.session)
        assertFailsWith<ClientError.Gone> { agent.createRoom("Nope") }
    }

    @Test
    fun aPackCodeRoundTripsAndGarbageIsRefused() = runTest {
        val pack = checkNotNull(model.me?.content?.packs?.first())

        val code = demoPackCode(pack)

        assertEquals(pack, OnboardingAgent(DemoClock()).openPack(code))
        assertFailsWith<ClientError.InvalidCode> { agent.openPack("!!") }
        assertFailsWith<ClientError.InvalidCode> { agent.openPack(demoPackCode(Pack())) }
    }

    @Test
    fun deletingTheAccountEndsTheSession() = runTest {
        agent.deleteAccount()

        assertEquals(SessionState.Gone(app.fresence.model.GoneReason.AccountDeletedHere), model.session)
        assertNull(model.me)
        assertTrue(model.rooms.isEmpty())
    }

    @Test
    fun theCatalogAnswersWithSampleFeedbackAndNoUpdater() = runTest {
        assertEquals(5, agent.feedback().size)
        assertNull(agent.updater)
    }

    private fun stackOf(account: app.fresence.model.AccountId) = model.stickerStacks(Sample.friends)[account]?.shown.orEmpty().map { it.sticker }

    private val note = Sticker(paper = Paper.PAPER_PINK, items = listOf(StickerItem(ink = Ink.INK_BLUE, text = StickerText("hey", 100, 400, 150))))

    @Test
    fun theSampleHasAFriendsStackOfThreeAndAnOwnStackOfTwo() {
        assertEquals(3, stackOf(Sample.theo).size)
        assertEquals(2, stackOf(Sample.me).size)
        assertTrue((stackOf(Sample.theo) + stackOf(Sample.me)).all { it.isValid() })
        assertNull(model.stickerStacks(Sample.office)[Sample.me])
    }

    @Test
    fun aStickerLandsOnTopOfTheFriendsStackSignedByMe() = runTest {
        val made = agent.stick(Sample.friends, Sample.theo, note)

        val top = stackOf(Sample.theo).last()
        assertEquals(made.id, top.id)
        assertEquals(Sample.me, model.stickerStacks(Sample.friends).getValue(Sample.theo).shown.last().author)
        assertEquals(4, stackOf(Sample.theo).size)
    }

    @Test
    fun noStickerOnOneselfOrOnAFullStack() = runTest {
        assertFailsWith<ClientError.NotAllowed> { agent.stick(Sample.friends, Sample.me, note) }
        repeat(STICKERS_PER_ROOM - 3) { agent.stick(Sample.friends, Sample.theo, note) }

        assertFailsWith<ClientError.Limit> { agent.stick(Sample.friends, Sample.theo, note) }
    }

    @Test
    fun aPeelLeavesTheNextStickerOnTop() = runTest {
        val top = stackOf(Sample.me).last()

        agent.peel(Sample.friends, StickerId(top.id))

        assertEquals(1, stackOf(Sample.me).size)
        assertTrue(stackOf(Sample.me).none { it.id == top.id })
    }

    @Test
    fun anAuthorCanTearOnlyTheirOwnTopSticker() = runTest {
        val existing = stackOf(Sample.theo).last()
        agent.tear(Sample.friends, Sample.theo, StickerId(existing.id))
        val foreign = stackOf(Sample.theo).last()
        assertFailsWith<ClientError.NotAllowed> { agent.tear(Sample.friends, Sample.theo, StickerId(foreign.id)) }
        val first = agent.stick(Sample.friends, Sample.theo, note)
        val second = agent.stick(Sample.friends, Sample.theo, note)
        assertFailsWith<ClientError.NotAllowed> { agent.tear(Sample.friends, Sample.theo, StickerId(first.id)) }

        agent.tear(Sample.friends, Sample.theo, StickerId(second.id))

        assertEquals(first.id, stackOf(Sample.theo).last().id)
        val own = stackOf(Sample.me).last()
        agent.tear(Sample.friends, Sample.me, StickerId(own.id))
        assertEquals(1, stackOf(Sample.me).size)
    }

    @Test
    fun aPostedPhotoShowsThePickedFileAndNotASample() = runTest {
        val picked = SampleAvatar.toByteArray()
        val agent = SampleAgent(clock, readFile = { path -> picked.takeIf { path == "blob:picked" } })
        val before = agent.model.value.media.items.getValue(Sample.friends).map { it.ref.id }.toSet()

        agent.post(LocalFile("blob:picked"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false)

        val posted = agent.model.value.media.items.getValue(Sample.friends).single { it.ref.id !in before }.ref
        assertEquals(SampleAvatar, agent.openMedia(posted).source.buffer().readByteString())
        agent.mediaOnScreen(setOf(posted.id))
        assertEquals("blob:picked", agent.model.first { posted.id in it.media.files }.media.files[posted.id])
    }

    @Test
    fun aPickedFileThatIsNoPictureIsRefused() = runTest {
        val agent = SampleAgent(clock, readFile = { "text".encodeToByteArray() })

        assertFailsWith<ClientError.Failed> { agent.post(LocalFile("blob:text"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false) }
    }

    @Test
    fun aDemoLeftOpenKeepsPeopleOnlineAndTheMusicPlaying() = runTest {
        fun widgets(account: AccountId) = model.cards.getValue(Sample.friends).getValue(account).let { card ->
            resolveCard(card.card, card.elements.keys, card.elements, clock.now()).row.map { it.state }.filterIsInstance<WidgetState.Shown>()
        }
        val people = model.people.values.filter { it.online == true && it.account in model.cards.getValue(Sample.friends) }.map { it.account } + Sample.me
        val offlineAtStart = people.associateWith { account -> widgets(account).map { it.offline } }

        repeat(1800) {
            agent.advance(1.seconds)
            agent.renewReports()
            val track = widgets(Sample.me).flatMap { it.elements.values }.firstNotNullOf { it.element.media }
            val played = clock.now() - track.position_at!!.toInstant() + track.position!!.toDuration()
            assertTrue(played <= track.length!!.toDuration(), "the track of ${track.length} is at $played")
        }

        assertEquals(offlineAtStart, people.associateWith { account -> widgets(account).map { it.offline } })
    }
}
