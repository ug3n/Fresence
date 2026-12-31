package app.fresence.desktop.journey

import kotlin.test.Test

class StickerJourneyTest {
    @Test
    fun aStickerStaysWithTheCardWhileItsSendIsStalled() = journey("a sticker on a stalled network", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        bob.holdsTheFriendsCard()
        bob.type("lunch")

        bob.itsNetworkStallsAfter(0)
        bob.sticksAndThePaperLeaves()
        bob.sees("lunch")

        bob.itsStalledNetworkFlowsAgain()
        ann.hasStickers("lunch")
    }

    @Test
    fun aDrawnStickerReachesTheFriendOnce() = journey("a sticker drawn on a friend's card", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)

        bob.holdsTheFriendsCard()
        bob.cannotStick()
        bob.opensTheKeyboard()
        bob.type("   ")
        bob.cannotStick()
        bob.type("lunch at one")
        bob.drawsAStroke()
        bob.takesASecondStrokeBackWithTwoFingers()
        bob.goesBack()
        bob.stopsSeeing("Stick")

        bob.holdsTheFriendsCard()
        bob.sees("lunch at one")
        bob.sticks()
        ann.hasADrawnSticker("lunch at one")
        ann.sees("lunch at one")

        bob.holdsTheFriendsCard()
        bob.type("by the old bridge")
        bob.type("by the old bridge " + "and then we walk very far ".repeat(20))
        bob.sticksWithTwoFastTaps()
        ann.hasStickers("lunch at one", "by the old bridge")
        bob.hasNoStickerLeftToSend()
        ann.hasStickers("lunch at one", "by the old bridge")
    }

    @Test
    fun aFriendsStickerIsDrawnOnAndStuckBack() = journey("a friend's sticker stuck back", phone("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.holdsTheFriendsCard()
        ann.type("lunch")
        ann.sticks()

        bob.opensTheSticker("lunch")
        bob.takesItToDraw()
        bob.sees("On Ann's sticker")
        bob.drawsOverIt()
        bob.leavesTheDrawing()
        bob.takesItToDraw()
        bob.sticksBack()

        ann.hasItBackWithAStroke("lunch")
        ann.opensTheSticker("Bob on your sticker")
    }

    @Test
    fun aFriendsStickerIsStuckBackFromAComputer() = journey("a friend's sticker stuck back from a computer", phone("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.holdsTheFriendsCard()
        ann.type("lunch")
        ann.sticks()

        bob.opensTheSticker("lunch")
        bob.takesItToDraw()
        bob.sees("On Ann's sticker")
        bob.drawsOverIt()
        bob.leavesTheDrawing()
        bob.takesItToDraw()
        bob.restoresTheDrawing()
        bob.sticksBack()

        ann.hasItBackWithAStroke("lunch")
        ann.opensTheSticker("Bob on your sticker")
    }
}
