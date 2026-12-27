package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals

private const val WAITING = "Deletes when you're back online"

class LeaveAccountWhileOfflineJourneyTest {
    @Test
    fun aDeletionConfirmedOfflineWaitsForTheNetwork() = journey("a deletion confirmed offline", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.showsNoNoticeWhile {
            ann.losesTheNetwork()
            ann.asksToDeleteItsAccount()
            ann.confirmsTheDeletion()
            ann.sees(WAITING)
            ann.goesBack()
            ann.stopsSeeing(WAITING)
            ann.opensSettings()
            ann.sees(WAITING)
            ann.getsTheNetworkBack()
            ann.sees("Account deleted")
        }
    }

    @Test
    fun aDeletionCancelledOfflineKeepsTheAccountOnceOnline() = journey("a deletion cancelled offline", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        ann.hasFriend(bob)
        val account = ann.model.me?.account
        ann.showsNoNoticeWhile {
            ann.losesTheNetwork()
            ann.asksToDeleteItsAccount()
            ann.confirmsTheDeletion()
            ann.sees(WAITING)
            ann.cancelsTheDeletion()
            ann.goesBack()
            ann.getsTheNetworkBack()
            ann.renamesInTheSettings("Ann stays")
            bob.sees("Ann stays")
        }
        assertEquals(account, ann.model.me?.account)
    }
}
