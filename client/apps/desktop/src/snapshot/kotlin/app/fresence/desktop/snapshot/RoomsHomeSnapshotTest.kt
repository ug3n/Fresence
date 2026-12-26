package app.fresence.desktop.snapshot

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import app.fresence.card.tile.postId
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.roomsHome
import app.fresence.desktop.withFirstHome
import app.fresence.desktop.withFirstHomeBattery
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.Shell
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.feedback.CrashOffer
import app.fresence.ui.feedback.FeedbackEntry
import app.fresence.ui.feedback.LocalFeedback
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleBytes
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.RoomsWithPanel
import app.fresence.ui.status.StatusState
import app.fresence.uikit.captureWindow
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Card
import fresence.content.v1.Fallback
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import fresence.local.v1.Config
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val OPEN_HEIGHT = 1900
private const val TAPPED_HEIGHT = 900
private const val OPEN_SETTLE_MS = 1500L
private const val DESKTOP_WIDTH = 1100
private const val WIDE_WIDTH = 2560
private const val WIDE_HEIGHT = 1440
private const val NARROW_WIDTH = 1280
private const val NARROW_HEIGHT = 800
private const val DESKTOP_HEIGHT = 700
private const val FULL_HD_WIDTH = 1920
private const val FULL_HD_HEIGHT = 1080
private const val LAPTOP_WIDTH = 1366
private const val LAPTOP_HEIGHT = 768
private const val INVITE_MAX_WIDTH = 420
private const val DOCKED_HEIGHT = 360
private const val ULTRAWIDE_WIDTH = 3440
private const val ULTRAWIDE_HEIGHT = 1440
private const val UNKNOWN_COL = 3
private const val VERSION = "0.30.1"
private const val GENERATED_NAME = "Quiet Otter"
private const val LAUNCH_WAIT_MS = 10_000L
private const val CONNECTION_ICON = "connection_icon"
private const val LARGE_FONT = 1.3f
private const val SAMPLES_PHONE_HEIGHT = 1500
private const val SAMPLES_DESKTOP_HEIGHT = 1000
private val SAMPLE_AWAY = 330.seconds
private val BETWEEN_MATCHES = 200.seconds
private val SAMPLE_PHOTO = 230.seconds
private val SAMPLE_CLIP = 710.seconds
private const val SAMPLES_SETTLE_MS = 3000L
private const val HOVER_SETTLE_MS = 500L
private const val HOVER_PROBE_PX = 8f
private const val SAMPLE_HOLD_MS = 1000L
private const val SAMPLE_FILES_WAIT_MS = 20_000L
private val DynamicSeed = Color(0xFFE5006E)

@OptIn(ExperimentalTestApi::class)
abstract class RoomsHomeSnapshotBase {
    @get:Rule
    val rule = SnapshotRule("RoomsHomeSnapshotTest")

    internal val platform = SnapshotPlatform()

    internal fun desktopRoom(width: Int, height: Int) =
        rule.screen(width, height, dark = true, make = roomsHome(Sample.friends), check = TextsLaidOut) { home ->
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }

    internal fun aloneRoom(width: Int, height: Int, samples: Boolean) = rule.screen(
        width,
        height,
        dark = true,
        make = roomsHome(Sample.friends, edit = { it.alone(samples) }),
        act = { home ->
            if (samples) samplePostsLent(home.rooms)
            mainClock.advanceTimeBy(SAMPLES_SETTLE_MS)
            if (samples) assertInviteBesideTheCard(height)
        },
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, ScannerPlatform(), {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }
    }

    internal fun DesktopComposeUiTest.assertInviteBesideTheCard(height: Int) {
        val scale = density.density
        val invite = onNodeWithText("Invite a friend").fetchSemanticsNode().boundsInRoot
        val paste = onNodeWithText("Paste invite").fetchSemanticsNode().boundsInRoot
        assertTrue(invite.width <= INVITE_MAX_WIDTH * scale, "Invite a friend is ${invite.width / scale} dp wide")
        assertTrue(paste.bottom <= height * scale, "Paste invite ends at ${paste.bottom / scale} dp of $height")
    }

    internal fun AppModel.alone(samples: Boolean): AppModel {
        val room = rooms.first { it.id == Sample.friends }
        return copy(
            rooms = listOf(room.copy(members = room.members.filter { it.account == Sample.me })),
            cards = mapOf(Sample.friends to cards.getValue(Sample.friends).filterKeys { it == Sample.me }),
            config = config.copy(samples_gone = !samples),
        )
    }

