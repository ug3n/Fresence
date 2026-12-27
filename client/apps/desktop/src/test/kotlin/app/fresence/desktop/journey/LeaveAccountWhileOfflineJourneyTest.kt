package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

private const val WAITING = "Deletes when you're back online"
private const val LEAVE_WAITING = "Waiting for connection"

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

    @Test
    fun aDeviceLeavingForACodeOfflineJoinsOnceOnline() = journey("a leave for a code offline", computer("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        val left = bob.model.me?.account
        bob.leavesOfflineFor(ann)
        bob.getsTheNetworkBack()
        ann.takesIn(bob)
        assertNotEquals(left, bob.model.me?.account)
    }

    @Test
    fun aLeaveForACodeCancelledOfflineKeepsTheAccount() =
        journey("a leave for a code cancelled offline", computer("ann"), computer("bob"), computer("carol")) { (ann, bob, carol) ->
            listOf(ann, bob, carol).forEach(Device::opensTheApp)
            val account = bob.model.me?.account
            bob.leavesOfflineFor(ann)
            bob.cancelsTheLeave()
            bob.stopsSeeing(LEAVE_WAITING)
            bob.getsTheNetworkBack()
            bob.goesBack()
            bob.hasFriend(carol)
            assertEquals(account, bob.model.me?.account)
            assertEquals(1, ann.model.me?.devices?.size)
        }

    @Test
    fun aSecondCodeOfflineTakesTheDeviceInsteadOfTheFirst() =
        journey("a second code offline", computer("ann"), computer("cat"), computer("bob")) { (ann, cat, bob) ->
            listOf(ann, cat, bob).forEach(Device::opensTheApp)
            bob.leavesOfflineFor(ann)
            cat.showsACodeForANewDevice()
            bob.opensTheLinkOf(cat)
            bob.sees(LEAVE_WAITING)
            bob.getsTheNetworkBack()
            cat.takesIn(bob)
            assertEquals(1, ann.model.me?.devices?.size)
        }

    private fun Device.leavesOfflineFor(other: Device) {
        other.showsACodeForANewDevice()
        losesTheNetwork()
        opensTheLinkOf(other)
        sees(LEAVE_WAITING)
    }
}
