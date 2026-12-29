package app.fresence.desktop.journey

import java.awt.Color
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours

private const val QUESTION = "what's out the window?"
private val AnnsView = Color.MAGENTA
private val BobsView = Color.GREEN

class ExchangeJourneyTest {
    @Test
    fun bothPhotosOpenForTheRoomAndGoAfterADay() = journey("an exchange of photos", phone("ann"), phone("bob"), computer("carol")) { (ann, bob, carol) ->
        listOf(ann, bob, carol).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        carol.isCalled("Carol")
        ann.hasFriend(bob)
        ann.hasFriend(carol)
        ann.lens.view = AnnsView
        bob.lens.view = BobsView
        bob.hasASlowNetwork()
        carol.hasASlowNetwork()

        ann.holdsTheCardOf("Bob")
        ann.stepsToTheExchange()
        ann.asksReady(QUESTION)
        ann.cannotStickWithoutAPhoto()
        ann.opensTheAskCamera()
        ann.goesBackDuringTheShot()
        ann.cannotStickWithoutAPhoto()
        ann.opensTheAskCamera()
        ann.shootsWithADoubleTap()
        ann.sticks()

        carol.opensTheQuestion(QUESTION)
        carol.hasAClosedQuestion()
        carol.seesNeither(AnnsView, BobsView)

        bob.opensTheQuestion(QUESTION)
        bob.tapsTheQuestionToAnswer()
        bob.goesBackDuringTheShot()
        bob.hasAClosedQuestion()
        bob.tapsTheQuestionToAnswer()
        bob.answersWithADoubleTap()

        carol.seesBothOpenTogether(AnnsView, BobsView)
        bob.seesBothPhotos(AnnsView, BobsView)
        ann.opensTheQuestion(QUESTION)
        ann.seesBothPhotos(AnnsView, BobsView)

        ann.livesFor(23.hours)
        ann.seesBothPhotos(AnnsView, BobsView)
        ann.livesFor(36.hours)
        listOf(ann, bob, carol).forEach(Device::hasNoExchange)
    }

    @Test
    fun anAnswerQueuedOfflineSurvivesAColdStart() = journey("an answer queued offline", phone("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.lens.view = AnnsView
        bob.lens.view = BobsView
        ann.holdsTheCardOf("Bob")
        ann.stepsToTheExchange()
        ann.asksReady(QUESTION)
        ann.opensTheAskCamera()
        ann.shootsWithADoubleTap()
        ann.sticks()

        bob.opensTheQuestion(QUESTION)
        bob.losesTheNetwork()
        bob.tapsTheQuestionToAnswer()
        bob.answersWithADoubleTap()
        bob.sees("Waiting for the network")
        bob.restartsTheApp()
        bob.keepsTheAnswerWaiting()
        bob.opensTheQuestion(QUESTION)
        bob.seesOnlyItsOwn(BobsView, closed = AnnsView)
        ann.hasAClosedQuestion()

        bob.getsTheNetworkBack()
        bob.seesBothPhotos(AnnsView, BobsView)
        ann.opensTheQuestion(QUESTION)
        ann.seesBothPhotos(AnnsView, BobsView)
    }
}