    internal fun invite(
        dark: Boolean = true,
        scheme: ColorScheme? = null,
        room: String = "Lisbon trip",
        inviter: String = "Maya",
        link: String = demoInviteLink(Sample.SERVER, sampleBytes(300), 1, room, inviter),
        width: Int = PHONE_WIDTH,
        height: Int = PHONE_HEIGHT,
    ) = rule.screen(
        width,
        height,
        dark,
        make = { scope -> roomsHome(Sample.friends)(scope).also { it.rooms.openLink(link) } },
        scheme = scheme,
        check = DialogTextsLaidOut,
    ) { home ->
        RoomsScreen(home.rooms, if (scheme != null) ShellPlatform() else platform, {}, {}, home.status, {}, {})
    }

    internal fun DesktopComposeUiTest.cardColor(): Color {
        val card = onNodeWithText("Maya").fetchSemanticsNode().boundsInRoot
        return captureWindow().toPixelMap()[card.center.x.toInt(), (card.top + HOVER_PROBE_PX).toInt()]
    }

    internal fun DesktopComposeUiTest.tileColor(): Color {
        val tile = onNodeWithContentDescription("Photo").fetchSemanticsNode().boundsInRoot
        return captureWindow().toPixelMap()[tile.center.x.toInt(), tile.center.y.toInt()]
    }

