package app.fresence.ui.media

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import fresence.media.v1.Kind
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

class PostFailureTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private var offline = true

    private val agent = object : Agent by sample {
        override suspend fun notifyMedia(media: MediaId) = if (offline) throw ClientError.Offline else sample.notifyMedia(media)

        override suspend fun deleteMedia(media: MediaId) = if (offline) throw ClientError.Offline else sample.deleteMedia(media)

        override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = if (offline) throw ClientError.Offline else sample.setMediaRooms(media, rooms)
    }

    private class BrokenGallery : PhotoSources {
        override val sources = listOf(PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = throw IllegalStateException("picker gone")
    }

    private suspend fun TestScope.postWithOwnPhoto(): Pair<PostState, MediaId> {
        val state = closing(PostState(agent, Sample.friends, clock, BrokenGallery())).also { runCurrent() }
        val before = state.ui.posts.map { it.media }.toSet()
        sample.post(LocalFile("/tmp/one.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false)
        runCurrent()
        return state to state.ui.posts.single { it.media !in before }.media
    }

    @Test
    fun aFailedNotifyTurnsTheNotifyRowRedAndRetrySendsIt() = runTestOnMain {
        val (post, media) = postWithOwnPhoto()
        post.open(media)
        post.notify(media)
        runCurrent()
        assertEquals(PostFailure(PostAct.NOTIFY, ClientError.Offline), post.ui.failures[media])
        assertTrue(post.ui.events.isEmpty(), "the failure went to the pill")

        offline = false
        post.retry(media)
        runCurrent()
        assertNull(post.ui.failures[media])
        assertTrue(post.ui.posts.single { it.media == media }.notified)
    }

    @Test
    fun aFailedDeleteKeepsThePostRowRedInYourPostsWithRetry() = runTestOnMain {
        val (post, media) = postWithOwnPhoto()
        post.openPosts()
        post.delete(media)
        runCurrent()
        assertTrue(post.ui.posts.any { it.media == media }, "the post left the list")
        assertTrue(post.ui.postsOpen)
        assertEquals(PostAct.DELETE, post.ui.failures[media]?.act)

        offline = false
        post.retry(media)
        runCurrent()
        assertTrue(post.ui.posts.none { it.media == media })
    }

    @Test
    fun aDeleteThatFailsInTheOpenMenuTurnsItToYourPosts() = runTestOnMain {
        val (post, media) = postWithOwnPhoto()
        post.on(PostEvent.MenuToggled)
        post.open(media)
        post.delete(media)
        runCurrent()
        assertTrue(post.ui.postsOpen)
        assertTrue(post.ui.events.isEmpty(), "the failure is told twice")
    }

    @Test
    fun aDeleteThatFailsInAViewerIsToldAndLeavesTheMenuPageAlone() = runTestOnMain {
        for (menuOpen in listOf(false, true)) {
            val (post, media) = postWithOwnPhoto()
            if (menuOpen) post.on(PostEvent.MenuToggled)
            post.view(media)
            post.delete(media)
            runCurrent()
            val told = post.ui.events.filterIsInstance<MediaEvent.DeleteFailed>()
            assertEquals(listOf(media to ClientError.Offline), told.map { it.media to it.error }, "menu open: $menuOpen")
            assertTrue(!post.ui.postsOpen, "menu open: $menuOpen")
        }
    }

    @Test
    fun leavingYourPostsClearsTheirFailures() = runTestOnMain {
        val (post, media) = postWithOwnPhoto()
        post.openPosts()
        post.delete(media)
        runCurrent()
        post.closePosts()
        assertTrue(post.ui.failures.isEmpty())
    }

    @Test
    fun aFailedPhotoPickerIsSaidOnTheMediaButton() = runTestOnMain {
        val (post, _) = postWithOwnPhoto()
        post.pick(PhotoSource.GALLERY)
        runCurrent()
        assertEquals(listOf<MediaEvent>(MediaEvent.PickFailed), post.ui.events)
    }
}
