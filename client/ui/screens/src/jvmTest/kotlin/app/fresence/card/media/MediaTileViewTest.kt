package app.fresence.card.media

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.ClipTile
import app.fresence.card.tile.PhotoTile
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.expiresAt
import app.fresence.card.tile.forms
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.newestPost
import app.fresence.card.tile.postId
import app.fresence.card.tile.postedAt
import app.fresence.card.tile.rows
import app.fresence.card.tile.tile
import app.fresence.card.tile.wire
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Connection
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.Clip
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.RecentTrack
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val MinuteReaders = setOf("MediaTile", "PaletteFill", "isTracked", "SessionPlayback", "MusicForm", "DeckForm", "DeckArm", "<anonymous>")

@OptIn(ExperimentalTestApi::class)
class MediaTileViewTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())
    private val phone = DeviceId("phone".encodeUtf8())

    private fun card(widget: Widget) = Card(
        devices = listOf(
            Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP),
            Device(device_id = phone.bytes, name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE),
        ),
        layout = Layout(detail = listOf(widget)),
    )

    private fun mediaWidget(cols: Int = 4, rows: Int = 1) =
        Widget(place = Place(cols = cols, rows = rows), forms = listOf(Form.FORM_PLAYER), media = MediaTile(ref = ElementRef(element = "media")))

    private fun element(id: String, observed: Instant, build: (Element) -> Element) = build(
        Element(id = id, observed_at = observed.toWire(), valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0)),
    )

    private fun playing(observed: Instant) = element("media", observed) {
        it.copy(media = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Windowlicker", artist = "Aphex Twin"))
    }

    private fun recentOnly(observed: Instant, endedAgo: Duration = 5.minutes) = element("media", observed) {
        it.copy(media = Media(recent = listOf(RecentTrack(title = "Xtal", artist = "Aphex Twin", ended_at = (now - endedAgo).toWire()))))
    }

    private fun view(widget: Widget, vararg elements: Pair<String, Element>): WidgetView =
        resolveCard(card(widget), setOf(laptop, phone), mapOf(laptop to elements.associate { (id, e) -> ElementId(id) to e }), now).detail.single()

    private fun show(
        view: WidgetView,
        tile: @Composable BoxWithConstraintsScope.(WidgetView) -> Unit,
        width: Dp = 280.dp,
        height: Dp = 64.dp,
        check: ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        setContent { TileTime(now) { MaterialTheme { BoxWithConstraints(Modifier.size(width, height)) { tile(view) } } } }
        check()
    }

    @OptIn(InternalComposeTracingApi::class)
    private fun partsComposedByAMinuteTick(widget: Widget): List<String> =
        scopesComposedByAMinuteTick(view(widget, "media" to playing(now)), "Windowlicker").filterNot { it in MinuteReaders }

    @OptIn(InternalComposeTracingApi::class)
    private fun scopesComposedByAMinuteTick(fresh: WidgetView, shows: String): List<String> {
        val ran = mutableListOf<String>()
        runComposeUiTest {
            val clock = mutableStateOf(now + 30.seconds)
            setContent {
                TileTime(clock, LocalMinute provides rememberMinute(clock)) {
                    MaterialTheme { BoxWithConstraints(Modifier.size(280.dp, 140.dp)) { MediaTile(fresh) } }
                }
            }
            waitForIdle()
            onNodeWithText(shows).assertExists()
            Composer.setTracer(object : CompositionTracer {
                override fun isTraceInProgress() = true

                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                    if ("MediaTiles.kt" in info) ran += info.substringBefore(" (").substringAfterLast('.')
                }

                override fun traceEventEnd() {}
            })
            try {
                clock.value = now + 60.seconds
                waitForIdle()
            } finally {
                Composer.setTracer(null)
            }
            onNodeWithText(shows).assertExists()
        }
        return ran.distinct()
    }

    private fun musicWithLength(length: Duration?) = element("media", now) {
        it.copy(
            media = Media(
                kind = MediaKind.MEDIA_KIND_MUSIC,
                playing = true,
                title = "Windowlicker",
                artist = "Aphex Twin",
                length = length?.toWire(),
                position = length?.let { 132.seconds.toWire() },
                position_at = length?.let { now.toWire() },
            ),
        )
    }

    private fun ComposeUiTest.timeNodes() = listOf("6:09").sumOf { onAllNodesWithText(it).fetchSemanticsNodes().size }

    @Test
    fun aWideMusicTileShowsTitleArtistAndTheTotalTime() {
        listOf(4, 3).forEach { cols ->
            val tile = view(mediaWidget(cols = cols, rows = 1), "media" to musicWithLength(369.seconds))
            show(tile, { MediaTile(it) }, width = (cols * 70).dp, height = 70.dp) {
                onNodeWithText("Windowlicker").assertExists()
                onNodeWithText("Aphex Twin", substring = true).assertExists()
                assertEquals(1, timeNodes(), "a ${cols}x1 playing music tile shows the total time")
            }
        }
    }

    @Test
    fun aTwoByOneMusicTileShowsItsTitleWithNoTimes() {
        val tile = view(mediaWidget(cols = 2, rows = 1), "media" to musicWithLength(369.seconds))
        show(tile, { MediaTile(it) }, width = 180.dp, height = 90.dp) {
            onNodeWithText("Windowlicker").assertExists()
            assertEquals(0, timeNodes(), "a 2x1 music tile has no room for the total time")
        }
    }

    @Test
    fun aStreamIsLiveOnlyWhileItsOwnerIsOnline() {
        val clock = DemoClock()
        val model = SampleAgent(clock).model.value
        val maya = model.people.getValue(Sample.maya)
        val friends = model.cards.getValue(Sample.friends)
        val entry = friends.getValue(Sample.maya)

        fun stream(playing: Boolean, online: Boolean): WidgetView {
            val media = Media(kind = MediaKind.MEDIA_KIND_VIDEO, playing = playing, title = "Speedrun", url = "https://www.twitch.tv/jonas_runs")
            val elements = entry.elements.mapValues { (_, found) -> found.mapValues { (_, it) -> if (it.media == null) it else it.copy(media = media) } }
            val shown = entry.copy(card = entry.card.copy(layout = Layout(detail = listOf(mediaWidget(cols = 4, rows = 2)))), elements = elements)
            val changed = model.copy(
                connection = Connection.Connected,
                people = model.people + (Sample.maya to maya.copy(online = online, lastSeen = clock.now())),
                cards = model.cards + (Sample.friends to (friends + (Sample.maya to shown))),
            )
            val person = checkNotNull(roomUi(changed, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>().first { it.account == Sample.maya }
            return person.card.detail.single()
        }

        for ((playing, online, chips) in listOf(Triple(true, true, 1), Triple(false, true, 1), Triple(true, false, 0))) {
            show(stream(playing, online), { MediaTile(it) }, height = 140.dp) {
                onNodeWithText("Speedrun").assertExists()
                onAllNodesWithText("LIVE").assertCountEquals(chips)
            }
        }
    }

    @Test
    fun aLiveWideMusicTileHasNoTimes() {
        val live = view(mediaWidget(cols = 4, rows = 1), "media" to musicWithLength(null))
        show(live, { MediaTile(it) }, width = 280.dp, height = 70.dp) {
            onNodeWithText("Windowlicker").assertExists()
            assertEquals(0, timeNodes(), "a live 4x1 music tile has no length to show")
        }
    }

    @Test
    fun aMinuteTickComposesNoPartOfAPlayingMusicTile() {
        val music = mediaWidget(cols = 4, rows = 2)
        assertEquals(emptyList(), partsComposedByAMinuteTick(music), "a minute tick leaves the layouts the music tile probed and shows alone")
    }

    @Test
    fun aMinuteTickComposesNoPartOfAPlayingVinylTile() {
        val vinyl = Widget(place = Place(cols = 2, rows = 2), forms = listOf(Form.FORM_VINYL), media = MediaTile(ref = ElementRef(element = "media")))
        assertEquals(emptyList(), partsComposedByAMinuteTick(vinyl), "a minute tick leaves the layouts the vinyl tile probed and shows alone")
    }

    @Test
    fun aMinuteTickRecomposesNothingInAPlayingTileWhoseShownTextDidNotChange() {
        val fresh = view(mediaWidget(cols = 4, rows = 2), "media" to playing(now))
        assertEquals(emptyList(), scopesComposedByAMinuteTick(fresh, "Windowlicker"), "a playing tile with no progress recomposed with the minute")
    }

    @Test
    fun aMinuteTickRecomposesNothingInAPlayedTileWhoseAgoDidNotChange() {
        val played = view(mediaWidget(cols = 4, rows = 2), "media" to recentOnly(now, endedAgo = 2.hours + 10.seconds))
        assertEquals(emptyList(), scopesComposedByAMinuteTick(played, "Xtal"), "a played tile showing hours recomposed with the minute")
    }

    @Test
    fun aMinuteTickRecomposesNothingInAnIdleTile() {
        val idle = view(mediaWidget(cols = 4, rows = 2))
        assertEquals(emptyList(), scopesComposedByAMinuteTick(idle, "Nothing playing"), "an idle tile recomposed with the minute")
    }

    @Test
    fun aMinuteTickRecomposesAPlayedTileWhoseAgoChanged() {
        val played = view(mediaWidget(cols = 4, rows = 2), "media" to recentOnly(now, endedAgo = 5.minutes + 10.seconds))
        assertTrue(scopesComposedByAMinuteTick(played, "Xtal").isNotEmpty(), "a played tile showing minutes did not recompose with the minute")
    }

    @Test
    fun aPlayingTrackShowsItsTitle() {
        val fresh = view(mediaWidget(), "media" to playing(now))

        assertTrue(!assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh, { MediaTile(it) }) { onNodeWithText("Windowlicker").assertExists() }
    }

    @Test
    fun aMediaElementWithOnlyRecentTracksShowsTheLastPlayed() {
        val played = view(mediaWidget(), "media" to recentOnly(now))

        show(played, { MediaTile(it) }) {
            onNodeWithText("Xtal").assertExists()
            onNodeWithText("Nothing playing").assertDoesNotExist()
        }
    }

    @Test
    fun aStaleTrackKeepsItsTitleOffline() {
        val stale = view(mediaWidget(), "media" to playing(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale, { MediaTile(it) }) { onNodeWithText("Windowlicker").assertExists() }
    }

    @Test
    fun anAbsentMediaElementShowsNothingPlaying() {
        val absent = view(mediaWidget())

        assertEquals(WidgetState.Absent, absent.state)
        show(absent, { MediaTile(it) }) { onNodeWithText("Nothing playing").assertExists() }
    }

    @Test
    fun aPhotosWidgetShowsTheNewestPostOfAllDevices() {
        val widget = Widget(place = Place(cols = 2, rows = 2), photos = PhotosTile())
        fun photo(id: String, postedAgo: Duration, expiresIn: Duration) = element("photo:$id", now - postedAgo) {
            val body = Photo(media_id = id.encodeUtf8(), width = 4, height = 3, expires_at = (now + expiresIn).toWire(), posted_at = (now - postedAgo).toWire())
            it.copy(photo = body)
        }
        val older = photo("older", 20.minutes, 3.hours)
        val newer = photo("newer", 10.minutes, 5.hours)
        val view = resolveCard(
            card(widget),
            setOf(laptop, phone),
            mapOf(laptop to mapOf(ElementId("photo:older") to older), phone to mapOf(ElementId("photo:newer") to newer)),
            now,
        ).detail.single()

        val post = view.newestPost()
        assertEquals("newer", post?.postId)
        assertEquals(now + 5.hours, post?.expiresAt)
        assertEquals(now - 10.minutes, post?.postedAt)
    }

    @Test
    fun aClipsWidgetWithoutLivePostsShowsThePlaceholder() {
        val widget = Widget(place = Place(cols = 2, rows = 2), photos = PhotosTile())
        val gone = element("clip:gone", now - 30.hours) { it.copy(clip = Clip(media_id = "gone".encodeUtf8(), expires_at = (now - 6.hours).toWire())) }
        val view = resolveCard(card(widget), setOf(laptop), mapOf(laptop to mapOf(ElementId("clip:gone") to gone)), now).detail.single()

        assertNull(view.newestPost())
        show(view, { ClipTile(it, null, live = false) }, 120.dp, 120.dp) { onNodeWithText("No video").assertExists() }
    }

    @Test
    fun anExpiredPostIsDroppedFromThePhotosWidget() {
        val widget = Widget(place = Place(cols = 2, rows = 2), photos = PhotosTile())
        val gone = element("photo:gone", now - 5.hours) { it.copy(photo = Photo(media_id = "gone".encodeUtf8(), expires_at = (now - 10.seconds).toWire())) }
        val view = resolveCard(card(widget), setOf(laptop), mapOf(laptop to mapOf(ElementId("photo:gone") to gone)), now).detail.single()

        assertNull(view.newestPost())
        show(view, { PhotoTile(it, null) }, 120.dp, 120.dp) { onNodeWithText("No photo").assertExists() }
    }

    @Test
    fun aKindThisClientDoesNotKnowShowsItsFallbackText() = runComposeUiTest {
        val unknown = Widget(place = Place(cols = 4, rows = 1), fallback = Fallback(label = "Pulse", text = "72 bpm"))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(unknown)),
        )
        val view = resolveCard(card, setOf(laptop), emptyMap(), now).detail.single()
        assertIs<WidgetState.Unknown>(view.state)
        setContent { TileTime(now) { MaterialTheme { WidgetTile(view, null, null, false, Modifier.size(280.dp, 64.dp)) } } }
        onNodeWithText("72 bpm").assertExists()
        onNodeWithText("Pulse").assertExists()
    }
}