    internal fun desktopPointer(only: AccountId, inRow: Boolean, act: DesktopComposeUiTest.() -> Unit) = rule.screen(
        LAPTOP_WIDTH,
        LAPTOP_HEIGHT,
        dark = true,
        make = roomsHome(Sample.friends, edit = postedPhotoAndClip(to = only, inRow = inRow, keepDetail = true)),
        act = {
            mainClock.advanceTimeBy(HOVER_SETTLE_MS)
            act()
            mainClock.advanceTimeBy(HOVER_SETTLE_MS)
        },
        pointerHeld = true,
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }
    }

    internal fun postedPhotoAndClip(to: AccountId, inRow: Boolean, keepDetail: Boolean = false): (AppModel) -> AppModel {
        val model = sampleModel(DEMO_START)
        val keys = model.cards.getValue(Sample.friends).getValue(Sample.maya).elements.values.flatMap { it.keys }
        val posts = listOf(keys.first { it.value.startsWith("photo:") }, keys.first { it.value.startsWith("clip:") })
        return { all ->
            val posted = posts.fold(only(all, listOf(to))) { acc, post -> acc.withPostOf(post, Sample.maya, to) }
            if (!inRow) {
                posted
            } else {
                val cards = posted.cards.getValue(Sample.friends)
                val card = cards.getValue(to)
                val photos = model.cards.getValue(Sample.friends).getValue(Sample.maya).card.layout!!.detail.first { it.photos != null }
                val row = photos.copy(place = checkNotNull(photos.place).copy(col = 0, row = 0, cols = 1, rows = 1))
                val layout = card.card.copy(layout = Layout(row = listOf(row), detail = if (keepDetail) card.card.layout?.detail.orEmpty() else emptyList()))
                posted.copy(cards = posted.cards + (Sample.friends to (cards + (to to card.copy(card = layout)))))
            }
        }
    }

    internal fun posted(dark: Boolean, seen: Boolean = false, to: AccountId = Sample.theo, inRow: Boolean = false) {
        val model = sampleModel(DEMO_START)
        val keys = model.cards.getValue(Sample.friends).getValue(Sample.maya).elements.values.flatMap { it.keys }
        val posts = listOf(keys.first { it.value.startsWith("photo:") }, keys.first { it.value.startsWith("clip:") })
        val store = MemorySeenMedia(if (seen) posts.associate { it.value.substringAfter(':') to DEMO_START + 1.days } else emptyMap())
        val make = roomsHome(Sample.friends, edit = postedPhotoAndClip(to, inRow))
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = dark, make = make, act = {
            if (inRow) assertTrue(onAllNodesWithText("New ", substring = true).fetchSemanticsNodes().isEmpty(), "row posts need no pill")
        }, check = TextsLaidOut) { home ->
            CompositionLocalProvider(LocalSeenMedia provides store) { RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}) }
        }
    }

    // A fresh install on the demo agent; createAccount fails with failure when it is set.
    internal fun launch(
        computer: Boolean = false,
        failure: ClientError? = null,
        link: IncomingLink? = null,
        act: DesktopComposeUiTest.(AppState) -> Unit = {},
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
        fontScale: Float = 1f,
    ) = rule.screen(
        if (computer) DESKTOP_WIDTH else PHONE_WIDTH,
        if (computer) DESKTOP_HEIGHT else PHONE_HEIGHT,
        dark = true,
        fontScale = fontScale,
        make = { scope ->
            val demo = OnboardingAgent(DemoClock(), Config(generated_name = GENERATED_NAME))
            val agent = if (failure == null) {
                demo
            } else {
                object : Agent by demo {
                    override suspend fun createAccount(name: String) = throw failure
                }
            }
            AppState(agent, VERSION, scope) {}
        },
        act = { state ->
            waitUntil(timeoutMillis = LAUNCH_WAIT_MS) {
                if (failure == null) state.agent.model.value.me != null else onAllNodesWithTag(CONNECTION_ICON).fetchSemanticsNodes().isNotEmpty()
            }
            if (link != null && failure == null) waitUntil(timeoutMillis = LAUNCH_WAIT_MS) { onAllNodesWithText("Not now").fetchSemanticsNodes().isNotEmpty() }
            act(state)
        },
        check = check,
    ) { state ->
        Shell(state, ShellPlatform(), rememberCoroutineScope(), computer, clock = DemoClock(), links = link?.let { flowOf(it) } ?: emptyFlow())
    }

    internal class OfflineHome(val home: RoomsHomeHolders, val host: ConnectionPanelHost) : AutoCloseable {
        override fun close() {
            home.close()
            host.state.close()
        }
    }

    internal fun offlineWithoutRoom(dark: Boolean) {
        val join = PendingWrite(
            PendingKind.Join,
            PendingTarget.Join("https://fresence.example.com/j#abc", Sample.weekend, RoomName("Lisbon trip"), DEMO_START - 5.minutes),
            PendingState.Waiting,
        )
        val edit = { model: AppModel -> withFirstHome(model).copy(connection = Connection.NoNetwork, pending = listOf(join)) }
        rule.screen(
            PHONE_WIDTH,
            PHONE_HEIGHT,
            dark = dark,
            make = { scope ->
                val clock = DemoClock()
                val agent = SampleAgent(clock, edit(sampleModel(clock.now())))
                val host = ConnectionPanelHost(ConnectionState(agent, clock, grace = Duration.ZERO))
                OfflineHome(roomsHome(null, edit = edit)(scope), host)
            },
            act = { mainClock.advanceTimeBy(OPEN_SETTLE_MS) },
            check = TextsLaidOut,
        ) { offline ->
            RoomsScreen(offline.home.rooms, ScannerPlatform(), {}, {}, offline.home.status, {}, {}, connection = offline.host)
        }
    }

    internal fun zeroRooms(
        dark: Boolean,
        wide: Boolean,
        at: Duration = Duration.ZERO,
        edit: (AppModel) -> AppModel = ::withFirstHome,
        size: Pair<Int, Int> = if (wide) DESKTOP_WIDTH to SAMPLES_DESKTOP_HEIGHT else PHONE_WIDTH to SAMPLES_PHONE_HEIGHT,
    ) = rule.screen(
        size.first,
        size.second,
        dark = dark,
        make = roomsHome(null, samplesAt = at, edit = edit),
        act = { home -> samplePostsLent(home.rooms) },
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, ScannerPlatform(), {}, {}, home.status, {}, {})
        }
    }

    internal fun zeroRoomsDocked() = rule.screen(
        LAPTOP_WIDTH,
        DOCKED_HEIGHT,
        dark = true,
        make = roomsHome(null, edit = ::withFirstHome),
        act = { home ->
            samplePostsLent(home.rooms)
            mainClock.advanceTimeBy(SAMPLES_SETTLE_MS)
            assertActionsDocked(DOCKED_HEIGHT)
        },
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, ScannerPlatform(), {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }
    }

    internal fun DesktopComposeUiTest.assertActionsDocked(height: Int) {
        val scale = density.density
        val invite = onNodeWithText("Invite a friend").fetchSemanticsNode().boundsInRoot
        val paste = onNodeWithText("Paste invite").fetchSemanticsNode().boundsInRoot
        assertTrue(invite.width <= INVITE_MAX_WIDTH * scale, "Invite a friend is ${invite.width / scale} dp wide")
        assertTrue(paste.bottom <= height * scale, "Paste invite ends at ${paste.bottom / scale} dp of $height")
        assertTrue(invite.top >= height * scale / 2, "Invite a friend starts at ${invite.top / scale} dp, not docked in a $height dp window")
    }

    internal fun held(dark: Boolean, wide: Boolean) = rule.screen(
        if (wide) DESKTOP_WIDTH else PHONE_WIDTH,
        if (wide) SAMPLES_DESKTOP_HEIGHT else SAMPLES_PHONE_HEIGHT,
        dark = dark,
        make = roomsHome(null, edit = ::withFirstHome),
        act = { home ->
            samplePostsLent(home.rooms)
            mainClock.advanceTimeBy(SAMPLES_SETTLE_MS)
            onAllNodesWithText("Theo")[0].holdWithMouse()
            mainClock.advanceTimeBy(SAMPLE_HOLD_MS)
        },
        pointerHeld = true,
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, ScannerPlatform(), {}, {}, home.status, {}, {})
        }
    }

    internal fun DesktopComposeUiTest.samplePostsLent(state: RoomsState) {
        val posts = state.sampleHome.cards.filterIsInstance<PersonUi>().flatMap { it.card.posts }
        waitUntil(timeoutMillis = SAMPLE_FILES_WAIT_MS) { posts.all { state.media.file(it.postId) != null } }
    }

    internal fun phone(
        make: (CoroutineScope) -> RoomsHomeHolders,
        on: Platform = platform,
        height: Int = PHONE_HEIGHT,
        seen: Boolean = false,
        crashed: Boolean = false,
        act: DesktopComposeUiTest.() -> Unit = {},
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
    ) = rule.screen(PHONE_WIDTH, height, dark = true, make = make, act = { home ->
        if (seen) samplePostsLent(home.rooms)
        act()
    }, check = check) { home ->
        CompositionLocalProvider(
            LocalSeenMedia provides if (seen) MemorySeenMedia() else null,
            LocalFeedback provides FeedbackEntry(CrashOffer(crashed) {}),
        ) {
            RoomsScreen(home.rooms, on, {}, {}, home.status, {}, {})
        }
    }

    internal class BrokenScannerPlatform : Platform by SnapshotPlatform() {
        override val qrScanner: QrScanner = object : QrScanner {
            override suspend fun scan(): String? = error("camera busy")

            @Composable
            override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
        }
    }

    internal class ScannerPlatform : Platform by SnapshotPlatform() {
        override val qrScanner: QrScanner = object : QrScanner {
            override suspend fun scan(): String? = null

            @Composable
            override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
        }
    }

    internal fun only(model: AppModel, keep: List<AccountId>, room: RoomId = Sample.friends): AppModel = model.copy(
        rooms = model.rooms.map { view ->
            if (view.id == room) view.copy(members = view.members.filter { it.account == Sample.me || it.account in keep }) else view
        },
    )

    internal fun AppModel.withFallbackText(account: AccountId, room: RoomId = Sample.friends): AppModel {
        val entry = cards.getValue(room).getValue(account)
        val layout = entry.card.layout
        val unknown = Widget(place = Place(col = UNKNOWN_COL, row = 0, cols = 1, rows = 1), fallback = Fallback(label = "Focus", text = "Deep work"))
        val row = layout?.row.orEmpty() + unknown
        val card = entry.card.copy(layout = layout?.copy(row = row))
        return copy(cards = cards + (room to (cards.getValue(room) + (account to entry.copy(card = card)))))
    }

    internal fun AppModel.withPostOf(post: ElementId, from: AccountId, to: AccountId, room: RoomId = Sample.friends): AppModel {
        val members = cards.getValue(room)
        val element = members.getValue(from).elements.values.firstNotNullOf { it[post] }
        val entry = members.getValue(to)
        val device = entry.elements.keys.first()
        val elements = entry.elements + (device to (entry.elements.getValue(device) + (post to element)))
        val card = entry.card.copy(layout = entry.card.layout?.withoutPhotosTile())
        val mine = me?.takeIf { to == Sample.me }?.let { own ->
            own.copy(content = own.content.copy(main_card = own.content.main_card?.let { it.copy(layout = it.layout?.withoutPhotosTile()) }))
        }
        return copy(cards = cards + (room to (members + (to to entry.copy(card = card, elements = elements)))), me = mine ?: me)
    }

    internal fun Layout.withoutPhotosTile(): Layout = copy(row = row.filter { it.photos == null }, detail = detail.filter { it.photos == null })

    internal fun AppModel.onlineStale(account: AccountId): AppModel = copy(people = people + (account to people.getValue(account).copy(online = true)))

    internal fun AppModel.hidingMe(note: String): AppModel {
        val mine = checkNotNull(me)
        val seal = Incognito(note = note)
        return copy(me = mine.copy(content = mine.content.copy(incognito = seal), incognito = seal))
    }

    internal fun AppModel.sealed(account: AccountId, room: RoomId = Sample.friends): AppModel {
        val name = cards.getValue(room).getValue(account).card.name
        val sealed = MemberCard(Card(name = name), 1, emptyMap(), sealed = true)
        return copy(cards = cards + (room to (cards.getValue(room) + (account to sealed))))
    }
}

