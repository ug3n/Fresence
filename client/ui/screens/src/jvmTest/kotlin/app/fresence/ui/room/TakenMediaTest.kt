package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.resources.tile_sample
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostLine
import app.fresence.ui.media.PostRequest
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_open_failed
import app.fresence.ui.resources.media_add
import app.fresence.ui.resources.photo_send
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes

private val Now = Instant.parse("2026-10-12T12:00:00Z")

private const val PickedVideo = "content://media/picker/trip"
private const val LAYER = "layer"

private class OpenedVideos : ClipMaker {
    val opened = mutableListOf<String>()
    var unreadable = false

    override suspend fun open(file: String): VideoFile? {
        opened += file
        return if (unreadable) null else VideoFile(file, 38.seconds, 1080, 1920)
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = use(video.file)
}

private class SharingPlatform : BarePlatform() {
    val taken = MutableSharedFlow<TakenMedia>(extraBufferCapacity = 1)
    val recovered = MutableSharedFlow<TakenMedia>(extraBufferCapacity = 1)
    override val mediaPicker = object : MediaPicker {
        override val takesDrops = false
        override val taken: Flow<TakenMedia> get() = this@SharingPlatform.taken
        override val recovered: Flow<TakenMedia> get() = this@SharingPlatform.recovered

        override suspend fun pick(): TakenMedia? = null
    }
    override val clipMaker = OpenedVideos()
}

@OptIn(ExperimentalTestApi::class)
class TakenMediaTest : MainClockTest() {
    private val clock = DemoClock(Now)
    private var agent = SampleAgent(clock)
    private val platform = SharingPlatform()
    private var shown by mutableStateOf(false)
    private var height = 300.dp
    private lateinit var runner: Runner
    private lateinit var post: PostState

    private fun ComposeUiTest.show() {
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                runner = rememberRunner(actions)
                post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(Now) }
                val posts = remember { PostLine() }
                LaunchedEffect(Unit) { merge(platform.taken, platform.recovered).collect { posts.add(PostRequest.Share(it)) } }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.size(400.dp, height).testTag(LAYER)) {
                        if (shown) PostLayer(post, outbox, null, platform, desktop = false, posts = posts)
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.take() {
        runOnIdle { platform.taken.tryEmit(TakenMedia.Rejected(CardRes.string.tile_sample)) }
        waitForIdle()
    }

    @Test
    fun aFileRefusedAfterARoomAppearsIsSaidOnTheMediaButtonNotInAPill() = runOnMainClock {
        show()
        shown = true
        waitForIdle()

        take()

        val said = runBlocking { getString(CardRes.string.tile_sample) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
        assertNull(runner.notices.shown)
    }

    @Test
    fun aVideoThatCannotBeOpenedIsSaidOnTheMediaButton() = runOnMainClock {
        platform.clipMaker.unreadable = true
        shown = true
        show()

        runOnIdle { platform.taken.tryEmit(TakenMedia.Video(PickedVideo)) }

        val said = runBlocking { getString(Res.string.clip_open_failed) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
        assertNull(runner.notices.shown)
    }

    private fun noRoomIsReady() {
        val sample = sampleModel(Now)
        agent = SampleAgent(clock, sample.copy(rooms = sample.rooms.map { it.copy(joining = true) }))
    }

    @Test
    fun aVideoForNoReadyRoomStaysInTheEditorWithSendDisabled() = runOnMainClock {
        noRoomIsReady()
        height = 700.dp
        shown = true
        show()

        runOnIdle { platform.taken.tryEmit(TakenMedia.Video(PickedVideo)) }
        waitForIdle()

        onNodeWithText(runBlocking { getString(Res.string.photo_send) }).assertIsNotEnabled()
    }

    @Test
    fun aPhotoForNoReadyRoomIsNotDropped() = runOnMainClock {
        noRoomIsReady()
        shown = true
        show()

        runOnIdle { platform.taken.tryEmit(TakenMedia.Photo("/tmp/captured.jpg")) }
        waitForIdle()

        runOnIdle {
            assertEquals(Kind.KIND_PHOTO, post.ui.pending?.kind)
            assertFalse(post.ui.canPost)
        }
    }

    @Test
    fun aVideoPickedWhileTheActivityWasRecreatedOpensAsAClip() = runOnMainClock {
        shown = true
        show()

        runOnIdle { platform.recovered.tryEmit(TakenMedia.Video(PickedVideo)) }

        waitUntil(timeoutMillis = 5_000) { platform.clipMaker.opened == listOf(PickedVideo) }
    }

    @Test
    fun theAddButtonDoesNotShowThroughTheTrimScreen() = runOnMainClock {
        height = 700.dp
        shown = true
        show()
        val button = onNodeWithContentDescription(runBlocking { getString(Res.string.media_add) }).fetchSemanticsNode().boundsInRoot

        runOnIdle { platform.taken.tryEmit(TakenMedia.Video(PickedVideo)) }
        val gallery = runBlocking { getString(Res.string.photo_source_gallery) }
        waitForIdle()
        assertTrue(onAllNodesWithContentDescription(gallery).fetchSemanticsNodes().isNotEmpty(), "the trim screen did not open")

        val pixels = onNodeWithTag(LAYER).captureToImage().toPixelMap()
        val row = button.bottom.toInt() - 4
        assertEquals(pixels[4, row], pixels[button.center.x.toInt(), row], "the add button shows under the Gallery button")
    }

    @Test
    fun aTakenPhotoWaitsInTheSendSheetUntilSend() = runOnMainClock {
        shown = true
        show()
        val before = post.ui.posts.size
        runOnIdle { platform.taken.tryEmit(TakenMedia.Photo("/tmp/captured.jpg")) }
        waitForIdle()
        runOnIdle {
            assertEquals(before, post.ui.posts.size)
            assertEquals(Kind.KIND_PHOTO, post.ui.pending?.kind)
            assertEquals(setOf(Sample.friends), post.ui.chosen)
            post.send()
        }
        waitForIdle()
        runOnIdle {
            assertNull(post.ui.pending)
            assertEquals(before + 1, post.ui.posts.size)
        }
    }

    @Test
    fun aRecoveredPhotoCanBeDiscardedWithoutPosting() = runOnMainClock {
        shown = true
        show()
        val before = post.ui.posts.size
        runOnIdle { platform.recovered.tryEmit(TakenMedia.Photo("/tmp/recovered.jpg")) }
        waitForIdle()
        runOnIdle {
            assertNotNull(post.ui.pending)
            post.dismissPending()
        }
        waitForIdle()
        runOnIdle {
            assertNull(post.ui.pending)
            assertEquals(before, post.ui.posts.size)
        }
    }
}
