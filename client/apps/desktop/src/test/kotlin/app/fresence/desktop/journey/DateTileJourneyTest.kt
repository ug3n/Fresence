package app.fresence.desktop.journey

import kotlin.test.Test

class DateTileJourneyTest {
    @Test
    fun aDateAndThenItsTimeFromTheMenuOverItAreSavedAndReachTheFriend() = journey("a date with a time", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.addsADateToItsCard()
        bob.getsTheDateOf(ann)
        ann.leavesTheEditor()
        ann.editsTheDateOnItsCard()
        ann.addsATimeToTheDate()
        bob.getsTheDateOf(ann)
    }
}