@OptIn(ExperimentalTestApi::class)
class RoomsHomeZeroSnapshotTest : RoomsHomeSnapshotBase() {
    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms")
    fun zeroRooms() = phone(roomsHome(null, edit = ::withFirstHome), ScannerPlatform(), seen = true)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms")
    fun zeroRoomsScanFailed() = phone(roomsHome(null, edit = ::withFirstHome), BrokenScannerPlatform(), seen = true) {
        onNodeWithText("Scan").performClick()
        mainClock.advanceTimeBy(OPEN_SETTLE_MS)
    }

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-open")
    fun zeroRoomsOpen() = phone(roomsHome(null, edit = ::withFirstHome), ScannerPlatform(), OPEN_HEIGHT, seen = true) {
        listOf("Maya", "Ilya", "Theo").forEach { onNodeWithText(it).performClick() }
        mainClock.advanceTimeBy(OPEN_SETTLE_MS)
    }

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-first-reading")
    fun zeroRoomsFirstReading() = zeroRooms(dark = true, wide = false, edit = ::withFirstHomeBattery)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-first-reading")
    fun zeroRoomsFirstReadingLight() = zeroRooms(dark = false, wide = false, edit = ::withFirstHomeBattery)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-first-reading")
    fun desktopZeroRoomsFirstReading() = zeroRooms(dark = true, wide = true, edit = ::withFirstHomeBattery)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-on-a-short-wide-window")
    fun desktopZeroRoomsDockedActions() = zeroRoomsDocked()

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-first-reading")
    fun desktopZeroRoomsFirstReadingLight() = zeroRooms(dark = false, wide = true, edit = ::withFirstHomeBattery)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-hidden")
    fun zeroRoomsSampleHidden() = zeroRooms(dark = true, wide = false, at = SAMPLE_AWAY)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-hidden")
    fun zeroRoomsSampleHiddenLight() = zeroRooms(dark = false, wide = false, at = SAMPLE_AWAY)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-hidden")
    fun desktopZeroRoomsSampleHidden() = zeroRooms(dark = true, wide = true, at = SAMPLE_AWAY)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-hidden")
    fun desktopZeroRoomsSampleHiddenLight() = zeroRooms(dark = false, wide = true, at = SAMPLE_AWAY)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-held")
    fun zeroRoomsSampleHeld() = held(dark = true, wide = false)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-held")
    fun zeroRoomsSampleHeldLight() = held(dark = false, wide = false)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-held")
    fun desktopZeroRoomsSampleHeld() = held(dark = true, wide = true)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-held")
    fun desktopZeroRoomsSampleHeldLight() = held(dark = false, wide = true)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-new-post")
    fun zeroRoomsSampleNewPost() = zeroRooms(dark = true, wide = false, at = SAMPLE_PHOTO)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-new-post")
    fun zeroRoomsSampleNewPostLight() = zeroRooms(dark = false, wide = false, at = SAMPLE_PHOTO)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-new-post")
    fun desktopZeroRoomsSampleNewPost() = zeroRooms(dark = true, wide = true, at = SAMPLE_PHOTO)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-new-post")
    fun desktopZeroRoomsSampleNewPostLight() = zeroRooms(dark = false, wide = true, at = SAMPLE_PHOTO)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-new-post")
    fun zeroRoomsSampleNewClip() = zeroRooms(dark = true, wide = false, at = SAMPLE_CLIP)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun zeroRoomsBetweenMatches() = zeroRooms(dark = true, wide = false, at = BETWEEN_MATCHES)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun zeroRoomsBetweenMatchesLight() = zeroRooms(dark = false, wide = false, at = BETWEEN_MATCHES)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun desktopZeroRoomsBetweenMatches() = zeroRooms(dark = true, wide = true, at = BETWEEN_MATCHES)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun desktopZeroRoomsBetweenMatchesLight() = zeroRooms(dark = false, wide = true, at = BETWEEN_MATCHES)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun desktopZeroRoomsFullHd() = zeroRooms(dark = true, wide = true, at = BETWEEN_MATCHES, size = FULL_HD_WIDTH to FULL_HD_HEIGHT)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/sample-between-matches")
    fun desktopZeroRoomsLaptop() = zeroRooms(dark = true, wide = true, at = BETWEEN_MATCHES, size = LAPTOP_WIDTH to LAPTOP_HEIGHT)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms-without-a-scanner")
    fun zeroRoomsWithoutScanner() = phone(roomsHome(null, edit = ::withFirstHome), seen = true)

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun zeroRoomsWithAWaitingJoin() = offlineWithoutRoom(dark = true)

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun zeroRoomsWithAWaitingJoinLight() = offlineWithoutRoom(dark = false)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/desktop-zero-rooms")
    fun desktopZeroRooms() = launch(computer = true)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms")
    fun zeroRoomsAfterACrash() = phone(roomsHome(null, edit = ::withFirstHome), ScannerPlatform(), seen = true, crashed = true)
}

