package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountLeaving
import app.fresence.ui.onboarding.AccountScanScreen
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.LeaveRoomsSheet
import app.fresence.ui.onboarding.LinkConfirmSheet
import app.fresence.ui.onboarding.LinkDone
import app.fresence.ui.onboarding.LinkPeer
import app.fresence.ui.onboarding.LinkWaiting
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test

private const val DESKTOP_WIDTH = 1920
private const val DESKTOP_HEIGHT = 1080
private const val PHONE_WIDTH = 390
private const val PHONE_HEIGHT = 844
private const val NARROW_WIDTH = 360
private const val NARROW_HEIGHT = 640
private const val SHORT_HEIGHT = 560
private const val CHECK = "q1w2e3r4t5y6u7i8o9p0aBcDeFgHiJkLmNoPqRsTuVw"
private const val WAITING_SPEC = "client-rooms-home#home-without-rooms-leads-to-an-invite/link-waiting"
private const val DESKTOP_SPEC = "client-settings#link-computer-shows-its-code-at-the-centre/link-a-computer-at-1920x1080dp"

private val brightViewfinder = object : QrScanner {
    override suspend fun scan(): String? = null

    @Composable
    override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) {
        Box(modifier.background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE8E4DC), Color.White))), Alignment.Center) {
            Box(Modifier.size(180.dp).background(Color(0xFF303030)))
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class LinkScanSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val camera = phone(brightViewfinder)
    private val noCamera = phone(null)

    private fun phone(scanner: QrScanner?) = object : Platform by SnapshotPlatform() {
        override val hasHover = false
        override val qrScanner = scanner
    }

    private fun russian() = Locale.setDefault(Locale.forLanguageTag("ru-RU"))

    private fun scanning(width: Int, height: Int, platform: Platform, link: String = "") = rule.screen(
        width,
        height,
        dark = true,
        make = { AccountScanState(SampleAgent(DemoClock()), link) },
        check = TextsLaidOut,
    ) { AccountScanScreen(it, platform, onBack = {}, onDone = {}, onShowCode = {}) }

    private fun still(width: Int, height: Int, dark: Boolean = true, content: @Composable () -> Unit) =
        rule.screen(width, height, dark = dark, make = {}, check = TextsLaidOut) { content() }

    private fun confirm(width: Int, height: Int, dark: Boolean, dialog: Boolean, busy: Boolean = false) = still(width, height, dark) {
        LinkConfirmSheet(CHECK, LinkPeer.Other, busy = busy, dialog = dialog, onLink = {}, onCancel = {})
    }

    private fun leave(width: Int, height: Int, rooms: List<String>, leaving: AccountLeaving? = null) = still(width, height) {
        LeaveRoomsSheet(rooms, leaving, dialog = false, onLeave = {}, onCancelLeaving = {}, onDismiss = {})
    }

    @Test
    @Snapshot(WAITING_SPEC)
    fun cameraOnAPhone() = scanning(PHONE_WIDTH, PHONE_HEIGHT, camera)

    @Test
    @Snapshot(WAITING_SPEC)
    fun cameraOnANarrowPhoneInRussian() {
        russian()
        scanning(NARROW_WIDTH, NARROW_HEIGHT, camera)
    }

    @Test
    @Snapshot(WAITING_SPEC)
    fun cameraThatReadAWrongCode() = scanning(PHONE_WIDTH, PHONE_HEIGHT, camera, link = "https://example.com/menu")

    @Test
    @Snapshot(WAITING_SPEC)
    fun pasteOnAPhoneWithoutACamera() = scanning(PHONE_WIDTH, PHONE_HEIGHT, noCamera)

    @Test
    @Snapshot(DESKTOP_SPEC)
    fun wrongPastedCodeOnAComputer() = scanning(DESKTOP_WIDTH, DESKTOP_HEIGHT, rule.platform, link = "https://example.com/menu")

    @Test
    @Snapshot(WAITING_SPEC)
    fun confirmSheetOnAPhone() = confirm(PHONE_WIDTH, PHONE_HEIGHT, dark = false, dialog = false)

    @Test
    @Snapshot(DESKTOP_SPEC)
    fun confirmDialogOnAComputer() = confirm(DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = true, dialog = true)

    @Test
    @Snapshot(WAITING_SPEC)
    fun confirmWhileLinking() = confirm(PHONE_WIDTH, PHONE_HEIGHT, dark = true, dialog = false, busy = true)

    @Test
    @Snapshot(DESKTOP_SPEC)
    fun waitingOnAComputer() = still(DESKTOP_WIDTH, DESKTOP_HEIGHT) { LinkWaiting(CHECK, LinkPeer.Other, onBack = {}) }

    @Test
    @Snapshot(DESKTOP_SPEC)
    fun doneOnAComputer() = still(DESKTOP_WIDTH, DESKTOP_HEIGHT) { LinkDone(LinkPeer.Computer, thisDevice = true, onDone = {}) }

    @Test
    @Snapshot(WAITING_SPEC)
    fun doneOnAPhoneInRussian() {
        russian()
        still(PHONE_WIDTH, PHONE_HEIGHT) { LinkDone(LinkPeer.Phone, thisDevice = true, onDone = {}) }
    }

    @Test
    @Snapshot(WAITING_SPEC)
    fun leaveOneRoom() = leave(PHONE_WIDTH, PHONE_HEIGHT, listOf("Saturday football"))

    @Test
    @Snapshot(WAITING_SPEC)
    fun leaveTenRoomsOnANarrowPhone() = leave(
        NARROW_WIDTH,
        SHORT_HEIGHT,
        listOf(
            "Saturday football and beers with everyone from the old office",
            "Family",
            "Night shift",
            "Board games",
            "Climbing",
            "Flatmates",
            "Book club",
            "Raid group",
            "Cycling",
            "Choir",
        ),
    )

    @Test
    @Snapshot(WAITING_SPEC)
    fun leaveTenRoomsInRussian() {
        russian()
        leave(
            NARROW_WIDTH,
            NARROW_HEIGHT,
            listOf("Футбол по субботам", "Семья", "Ночная смена", "Настолки", "Скалодром", "Соседи", "Книжный клуб", "Рейд", "Велосипеды", "Хор"),
        )
    }

    @Test
    @Snapshot(DESKTOP_SPEC)
    fun leaveTwoRoomsOnAComputer() = still(DESKTOP_WIDTH, DESKTOP_HEIGHT) {
        LeaveRoomsSheet(listOf("Saturday football", "Family"), leaving = null, dialog = true, onLeave = {}, onCancelLeaving = {}, onDismiss = {})
    }

    @Test
    @Snapshot(WAITING_SPEC)
    fun leavingInProgress() = leave(PHONE_WIDTH, PHONE_HEIGHT, listOf("Saturday football", "Family"), AccountLeaving.WAITING)
}
