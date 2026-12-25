package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.PostMenuSheet
import app.fresence.desktop.postHolders
import app.fresence.model.LocalFile
import app.fresence.ui.media.PostState
import app.fresence.ui.media.SendSheet
import app.fresence.ui.media.SendStep
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import fresence.media.v1.Kind
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test

private const val DESKTOP_WIDTH = 1100
private const val DESKTOP_HEIGHT = 700
private const val WIDE_DESKTOP_WIDTH = 1920
private const val WIDE_DESKTOP_HEIGHT = 1080
private const val SMALL_DESKTOP_WIDTH = 1366
private const val SMALL_DESKTOP_HEIGHT = 768
private val PhoneControlsBottom = 16.dp

@OptIn(ExperimentalTestApi::class)
class PostingSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoOnDesktop() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = postHolders(rule.platform),
        act = { holders -> holders.post.open(holders.post.ui.posts.first { it.rooms.size > 1 }.media) },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoToOneRoom() = sendPhoto(several = false, notify = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoToSeveralRooms() = sendPhoto(several = true, notify = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoWithNotify() = sendPhoto(several = true, notify = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoLight() = sendPhoto(several = true, notify = true, dark = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoOnDesktop() = sendPhoto(several = true, notify = true, desktop = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun sendPhotoOnSmallDesktop() = sendPhoto(several = true, notify = true, desktop = true, small = true)

    private fun sendPhoto(several: Boolean, notify: Boolean, dark: Boolean = true, desktop: Boolean = false, small: Boolean = false) = rule.screen(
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
                if (notify) post.toggleNotify()
            }
        },
        check = TextsLaidOut,
    ) { post ->
        if (desktop) {
            SendSheet(post, post.uiState.collectAsState().value, desktop = true)
        } else {
            Box(Modifier.fillMaxSize()) { SendStep(post, post.uiState.collectAsState().value, null, PhoneControlsBottom) }
        }
    }
}