@OptIn(ExperimentalTestApi::class)
class RoomsHomeRoomSnapshotTest : RoomsHomeSnapshotBase() {
    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun roomWithMembers() = phone(roomsHome(Sample.friends))

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/desktop-panel")
    fun desktopPanel() = rule.screen(DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = true, make = roomsHome(Sample.friends), check = TextsLaidOut) { home ->
        val page = remember { RoomPageState(SampleAgent(DemoClock()), Sample.friends, DemoClock()) }
        RoomsWithPanel(home.rooms, page, platform, {}, {}, home.status, {}, {}, {})
    }

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/full-hd-room")
    fun desktopRoomFullHd() = desktopRoom(FULL_HD_WIDTH, FULL_HD_HEIGHT)

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/ultrawide-room")
    fun desktopRoomUltrawide() = desktopRoom(ULTRAWIDE_WIDTH, ULTRAWIDE_HEIGHT)

    @Test
    @Snapshot("client-rooms-home#desktop-room-without-friends/first-room-on-a-desktop")
    fun aloneRoomDesktop() = aloneRoom(FULL_HD_WIDTH, FULL_HD_HEIGHT, samples = true)

    @Test
    @Snapshot("client-rooms-home#desktop-room-without-friends/first-room-on-a-laptop")
    fun aloneRoomLaptop() = aloneRoom(LAPTOP_WIDTH, LAPTOP_HEIGHT, samples = true)

