package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.PostState
import app.fresence.ui.media.SendPlace
import app.fresence.ui.media.SendSheet
import app.fresence.ui.media.SendStep
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.ClipFromVideoScreen
import app.fresence.ui.room.clip.DirectSend
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private const val DESKTOP_WIDTH = 1100
private const val DESKTOP_HEIGHT = 700
private const val WIDE_DESKTOP_WIDTH = 1920
private const val WIDE_DESKTOP_HEIGHT = 1080
private const val SMALL_DESKTOP_WIDTH = 1366
private const val SMALL_DESKTOP_HEIGHT = 768
private const val CUT_DESKTOP_WIDTH = 1440
private const val CUT_DESKTOP_HEIGHT = 900
private val PhoneControlsBottom = 16.dp
private val GalleryVideo = VideoFile("content://media/picker/trip", 2.minutes, 1080, 1920)

private object NoFrames : ClipMaker {
    override suspend fun open(file: String): VideoFile? = null

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T =
        error("snapshot_encodes_nothing")
}

@OptIn(ExperimentalTestApi::class)
class PostingSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoToOneRoom() = sendPhoto(several = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoToSeveralRooms() = sendPhoto(several = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoLight() = sendPhoto(several = true, dark = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoOnDesktop() = sendPhoto(several = true, desktop = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoOnSmallDesktop() = sendPhoto(several = true, desktop = true, small = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun cutVideoWithTwoRooms() = cutVideo(rooms = 2)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun cutVideoWithOneRoom() = cutVideo(rooms = 1)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun cutVideoOnDesktop() = cutVideo(rooms = 2, desktop = true)

    private fun cutVideo(rooms: Int, desktop: Boolean = false) = rule.screen(
        if (desktop) CUT_DESKTOP_WIDTH else 360,
        if (desktop) CUT_DESKTOP_HEIGHT else 800,
        dark = true,
        make = { _ ->
            val clock = DemoClock()
            val agent = SampleAgent(clock)
            runBlocking {
                agent.setRoomName(Sample.friends, "Fresence forever")
                val kept = listOf(Sample.friends, Sample.weekend).take(rooms)
                agent.model.value.rooms.filterNot { it.id in kept }.forEach { agent.leave(it.id) }
            }
            PostState(agent, Sample.friends, clock, rule.platform.photoSources)
        },
        check = TextsLaidOut,
    ) { post ->
        ClipFromVideoScreen(DirectSend(post) {}, NoFrames, GalleryVideo, onPickAgain = {}, onDismiss = {}, ownLayer = desktop)
    }

    private fun sendPhoto(several: Boolean, dark: Boolean = true, desktop: Boolean = false, small: Boolean = false) = rule.screen(
        if (!desktop) {
            360
        } else if (small) {
            SMALL_DESKTOP_WIDTH
        } else {
            WIDE_DESKTOP_WIDTH
        },
        if (!desktop) {
            760
        } else if (small) {
            SMALL_DESKTOP_HEIGHT
        } else {
            WIDE_DESKTOP_HEIGHT
        },
        dark = dark,
        make = { scope ->
            val clock = DemoClock()
            val agent = SampleAgent(clock)
            runBlocking {
                agent.setRoomName(Sample.weekend, "Saturday football and beers")
            }
            PostState(agent, Sample.friends, clock, rule.platform.photoSources).also { post ->
                post.prepare(LocalFile(SampleImages.ferrisWheel.uri), Kind.KIND_PHOTO)
                if (several) post.toggle(Sample.weekend)
            }
        },
        check = TextsLaidOut,
    ) { post ->
        if (desktop) {
            SendSheet(post, post.uiState.collectAsState().value, desktop = true)
        } else {
            Box(Modifier.fillMaxSize()) { SendStep(post, post.uiState.collectAsState().value, SendPlace.Home(null), PhoneControlsBottom) }
        }
    }
}
