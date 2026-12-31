package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.desktop.shell.ShellStand

private val Back = hasContentDescription("Back") and hasClickAction()
private val Section = hasText("Desktop widgets") and hasClickAction()
private val Look = hasText("Look") and hasClickAction()
private val Send = hasContentDescription("Send") and hasClickAction()
private val Stop = hasContentDescription("Stop") and hasClickAction()
private val TryAgain = hasContentDescription("Try again") and hasClickAction()
private val Dismiss = hasContentDescription("Dismiss") and hasClickAction()
private val RemoveTheWidgets = hasText("Remove the widgets") and hasClickAction()
private val Remove = hasText("Remove") and hasClickAction()

internal fun Device.hasTheShell(stand: ShellStand) = step("has a desktop shell") { shell = stand.host }

internal fun Device.opensDesktopWidgets() = step("opens the desktop widgets") {
    opensSettings()
    press(Section)
}

internal fun Device.connectsItsShell() = step("connects its shell") { press(Send) }

internal fun Device.connectsItsShellTwiceInARow() = step("connects its shell, pressing twice") {
    clicksTwice(Send)
}

internal fun Device.dismissesTheFailure() = step("dismisses the failed run") { press(Dismiss) }

internal fun Device.triesAgainTwiceInARow() = step("tries again, pressing twice") {
    clicksTwice(TryAgain)
}

internal fun Device.stopsConnecting() = step("stops the agent") { press(Stop) }

internal fun Device.seesTheOfferAgain() = step("sees the offer to connect again") {
    await("the offer to connect") { shows(Send) && !shows(Stop) }
}

internal fun Device.looksAtAnotherSectionAndBack() = step("looks at another section and back") {
    press(Look)
    await("closed desktop widgets") { !shows(Send) && !shows(Stop) }
    press(Section)
}

internal fun Device.goesHomeFromTheSettings() = step("goes home from the settings") {
    press(Back)
}

internal fun Device.opensTheShellSign() = step("opens the sign of the shell") {
    press(hasTestTag(AGENT_SIGN))
}

internal fun Device.removesTheWidgets() = step("removes the widgets") {
    scrollsToAndPresses(RemoveTheWidgets)
    press(Remove)
}
