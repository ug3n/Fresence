package app.fresence.desktop.journey

import kotlin.test.Test

class PhoneJoinsComputerJourneyTest {
    @Test
    fun aRefusedPhoneScansAgainAndGetsTheAccountOfTheComputer() =
        journey("a phone joins a computer", computer("ann"), computer("bob"), phone("ann.phone")) { (ann, bob, phone) ->
            listOf(ann, bob, phone).forEach(Device::opensTheApp)
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.opensDevices()
            ann.linksADevice()
            phone.saysIAlreadyUseFresence()
            phone.scans(ann)
            phone.seesThePicturesOf(ann)
            ann.refuses()
            phone.sees("Refused on your other device")
            ann.linksADevice()
            phone.scans(ann)
            phone.seesThePicturesOf(ann)
            ann.confirms()
            phone.finishesLinking()
            phone.sharesTheAccountOf(ann)
            phone.sees("Bob")
        }
}
