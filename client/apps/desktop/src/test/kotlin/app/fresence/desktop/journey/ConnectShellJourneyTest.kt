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
        stand.helper("exit 1")
        ann.hasTheShell(stand)
        ann.opensTheApp()
        ann.opensDesktopWidgets()
        ann.sees("Known Shell by Ann")
        ann.connectsItsShell()
        ann.sees("Helper did not connect the widgets")
        ann.dismissesTheFailure()
        ann.connectsItsShell()
        ann.sees("Helper did not connect the widgets")

        stand.helperThatFinishesWhenTold()
        ann.triesAgainTwiceInARow()
        ann.sees("Helper is connecting the widgets")
        ann.stopsConnecting()
        ann.seesTheOfferAgain()
        stand.assertUntouched()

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
        ann.sees("Connect the widgets to Known Shell")
        stand.assertUntouched()
    }
}