    @Test
    @Snapshot("client-rooms-home#desktop-room-without-friends/alone-without-samples")
    fun aloneRoomDesktopWithoutSamples() = aloneRoom(FULL_HD_WIDTH, FULL_HD_HEIGHT, samples = false)

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/ultrawide-room")
    fun columnTwoPeople() = column(WIDE_WIDTH, WIDE_HEIGHT, friends = listOf(Sample.maya))

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/ultrawide-room")
    fun columnEightPeople() = column(WIDE_WIDTH, WIDE_HEIGHT) { it.withOfficeFriends() }

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/ultrawide-room")
    fun columnBesidePanel() = column(WIDE_WIDTH, WIDE_HEIGHT, friends = listOf(Sample.maya), panel = true)

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/desktop-zero-rooms")
    fun columnWithoutRooms() = rule.screen(
        WIDE_WIDTH,
        WIDE_HEIGHT,
        dark = true,
        make = roomsHome(null, edit = ::withFirstHome),
        act = { home ->
            samplePostsLent(home.rooms)
            mainClock.advanceTimeBy(SAMPLES_SETTLE_MS)
        },
        check = TextsLaidOut,
    ) { home ->
        CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
            RoomsScreen(home.rooms, ScannerPlatform(), {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }
    }

    @Test
    @Snapshot("client-rooms-home#desktop-room-without-friends/first-room-on-a-desktop")
    fun columnAlone() = aloneRoom(WIDE_WIDTH, WIDE_HEIGHT, samples = true)

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/full-hd-room")
    fun columnOnANarrowWindow() = column(NARROW_WIDTH, NARROW_HEIGHT, friends = listOf(Sample.maya))

    @Test
    @Snapshot("client-rooms-home#desktop-room-grid-follows-the-window/full-hd-room")
    fun columnBesidePanelOnANarrowWindow() = column(NARROW_WIDTH, NARROW_HEIGHT, friends = listOf(Sample.maya), panel = true)

    private fun AppModel.withOfficeFriends(): AppModel {
        val extra = listOf(Sample.anton, Sample.lena)
        val arriving = rooms.first { it.id == Sample.office }.members.filter { it.account in extra }
        return copy(
            rooms = rooms.map { if (it.id == Sample.friends) it.copy(members = it.members + arriving) else it },
            cards = cards + (Sample.friends to (cards.getValue(Sample.friends) + cards.getValue(Sample.office).filterKeys { it in extra })),
        )
    }

    private fun column(width: Int, height: Int, friends: List<AccountId>? = null, panel: Boolean = false, edit: (AppModel) -> AppModel = { it }) = rule.screen(
        width,
        height,
        dark = true,
        make = roomsHome(Sample.friends, edit = { model -> edit(friends?.let { only(model, it) } ?: model) }),
        check = TextsLaidOut,
    ) { home ->
        if (panel) {
            val page = remember { RoomPageState(SampleAgent(DemoClock()), Sample.friends, DemoClock()) }
            RoomsWithPanel(home.rooms, page, platform, {}, {}, home.status, {}, {}, {}, layout = LayoutClass.DESKTOP)
        } else {
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}, layout = LayoutClass.DESKTOP)
        }
    }

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/valid-invite")
    fun validInvite() {
        val link = demoInviteLink(Sample.SERVER, sampleBytes(300), 1, "Lisbon trip", "Maya")
        phone(make = { scope -> roomsHome(Sample.friends)(scope).also { it.rooms.openLink(link) } }, check = DialogTextsLaidOut)
    }

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/valid-invite")
    fun validInviteLight() = invite(dark = false)

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/valid-invite")
    fun validInviteDynamic() = invite(scheme = dynamicColorScheme(seedColor = DynamicSeed, isDark = true))

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/valid-invite")
    fun validInviteLongNames() = invite(room = "Weekend climbing crew from Lisbon", inviter = "Maximilian Alexander-Wolfe")

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/valid-invite")
    fun desktopValidInvite() = invite(width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT)

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview")
    fun refusedLink() = invite(link = "see you at 8")

    @Test
    @Snapshot("client-rooms-home#a-joined-room-waits-for-its-key/waiting-for-the-key")
    fun waitingForTheKey() = phone(roomsHome(Sample.bookClub))

    @Test
    @Snapshot("client-rooms-home#stale-cards-say-their-age-once/stale-card")
    fun staleCard() = phone(roomsHome(Sample.friends) { only(it, listOf(Sample.ilya)).onlineStale(Sample.ilya) })

    @Test
    @Snapshot("client-rooms-home#unknown-widgets-fall-back-to-text/unknown-widget-kind")
    fun unknownWidgetKind() = phone(roomsHome(Sample.friends) { only(it, listOf(Sample.nora)).withFallbackText(Sample.nora) })

    @Test
    @Snapshot("client-rooms-home#cards-without-a-key-collapse-to-a-row/sealed-card")
    fun sealedCard() = phone(roomsHome(Sample.friends) { only(it, listOf(Sample.theo, Sample.jonas)).sealed(Sample.jonas) })

    @Test
    @Snapshot("client-rooms-home#a-member-in-incognito-collapses-to-a-row-with-their-note/friend-hidden-with-a-note")
    fun friendHidden() = phone(roomsHome(Sample.friends) { only(it, listOf(Sample.theo, Sample.jonas)) })

    @Test
    @Snapshot("client-rooms-home#my-card-in-incognito-shows-as-hidden/hidden-with-a-note")
    fun myCardHidden() = phone(roomsHome(Sample.friends) { only(it, listOf(Sample.theo)).hidingMe("In class") })

    @Test
    @Snapshot("client-rooms-home#a-room-needing-a-newer-client-stays-readable/room-needs-an-update")
    fun roomNeedsAnUpdate() = phone(roomsHome(Sample.oldCrew))

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun homeAfterACrash() = phone(roomsHome(Sample.friends), crashed = true)

    private fun withQuick(own: OwnQuickAction) =
        roomsHome(Sample.friends) { it.copy(config = it.config.copy(quick_actions = QuickActions(own, sticker = true))) }

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun quickEditAndSticker() = phone(withQuick(OwnQuickAction.OWN_QUICK_ACTION_EDIT))

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun quickHide() = phone(withQuick(OwnQuickAction.OWN_QUICK_ACTION_HIDE))

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun quickHideAsksForHowLong() = phone(withQuick(OwnQuickAction.OWN_QUICK_ACTION_HIDE), act = {
        onNodeWithContentDescription("Hide").performClick()
        mainClock.advanceTimeBy(OPEN_SETTLE_MS)
    })

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun undoAfterATapOnAnOwnTile() = tappedOwnTile(dark = true)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun undoAfterATapOnAnOwnTileLight() = tappedOwnTile(dark = false)

    private fun tappedOwnTile(dark: Boolean) = rule.screen(
        PHONE_WIDTH,
        TAPPED_HEIGHT,
        dark,
        make = {
            val clock = DemoClock()
            val agent = SampleAgent(clock).apply { placeCoffee() }
            RoomsHomeHolders(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()), StatusState(agent, clock, TimeZone.UTC))
        },
        act = { home ->
            samplePostsLent(home.rooms)
            onAllNodesWithContentDescription("Details").onFirst().performClick()
            mainClock.advanceTimeBy(OPEN_SETTLE_MS)
            onAllNodes(hasContentDescription("Coffee", substring = true) and hasClickAction(), useUnmergedTree = true).onFirst().performClick()
            mainClock.advanceTimeBy(OPEN_SETTLE_MS)
            onNodeWithContentDescription("Undo: Coffee").assertExists()
        },
        check = TextsLaidOut,
    ) { home ->
        RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
    }
}

