package app.fresence.client

import app.fresence.client.delivery.DeliveryState
import app.fresence.client.delivery.StreamPolicy
import app.fresence.client.delivery.feed.FeedView
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.RoomsState
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.server.MovePhase
import app.fresence.model.CatalogState
import app.fresence.model.MediaKind
import app.fresence.model.MediaState
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import fresence.local.v1.Config
import fresence.local.v1.Outbox
import fresence.local.v1.PendingUpload
import fresence.local.v1.SyncCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val ROOM = RoomId("home".encodeUtf8())

private fun viewsOf(box: Outbox) = box.uploads.map { UploadView(UploadId(it.id), MediaKind.KIND_PHOTO, setOf(ROOM), UploadStatus.Queued) }

class ModelUploadRowsTest {
    private val queued = Outbox(uploads = listOf(PendingUpload(id = "a", kind = MediaKind.KIND_PHOTO, rooms = listOf(ROOM.bytes))))

    @Test
    fun anUploadThatLeftTheOutboxHasNoRowWhileTheMediaStateStillListsIt() = runTest {
        val outbox = MutableStateFlow(queued)
        val model = modelOf(outbox, MediaState(uploads = viewsOf(queued)))
        assertEquals(1, model.value.pending.size)

        outbox.value = Outbox()
        runCurrent()

        assertEquals(emptyList(), model.value.pending)
        assertEquals(emptyList(), model.value.media.uploads)
    }

    @Test
    fun anUploadHasItsRowBeforeTheMediaStateListsIt() = runTest {
        val outbox = MutableStateFlow(Outbox())
        val model = modelOf(outbox, MediaState())

        outbox.value = queued
        runCurrent()

        assertEquals(1, model.value.pending.size)
        assertEquals(1, model.value.media.uploads.size)
    }

    @Test
    fun aRowFollowsItsUploadWhileTheMediaStateSaysNothingNew() = runTest {
        val sent = MutableStateFlow(5L)
        val model = modelOf(MutableStateFlow(queued), MediaState(), sent) { box ->
            viewsOf(box).map { it.copy(status = UploadStatus.Uploading(sent.value, 10)) }
        }

        sent.value = 10
        runCurrent()

        assertEquals(UploadStatus.Uploading(10, 10), model.value.media.uploads.single().status)
    }

    private fun TestScope.modelOf(
        outbox: MutableStateFlow<Outbox>,
        media: MediaState,
        step: StateFlow<*> = MutableStateFlow(0),
        uploadsOf: (Outbox) -> List<UploadView> = ::viewsOf,
    ) = ModelAssembly(
        env = CoreEnv(backgroundScope, CoreDispatchers.Default, TestClock(testScheduler), RecordingLogger()),
        origin = "https://fresence.test",
        streamPolicy = StreamPolicy.Always,
        config = MutableStateFlow(Config()),
        outbox = outbox,
        sync = MutableStateFlow(SyncCache()),
        shown = MutableStateFlow(IdentityState.NoAccount),
        forks = MutableStateFlow(emptySet()),
        halted = MutableStateFlow(null),
        rooms = MutableStateFlow(RoomsState()),
        rememberedJoins = MutableStateFlow(emptyList()),
        movePhase = MutableStateFlow(MovePhase.STAYING),
        delivery = MutableStateFlow(DeliveryState()),
        feed = MutableStateFlow(FeedView(emptyMap(), emptyList(), emptyMap())),
        cards = MutableStateFlow(emptyMap()),
        media = MutableStateFlow(media),
        uploadsOf = uploadsOf,
        uploadSteps = listOf(step),
        sendingOp = MutableStateFlow(null),
        catalog = MutableStateFlow(CatalogState()),
        roomless = MutableStateFlow(emptyMap()),
        roomlessBehind = MutableStateFlow(emptySet()),
        readingsElsewhere = MutableStateFlow(emptyMap()),
        unpublished = MutableStateFlow(emptySet()),
        ownSections = { emptyMap() },
        sectionsElsewhere = { emptyList() },
        acceptedSections = MutableStateFlow(emptyMap()),
        firstTries = MutableStateFlow(emptySet()),
        fullGroups = MutableStateFlow(emptyMap()),
        network = MutableStateFlow(null),
        pushed = MutableStateFlow(emptyMap()),
        accountLeaving = MutableStateFlow(null),
        holdsFiles = { false },
        serverNow = { Instant.fromEpochSeconds(0) },
    ).model
}
