package app.fresence.desktop.journey

import kotlin.test.Test

class ComputerJoinsPhoneJourneyTest {
    @Test
    fun aComputerWithARoomLeavesItAndGetsTheAccountOfThePhone() =
        journey("a computer joins a phone", phone("ann.phone"), computer("bob"), computer("ann")) { (phone, bob, computer) ->
            listOf(phone, bob, computer).forEach(Device::opensTheApp)
            bob.isCalled("Bob")
            phone.hasFriend(bob)
            computer.hasRoom("Work")
            computer.saysIAlreadyUseFresence()
            computer.leavesItsRoom("Work")
            phone.opensDevices()
            phone.linksADevice()
            phone.scans(computer)
            phone.seesThePicturesOf(computer)
            phone.confirms()
            computer.finishesLinking()
            computer.sharesTheAccountOf(phone)
            computer.sees("Bob")
            computer.stopsSeeing("Work")
        }
}
