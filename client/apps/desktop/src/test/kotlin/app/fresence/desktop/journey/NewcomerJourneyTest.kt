package app.fresence.desktop.journey

import kotlin.test.Test

private const val ANNS = "Ann at the desk"
private const val BOBS = "Bob at the pier"
private const val CIDS = "Cid in the garden"
private const val BOBS_NEXT = "Bob back home"

class NewcomerJourneyTest {
    @Test
    fun aNewcomerSeesTheCardsOfFriendsWhoAreOff() =
        journey("a newcomer while friends are off", computer("ann"), computer("bob"), computer("cid"), phone("dan")) { (ann, bob, cid, dan) ->
            val friends = listOf(ann, bob, cid)
            friends.forEach(Device::opensTheApp)
            listOf(ann to "Ann", bob to "Bob", cid to "Cid").forEach { (friend, name) ->
                friend.isCalled(name)
                friend.changesThePhotoOnItsCard()
            }
            listOf(ann to ANNS, bob to BOBS, cid to CIDS).forEach { (friend, words) -> friend.writesOnItsCard(words) }
            ann.hasFriend(bob)
            ann.hasFriend(cid)
            ann.sees(BOBS)
            ann.sees(CIDS)
            ann.seesTheProfilePhotosOfOthers(2)

            bob.closesTheApp()
            cid.closesTheApp()
            ann.invitesFromTheRoomPanel()
            dan.opensTheApp()
            dan.isCalled("Dan")
            ann.givesTheInviteTo(dan)
            ann.closesTheInvite()
            dan.pastesTheInvite()
            dan.joins()
            dan.seesTheCards(ANNS, BOBS, CIDS)
            dan.seesTheProfilePhotosOfOthers(3)

            dan.restartsTheApp()
            dan.seesTheCards(ANNS, BOBS, CIDS)

            bob.opensTheAppAgain()
            bob.writesOnItsCard(BOBS_NEXT)
            dan.seesTheCards(ANNS, BOBS_NEXT, CIDS)
            dan.stopsSeeing(BOBS)
        }
}

private fun Device.seesTheCards(vararg words: String) = words.forEach(::sees)