@OptIn(ExperimentalTestApi::class)
class RoomsHomePostsSnapshotTest : RoomsHomeSnapshotBase() {
    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/unseen")
    fun storyPillUnseen() = posted(dark = true)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/unseen")
    fun storyPillUnseenLight() = posted(dark = false)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/seen")
    fun storyPillSeen() = posted(dark = true, seen = true)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/seen")
    fun storyPillSeenLight() = posted(dark = false, seen = true)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/own-card")
    fun storyPillOwnCard() = posted(dark = true, to = Sample.me)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/unseen")
    fun storyPillWithoutNotes() = posted(dark = true, to = Sample.maya)

    @Test
    @Snapshot("client-media#off-row-live-posts-stay-in-the-pill/tile-in-the-row")
    fun storyPillTileInRow() = posted(dark = true, to = Sample.maya, inRow = true)

    @Test
    @Snapshot("client-desktop#every-gesture-has-a-mouse-path/card-without-hover-state")
    fun desktopCardHoverChangesNoColor() = desktopPointer(only = Sample.maya, inRow = false) {
        val before = cardColor()
        onNodeWithText("Maya").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HOVER_SETTLE_MS)
        assertEquals(before, cardColor(), "a card changes no color under the mouse")
    }

    @Test
    @Snapshot("client-desktop#every-gesture-has-a-mouse-path/tile-without-hover-state")
    fun desktopPhotoTileHoverChangesNoColor() = desktopPointer(only = Sample.maya, inRow = true) {
        val card = cardColor()
        val tile = tileColor()
        onNodeWithContentDescription("Photo").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HOVER_SETTLE_MS)
        assertEquals(tile, tileColor(), "a photo tile changes no color under the mouse")
        assertEquals(card, cardColor(), "the card around a hovered tile shows no hover state")
    }

    @Test
    @Snapshot("client-first-run#account-creation-failure-keeps-home-usable/offline-first-launch")
    fun pendingOffline() = launch(failure = ClientError.Offline)

    @Test
    @Snapshot("client-first-run#account-creation-failure-keeps-home-usable/offline-first-launch")
    fun pendingOfflineWithAnInviteWaiting() = launch(
        failure = ClientError.Offline,
        link = IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Lisbon trip", "Maya")),
    )

    @Test
    @Snapshot("client-first-run#account-creation-failure-keeps-home-usable/registration-limit")
    fun pendingLimited() = launch(failure = ClientError.Limit("registration_rate_limited", 10.minutes))

    @Test
    @Snapshot("client-first-run#account-creation-failure-keeps-home-usable/registration-limit")
    fun pendingLimitedPanel() = launch(
        failure = ClientError.Limit("registration_rate_limited", 10.minutes),
        act = { onNodeWithTag(CONNECTION_ICON).performClick() },
        check = SheetTextsLaidOut,
    )

    @Test
    @Snapshot("client-first-run#account-creation-failure-keeps-home-usable/registration-limit")
    fun pendingFailedPanelRussianLarge() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            launch(
                failure = ClientError.Failed("internal"),
                act = { onNodeWithTag(CONNECTION_ICON).performClick() },
                check = SheetTextsLaidOut,
                fontScale = LARGE_FONT,
            )
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    @Snapshot("client-rooms-home#own-name-is-edited-in-the-card/rename")
    fun renaming() = launch(act = { onNodeWithTag("own_name").performClick() }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-rooms-home#invite-link-opens-a-join-preview/link-starts-the-app")
    fun inviteAtLaunch() = launch(
        link = IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Lisbon trip", "Maya")),
        check = DialogTextsLaidOut,
    )
}
