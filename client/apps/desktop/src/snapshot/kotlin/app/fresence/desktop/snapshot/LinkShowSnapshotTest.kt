package app.fresence.desktop.snapshot

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.onboarding.AccountShowFrame
import app.fresence.ui.onboarding.AccountShowUi
import app.fresence.ui.onboarding.LinkProblem
import app.fresence.ui.onboarding.NewShowContent
import app.fresence.ui.onboarding.NewShowUi
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test

private const val NEW_SPEC = "client-rooms-home#home-without-rooms-leads-to-an-invite/link-waiting"
private const val ACCOUNT_SPEC = "client-settings#link-computer-shows-its-code-at-the-centre/link-a-computer-at-1920x1080dp"
private const val CODE = "https://example.com/link#Qk3x9LmT2vRb7NcW4pHd8sYf"

private data class Window(val width: Int, val height: Int)

private val Desktop = Window(1440, 900)
private val LowDesktop = Window(1280, 600)
private val DefaultDesktop = Window(784, 561)
private val Phone = Window(390, 844)
private val SmallPhone = Window(360, 640)

@OptIn(ExperimentalTestApi::class)
class LinkShowSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerDark() = newShow(Desktop)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerLight() = newShow(Desktop, dark = false)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerLowWindow() = newShow(LowDesktop)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerDefaultWindowRussian() = newShow(DefaultDesktop, russian = true)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerLoading() = newShow(Desktop, NewShowUi.Making)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerArriving() = newShow(Desktop, NewShowUi.Arriving)

    @Test
    @Snapshot(NEW_SPEC)
    fun newComputerRefused() = newShow(Desktop, NewShowUi.Stopped(LinkProblem.Refused))

    @Test
    @Snapshot(NEW_SPEC)
    fun newPhoneDark() = newShow(Phone, computer = false)

    @Test
    @Snapshot(NEW_SPEC)
    fun newPhoneLight() = newShow(Phone, computer = false, dark = false)

    @Test
    @Snapshot(NEW_SPEC)
    fun newPhoneSmallRussian() = newShow(SmallPhone, computer = false, russian = true)

    @Test
    @Snapshot(NEW_SPEC)
    fun newPhoneNoConnection() = newShow(Phone, NewShowUi.Stopped(LinkProblem.Offline), computer = false)

    @Test
    @Snapshot(NEW_SPEC)
    fun newPhoneExpired() = newShow(Phone, NewShowUi.Stopped(LinkProblem.Expired), computer = false)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerDark() = accountShow(Desktop)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerLight() = accountShow(Desktop, dark = false)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerLowWindow() = accountShow(LowDesktop)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerDefaultWindowRussian() = accountShow(DefaultDesktop, russian = true)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerLoading() = accountShow(Desktop, AccountShowUi.Making)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerNoConnection() = accountShow(Desktop, AccountShowUi.Stopped(LinkProblem.Offline))

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerExpired() = accountShow(Desktop, AccountShowUi.Stopped(LinkProblem.Expired))

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountComputerRefused() = accountShow(Desktop, AccountShowUi.Stopped(LinkProblem.Refused))

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountPhoneDark() = accountShow(Phone, computer = false)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountPhoneLight() = accountShow(Phone, computer = false, dark = false)

    @Test
    @Snapshot(ACCOUNT_SPEC)
    fun accountPhoneSmallRussian() = accountShow(SmallPhone, computer = false, russian = true)

    private fun newShow(window: Window, ui: NewShowUi = NewShowUi.Showing(CODE), computer: Boolean = true, dark: Boolean = true, russian: Boolean = false) =
        localized(russian) {
            rule.screen(window.width, window.height, dark, make = {}, check = TextsLaidOut) {
                NewShowContent(ui, computer, onBack = {}, onRetry = {}, done = {})
            }
        }

    private fun accountShow(
        window: Window,
        ui: AccountShowUi = AccountShowUi.Showing(CODE),
        computer: Boolean = true,
        dark: Boolean = true,
        russian: Boolean = false,
    ) = localized(russian) {
        rule.screen(window.width, window.height, dark, make = {}, check = if (computer) DialogTextsLaidOut else TextsLaidOut) {
            AccountShowFrame(ui, computer, onClose = {}, onRetry = {}, confirm = {}, done = {}, onLinkComputer = {})
        }
    }

    private fun localized(russian: Boolean, block: () -> Unit) {
        val previous = Locale.getDefault()
        if (russian) Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }
}
