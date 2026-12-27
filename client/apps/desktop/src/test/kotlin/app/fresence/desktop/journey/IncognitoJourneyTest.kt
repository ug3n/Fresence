package app.fresence.desktop.journey

import kotlin.test.Test

class IncognitoJourneyTest {
    @Test
    fun aHiddenFriendPassesOnOnlyANewName() = journey("incognito", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.writesOnItsCard("At the pier")
        bob.sees("At the pier")
        ann.hides()
        bob.sees("Hidden")
        bob.stopsSeeing("At the pier")
        ann.writesOnItsCard("Gone fishing")
        ann.renamesInTheSettings("Alicia")
        bob.sees("Alicia")
        bob.sees("Hidden")
        bob.doesNotSee("Gone fishing")
        ann.showsUp()
        bob.sees("Gone fishing")
        bob.stopsSeeing("Hidden")
    }
}
