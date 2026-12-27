package app.fresence.desktop.journey

import kotlin.test.Test

class OfflineEditJourneyTest {
    @Test
    fun anEditMadeOfflineArrivesAfterTheReturnWithNoFalseErrors() = journey("an edit made offline", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        bob.sees("Ann")
        ann.showsNoNoticeWhile {
            ann.losesTheNetwork()
            ann.renamesInTheSettings("Ann at sea")
            bob.stopsSeeing("Ann at sea")
            ann.getsTheNetworkBack()
            bob.sees("Ann at sea")
        }
    }
}
