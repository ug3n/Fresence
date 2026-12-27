package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import app.fresence.desktop.shell.HELPER_NAME
import app.fresence.desktop.shell.ShellStand

private val Section = hasText("Desktop widgets") and hasClickAction()
private val Profile = hasText("Profile") and hasClickAction()
private val Connect = hasText("Connect") and hasClickAction()
private val Stop = hasText("Stop") and hasClickAction()
private val TheHelper = hasText(HELPER_NAME) and hasClickAction()
private val RemoveTheWidgets = hasText("Remove the widgets") and hasClickAction()
private val Remove = hasText("Remove") and hasClickAction()

internal fun Device.hasTheShell(stand: ShellStand) = step("has a desktop shell") { shell = stand.host }

internal fun Device.opensDesktopWidgets() = step("opens the desktop widgets") {
    opensSettings()
    press(Section)
}

internal fun Device.connectsItsShellTwiceInARow() = step("connects its shell, pressing twice") {
    press(Connect)
    clicksTwice(TheHelper)
}

internal fun Device.looksAtAnotherSectionAndBack() = step("looks at another section and back") {
    press(Profile)
    await("closed desktop widgets") { !shows(Connect) && !shows(Stop) }
    press(Section)
}

internal fun Device.removesTheWidgets() = step("removes the widgets") {
    scrollsToAndPresses(RemoveTheWidgets)
    press(Remove)
}
