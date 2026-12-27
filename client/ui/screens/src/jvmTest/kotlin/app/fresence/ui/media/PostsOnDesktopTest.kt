package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.media.v1.Kind
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private const val WINDOW_WIDTH = 1100
private const val WINDOW_HEIGHT = 700
private const val FAB_LABEL = "Photos and clips"
private const val POSTS_TITLE = "Your posts"
private const val DELETE_PHOTO = "Delete photo"
private const val DELETE_CONFIRM = "Delete"
private const val CENTRE_TOLERANCE_PX = 2f

@OptIn(ExperimentalTestApi::class)
class PostsOnDesktopTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private lateinit var post: PostState
    private var layerShown by mutableStateOf(true)

    private fun ComposeUiTest.desktopRoom() {
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    MediaScreenLayout(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                        Box(Modifier.fillMaxSize()) { if (layerShown) PostLayer(post, outbox, null, BarePlatform(), desktop = true) }
                    }
                }
            }
        }
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
    }

    @Test
    fun theUploadsListOpensInTheMenuAboveTheCameraButtonOnADesktopWindow() = runEagerOnMainClock {
        desktopRoom()
        runOnIdle { post.openPosts() }
        waitForIdle()

        val menu = onNodeWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = onNodeWithText(POSTS_TITLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val button = onNodeWithContentDescription(FAB_LABEL, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(menu.contains(title.topLeft) && menu.contains(title.bottomRight), "the list title $title is outside the menu surface $menu")
        assertTrue(menu.bottom <= button.top, "the menu surface $menu reaches the camera button $button")
        assertTrue(abs(menu.center.x - button.center.x) <= CENTRE_TOLERANCE_PX, "the menu surface $menu is not centred over the camera button $button")
    }

    @Test
    fun aPostDetailOpensInTheMenuAboveTheCameraButtonOnADesktopWindow() = runEagerOnMainClock {
        desktopRoom()
        runOnIdle { post.openPosts() }
        waitForIdle()
        runOnIdle { post.open(post.ui.posts.first().media) }
        waitForIdle()

        val menu = onNodeWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val button = onNodeWithContentDescription(FAB_LABEL, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val delete = onNodeWithText(DELETE_PHOTO, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(menu.contains(delete.topLeft) && menu.contains(delete.bottomRight), "the delete action $delete is outside the menu surface $menu")
        assertTrue(menu.bottom <= button.top, "the menu surface $menu reaches the camera button $button")
        assertTrue(menu.top >= 0f, "the menu surface $menu leaves the window")
    }

    @Test
    fun theViewerOfYourPostsStaysOnTheNeighbourWhenTheOpenedPostGoesAndClosesWithTheLastOne() = runEagerOnMainClock {
        runBlocking { ownPosts().forEach { agent.deleteMedia(it) } }
        val posted = List(3) { postOwnPhoto() }
        desktopRoom()
        runOnIdle { post.view(posted[1]) }
        waitForIdle()

        gone(posted[1])
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        waitForIdle()
        onNodeWithText(DELETE_CONFIRM).performClick()
        waitForIdle()
        assertEquals(listOf(posted[0]), ownPosts(), "the viewer did not move to the next post")

        gone(posted[0])
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
        runOnIdle { postOwnPhoto() }
        waitForIdle()
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun deletingTheOpenedPostInTheViewerOfYourPostsKeepsItOnTheOthers() = runEagerOnMainClock {
        runBlocking { ownPosts().forEach { agent.deleteMedia(it) } }
        val posted = List(3) { postOwnPhoto() }
        desktopRoom()
        runOnIdle { post.view(posted[1]) }
        waitForIdle()

        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        waitForIdle()
        onNodeWithText(DELETE_CONFIRM).performClick()
        waitForIdle()

        assertEquals(setOf(posted[0], posted[2]), ownPosts().toSet())
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun deletingTheLastPostLeftInTheViewerOfYourPostsAfterTheOpenedOneWentDeletesItOnceTheViewerClosed() = runEagerOnMainClock {
        runBlocking { ownPosts().forEach { agent.deleteMedia(it) } }
        val posted = List(2) { postOwnPhoto() }
        desktopRoom()
        runOnIdle { post.view(posted[0]) }
        waitForIdle()

        gone(posted[0])
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        waitForIdle()
        onNodeWithText(DELETE_CONFIRM).performClick()
        waitForIdle()

        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
        assertEquals(emptyList(), ownPosts())
    }

    @Test
    fun theViewerOfYourPostsComesBackOnTheOthersWhenTheOpenedPostWentWhileTheScreenWasAway() = runEagerOnMainClock {
        runBlocking { ownPosts().forEach { agent.deleteMedia(it) } }
        val posted = List(2) { postOwnPhoto() }
        desktopRoom()
        runOnIdle { post.view(posted[0]) }
        waitForIdle()

        runOnIdle { layerShown = false }
        waitForIdle()
        gone(posted[0])
        runOnIdle { layerShown = true }
        waitForIdle()

        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
    }

    private fun ownPosts() = agent.model.value.media.items.values.flatten().filter { it.owner == Sample.me }.map { it.ref.id }.distinct()

    private fun postOwnPhoto(): MediaId {
        val before = ownPosts().toSet()
        runBlocking { agent.post(LocalFile("own-${before.size}"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false) }
        clock.advance(1.minutes)
        return ownPosts().single { it !in before }
    }

    private fun ComposeUiTest.gone(media: MediaId) {
        runOnIdle { runBlocking { agent.deleteMedia(media) } }
        waitForIdle()
    }
}
