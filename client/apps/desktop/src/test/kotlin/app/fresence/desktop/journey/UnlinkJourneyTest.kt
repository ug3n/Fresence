package app.fresence.desktop.journey

import kotlin.test.Test

class UnlinkJourneyTest {
    @Test
    fun anUnlinkedComputerIsSignedOutStartsOverAndLinksAgain() =
        journey("an unlinked computer", phone("ann.phone"), computer("bob"), computer("ann")) { (phone, bob, computer) ->
            listOf(phone, bob, computer).forEach(Device::opensTheApp)
            phone.isCalled("Ann")
            bob.isCalled("Bob")
            phone.hasFriend(bob)
            computer.saysIAlreadyUseFresence()
            phone.opensDevices()
            phone.linksTheComputer(computer)
            phone.removesItsOtherDevice()
            computer.sees("This computer was signed out")
            bob.seesOneCardOf(phone)
            computer.startsOver()
            computer.isNoLongerWith(bob)
            computer.restartsTheApp()
            computer.saysIAlreadyUseFresence()
            phone.linksTheComputer(computer)
            computer.sees("Bob")
        }
}
