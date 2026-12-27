package app.fresence.desktop.journey

import kotlin.test.Test

class OwnCardJourneyTest {
    @Test
    fun aNewNameAndPhotoFromTheHeldCardReachTheFriend() = journey("name and photo from the held card", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.renamesOnItsCard("Alicia")
        bob.sees("Alicia")
        ann.changesThePhotoOnItsCard()
        bob.seesThePhotoOfPerson(ann)
    }
}
