@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import app.fresence.card.media.LocalDrawnAlpha
import app.fresence.card.media.LocalMediaFetch
import app.fresence.card.media.MediaFetch
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.Outage
import app.fresence.card.media.Registers
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.ShareReply
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.PostHolders
import app.fresence.desktop.PostMenuSheet
import app.fresence.desktop.mayasNewestPhoto
import app.fresence.desktop.postHolders
import app.fresence.media.ClipDecoder
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.toWire
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.Answer
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import fresence.media.v1.Kind
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.junit.Rule
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val VERSION = "0.30.1"
private const val MAYA = "Maya"
private const val SETTLE_STEPS = 40
private const val SETTLE_SLEEP_MS = 50L
private const val SETTLE_STEP_MS = 100L

@OptIn(ExperimentalTestApi::class)
class MediaSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/posts-present")
    fun postsPresent() = menu(withPosts = true, withUploads = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/no-posts")
    fun noPosts() = menu(withPosts = false)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/failed-upload")
    fun failedUpload() = menu(withPosts = true)

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/own-posts-sheet")
    fun ownPostsSheet() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { scope -> postHolders(platform)(scope).also { it.post.openPosts() } },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhoto() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { scope -> postHolders(platform)(scope).also { it.post.open(it.post.ui.posts.first { row -> row.rooms.size > 1 }.media) } },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoDeleteAsked() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { scope ->
            postHolders(platform)(scope).also {
                val media = it.post.ui.posts.first { row -> row.rooms.size > 1 }.media
                it.post.open(media)
                it.post.askDelete(media)
            }
        },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoNotified() = postedSingleRoom(notified = true, confirm = false)

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoLastRoomConfirmation() = postedSingleRoom(notified = false, confirm = true)

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoLight() = postedSingleRoom(notified = false, confirm = false, dark = false)

    private fun postedSingleRoom(notified: Boolean, confirm: Boolean, dark: Boolean = true) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = dark,
        make = { scope -> postHolders(platform)(scope) },
        act = { holders ->
            val shared = holders.post.ui.posts.first { it.rooms.size > 1 }
            holders.post.togglePosted(shared.media, shared.rooms.last().id)
            waitUntil { holders.post.ui.posts.first { it.media == shared.media }.rooms.size == 1 }
            val row = holders.post.ui.posts.first { it.media == shared.media }
            holders.post.open(row.media)
            if (notified) holders.post.notify(row.media)
            if (confirm) holders.post.togglePosted(row.media, row.rooms.single().id)
        },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoNotifyFailed() = failedPost(dark = true, unnotified = true) { holders, media ->
        holders.post.open(media)
        holders.post.notify(media)
    }

    @Test
    @Snapshot("client-media#a-posted-item-can-be-withdrawn/posted-photo")
    fun postedPhotoRoomChangeFailedLight() = failedPost(dark = false) { holders, media ->
        holders.post.open(media)
        holders.post.togglePosted(media, holders.post.ui.posts.first { it.media == media }.rooms.last().id)
    }

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/own-posts-sheet")
    fun ownPostsDeleteFailed() = failedPost(dark = true) { holders, media ->
        holders.post.openPosts()
        holders.post.delete(media)
    }

    @Test
    @Snapshot("client-media#media-sheet-shows-own-posts-and-the-audience/own-posts-sheet")
    fun ownPostsDeleteFailedLight() = failedPost(dark = false) { holders, media ->
        holders.post.openPosts()
        holders.post.delete(media)
    }

    private var down = false

    private fun failedPost(dark: Boolean, unnotified: Boolean = false, fail: (PostHolders, MediaId) -> Unit) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = dark,
        make = { scope -> postHolders(platform, through = ::offline)(scope) },
        act = { holders ->
            down = false
            val before = holders.post.ui.posts.map { it.media }.toSet()
            if (unnotified) {
                runBlocking { holders.agent.post(LocalFile("/tmp/one.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false) }
                waitUntil { holders.post.ui.posts.any { it.media !in before } }
            }
            down = true
            val media = if (unnotified) holders.post.ui.posts.first { it.media !in before }.media else holders.post.ui.posts.first { it.rooms.size > 1 }.media
            fail(holders, media)
            waitUntil { holders.post.ui.failures.containsKey(media) }
            waitForIdle()
        },
        check = TextsLaidOut,
    ) { holders ->
        PostMenuSheet(holders)
    }

    private fun offline(agent: Agent): Agent = object : Agent by agent {
        override suspend fun notifyMedia(media: MediaId) = if (down) throw ClientError.Offline else agent.notifyMedia(media)

        override suspend fun deleteMedia(media: MediaId) = if (down) throw ClientError.Offline else agent.deleteMedia(media)

        override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = if (down) throw ClientError.Offline else agent.setMediaRooms(media, rooms)
    }

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/open-from-a-tile")
    fun openFromATile() = rule.still().screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { scope ->
        AppState(SampleAgent(DemoClock()), VERSION, scope) {}
    }, act = {
        onAllNodesWithText(MAYA).onFirst().performScrollTo().performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        belowMaya("Photo").performScrollTo().performTouchInput { click() }
        waitForIdle()
        settle()
        onNodeWithTag(VIEWER_CLOSE).assertIsDisplayed()
    }) { state ->
        Shell(state, ShellPlatform(), rememberCoroutineScope(), computer = false, clock = DemoClock())
    }

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/open-from-a-widget")
    fun openFromAWidget() = rule.still().screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { scope -> AppState(SampleAgent(DemoClock()), VERSION, scope) {}.also { it.watch(mayasNewestPhoto()) } },
        act = { settle() },
    ) { state ->
        Shell(state, ShellPlatform(), rememberCoroutineScope(), computer = false, clock = DemoClock())
    }

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoDark() = viewer(dark = true)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoLight() = viewer(dark = false)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-clip")
    fun viewerClipDark() = viewer(dark = true, clip = true)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoSquare() = viewer(dark = true, ratio = 800 to 800)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoPortrait() = viewer(dark = true, ratio = 600 to 800)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoLandscape() = viewer(dark = true, ratio = 800 to 600)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoVeryWide() = viewer(dark = true, ratio = 1200 to 300)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-photo")
    fun viewerPhotoVeryTall() = viewer(dark = true, ratio = 300 to 1200)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-clip")
    fun viewerClipSquare() = viewer(dark = true, clip = true, ratio = 800 to 800)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-clip")
    fun viewerClipLandscape() = viewer(dark = true, clip = true, ratio = 800 to 600)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-clip")
    fun viewerClipLight() = viewer(dark = false, clip = true)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media/viewer-clip")
    fun viewerControlsKeepTheirBoundsBetweenPhotoAndClip() = viewer(dark = false, capture = false) {
        val tags = listOf(VIEWER_SHARE, VIEWER_DOTS, VIEWER_CLOSE)
        fun bounds() = tags.map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        val photo = bounds()
        mainClock.advanceTimeBy(6_000)
        onRoot().performTouchInput { click(Offset(width * 0.85f, height / 2f)) }
        mainClock.advanceTimeBy(1_000)
        onAllNodesWithText("10 min ago").onFirst().assertExists()
        onRoot().performTouchInput { swipe(Offset(width * 0.85f, height / 2f), Offset(width * 0.15f, height / 2f), 260) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(photo, bounds())
        onNodeWithTag("post_ring_age").assertExists()
        onAllNodesWithText("5 min ago").onFirst().assertExists()
    }

    @Test
    @Snapshot("client-media#every-live-post-opens-offline")
    fun viewerPhotoNotDownloadedDark() = viewer(dark = true, notDownloaded = true)

    @Test
    @Snapshot("client-media#every-live-post-opens-offline")
    fun viewerPhotoNotDownloadedLight() = viewer(dark = false, notDownloaded = true)

    @Test
    @Snapshot("client-media#every-live-post-opens-offline")
    fun viewerClipNotDownloadedDark() = viewer(dark = true, clip = true, notDownloaded = true)

    @Test
    @Snapshot("client-media#every-live-post-opens-offline")
    fun viewerClipNotDownloadedLight() = viewer(dark = false, clip = true, notDownloaded = true)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media")
    fun viewerPhotoCopiedDark() = viewer(dark = true, reply = ShareReply.COPIED)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media")
    fun viewerPhotoCopiedLight() = viewer(dark = false, reply = ShareReply.COPIED)

    @Test
    @Snapshot("client-media#viewer-opens-a-member-s-media")
    fun viewerClipSavedDark() = viewer(dark = true, clip = true, reply = ShareReply.SAVED)

    private fun viewer(
        dark: Boolean,
        clip: Boolean = false,
        capture: Boolean = true,
        notDownloaded: Boolean = false,
        reply: ShareReply? = null,
        ratio: Pair<Int, Int>? = null,
        check: DesktopComposeUiTest.() -> Unit = {
        },
    ) {
        val file = ratio?.let { ratioPhoto(it.first, it.second) } ?: File("../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg")
        val frame = Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        val decoder = object : ClipDecoder {
            override fun firstFrame(file: String) = frame
            override fun hasSound(file: String) = true
            override suspend fun play(
                file: String,
                sound: Boolean,
                limit: Duration?,
                pausedAt: StateFlow<Duration?>,
                show: (ImageBitmap, Duration, Duration) -> Unit,
            ) {
                show(frame, 4.seconds, 12.seconds)
                awaitCancellation()
            }
        }
        val items = listOf(
            SeriesItem.Shot(
                "photo",
                Photo(
                    media_id = "photo".encodeUtf8(),
                    key = "key".encodeUtf8(),
                    width = frame.width,
                    height = frame.height,
                    posted_at = (
                        DEMO_START -
                            10.minutes
                        ).toWire(),
                    expires_at = (DEMO_START + 1.hours).toWire(),
                ),
                file.path,
            ),
            SeriesItem.Reel(
                ClipPost(
                    "clip",
                    Clip(
                        media_id = "clip".encodeUtf8(),
                        key = "key".encodeUtf8(),
                        thumbhash = argbToThumbHash(
                            3,
                            4,
                            IntArray(12) {
                                -1
                            },
                        ).toByteString(),
                        posted_at = (
                            DEMO_START -
                                5.minutes
                            ).toWire(),
                        expires_at = (DEMO_START + 1.hours).toWire(),
                    ),
                ),
                "viewer-clip.mp4",
            ),
        ).map { item ->
            when {
                !notDownloaded -> item
                item is SeriesItem.Shot -> item.copy(file = null)
                item is SeriesItem.Reel -> item.copy(file = null)
                else -> item
            }
        }
        val fetch = if (notDownloaded) MediaFetch(outage = Outage.NETWORK) else MediaFetch()
        val share = ShareAction(Answer { 2.seconds }) {}.also { action -> reply?.let(action.reply::show) }
        rule.still().screen(PHONE_WIDTH, PHONE_HEIGHT, dark = dark, make = { Unit }, capture = capture, act = {
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            check()
            assertInsideWindow(hasTestTag(VIEWER_CLOSE))
            assertTextsLaidOut()
        }) {
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia remember { CardAmbient(decoder) }, LocalMediaFetch provides fetch) {
                MediaScreenLayout {
                    Box(Modifier.fillMaxSize()) {
                        val owner = remember { PostRingEntry({ MAYA }, { "Listening to music" }) { Avatar(MAYA, Presence.Online, it) } }
                        SnapshotViewer(
                            TileSeries(
                                items,
                                emptySet(),
                                onShare = share,
                                owner = owner,
                            ),
                            if (clip) 1 else 0,
                            Rect(16f, 160f, 120f, 264f),
                            {
                            },
                            {},
                        )
                    }
                }
            }
        }
    }

    private fun ratioPhoto(width: Int, height: Int): File {
        val surface = Surface.makeRasterN32Premul(width, height)
        val canvas = surface.canvas
        canvas.clear(0xFF3D6EA8.toInt())
        val mark = Paint().apply { color = 0xFFF2C14E.toInt() }
        val cell = minOf(width, height) / 8
        for (x in 0 until width step cell * 2) {
            for (y in 0 until height step cell * 2) {
                canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x.toFloat(), y.toFloat(), cell.toFloat(), cell.toFloat()), mark)
            }
        }
        return File.createTempFile("ratio-$width-$height", ".png").apply {
            deleteOnExit()
            writeBytes(surface.makeImageSnapshot().encodeToData()!!.bytes)
        }
    }

    private fun DesktopComposeUiTest.belowMaya(description: String): SemanticsNodeInteraction {
        val maya = onAllNodesWithText(MAYA).onFirst().fetchSemanticsNode().positionInRoot.y
        val node = onAllNodesWithContentDescription(description).fetchSemanticsNodes().filter { it.positionInRoot.y > maya }.minBy { it.positionInRoot.y }
        return onNode(SemanticsMatcher("node ${node.id}") { it.id == node.id })
    }

    private fun DesktopComposeUiTest.settle() {
        repeat(SETTLE_STEPS) {
            Thread.sleep(SETTLE_SLEEP_MS)
            mainClock.advanceTimeBy(SETTLE_STEP_MS)
        }
        waitForIdle()
    }

    private fun menu(withPosts: Boolean, withUploads: Boolean = true) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = postHolders(platform, withPosts, withUploads),
        check = TextsLaidOut,
    ) { holders: PostHolders ->
        PostMenuSheet(holders)
    }
}

@Suppress("ktlint:compose:modifier-missing-check")
@Composable
private fun SnapshotViewer(series: TileSeries, start: Int, bounds: Rect, onFullscreen: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val size = remember(bounds) { with(density) { DpSize(bounds.width.toDp(), bounds.height.toDp()) } }
    val viewing = rememberMediaViewing(series, start, size, onDismiss, onFullscreen) ?: return
    val drawn = LocalDrawnAlpha.current
    viewing.Registers()
    Box(
        Modifier
            .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            .size(size)
            .graphicsLayer { alpha = drawn() }
            .mediaSlot(viewing.slot, SlotShape.rounded(RoundedTileRadius)),
    ) {
        viewing.ThumbPicture(viewing.current.id)
    }
}
