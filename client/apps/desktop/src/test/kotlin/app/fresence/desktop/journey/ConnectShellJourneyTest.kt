package app.fresence.desktop.journey

import app.fresence.desktop.shell.ShellStand
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

class ConnectShellJourneyTest {
    private val stand = ShellStand()

    @BeforeTest
    fun aKnownShell() = stand.aKnownShell()

    @AfterTest
    fun close() = stand.close()

    @Test
    fun theWidgetsComeToTheShellThroughAnAgentAndLeaveIt() = journey("widgets into the shell and out", computer("ann")) { (ann) ->
        stand.helperThatFinishesWhenTold()
        ann.hasTheShell(stand)
        ann.opensTheApp()
        ann.opensDesktopWidgets()
        ann.sees("Known Shell by Ann")
        ann.connectsItsShellTwiceInARow()
        ann.sees("Helper is connecting the widgets")
        ann.looksAtAnotherSectionAndBack()
        ann.sees("Helper is connecting the widgets")
        ann.goesHomeFromTheSettings()
        ann.seesTheSign("Connecting the shell")
        stand.tellTheHelperToFinish()
        ann.seesTheSign("Widgets are connected")
        ann.opensTheShellSign()
        ann.sees("Fresence widgets are connected")
        ann.removesTheWidgets()
        ann.sees("Helper will connect the widgets")
        stand.assertUntouched()
    }
}
