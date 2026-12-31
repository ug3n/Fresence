package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.desktop.shell.ShellStand

private val Back = hasContentDescription("Back") and hasClickAction()
private val Section = hasText("Desktop widgets") and hasClickAction()
private val Look = hasText("Look") and hasClickAction()
private val Connect = hasText("Connect") and hasClickAction()
private val Stop = hasText("Stop") and hasClickAction()
private val RemoveTheWidgets = hasText("Remove the widgets") and hasClickAction()
private val Remove = hasText("Remove") and hasClickAction()

internal fun Device.hasTheShell(stand: ShellStand) = step("has a desktop shell") { shell = stand.host }

internal fun Device.opensDesktopWidgets() = step("opens the desktop widgets") {
    opensSettings()
    press(Section)
}

internal fun Device.connectsItsShellTwiceInARow() = step("connects its shell, pressing twice") {
    clicksTwice(Connect)
}

internal fun Device.looksAtAnotherSectionAndBack() = step("looks at another section and back") {
    press(Look)
    await("closed desktop widgets") { !shows(Connect) && !shows(Stop) }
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
