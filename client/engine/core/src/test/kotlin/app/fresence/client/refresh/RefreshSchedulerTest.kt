package app.fresence.client.refresh

import app.fresence.client.TestEpoch
import app.fresence.client.TestHome
import app.fresence.client.runtime.Privacy
import app.fresence.model.AccountId
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.Card
import fresence.content.v1.Date
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val carlId = AccountId("carl".encodeUtf8())
private val inFirstSeconds = ConstRandom(0.1)
private val lateInTheDelay = ConstRandom(0.9)
private val today = Date(year = 2027, month = 1, day = 15)
private val inTwoDays = Date(year = 2027, month = 1, day = 17)

private fun TestScope.airStage(
    cards: Map<RoomId, Card> = mapOf(roomA to cardOf(airWidget)),
    members: Map<RoomId, Set<AccountId>> = mapOf(roomA to setOf(bobId, aliceId, markId)),
) = Stage(this, cards, members, mapOf(ElementId("air") to airElement(staleAir)))

private fun Viewer.onScreen(rooms: List<RoomId>) {
    view.setHost(RefreshHost.Foreground)
    view.setCards(rooms.map { CardKey(it, bobId) }.toSet())
}

class RefreshSchedulerTest {
    @Test
    fun aCardOnScreenWithAnOldValueIsFetchedAfterTheDelayAndPublishedToItsRoom() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(1.seconds)
        assertEquals(0, alice.airFetches.size, "the random delay comes first")
        advanceTimeBy(30.seconds)

        assertEquals(listOf(558 to 376), alice.airFetches.map { it.latE1 to it.lonE1 })
        val (element, rooms) = assertNotNull(alice.published[refreshedId(bobId, "air")])
        assertEquals(setOf(roomA), rooms)
        val refreshed = assertNotNull(element.refreshed)
        assertEquals(bobId.bytes, refreshed.owner_account)
        assertEquals("air", refreshed.element)
        assertEquals(120, refreshed.air?.us_aqi)
        assertEquals(6 * 3600L, element.valid_for?.getSeconds())
    }

    @Test
    fun aRefreshedAirValueNamesTheCityOnlyAsTheOwnerNamedIt() = runTest {
        for (named in listOf("Kazan", "")) {
            val owners = airElement(staleAir)
            val stage = Stage(
                this,
                mapOf(roomA to cardOf(airWidget)),
                mapOf(roomA to setOf(bobId, aliceId)),
                mapOf(ElementId("air") to owners.copy(air = owners.air?.copy(city = named))),
            )
            val alice = stage.viewer(aliceId, inFirstSeconds)
            alice.onScreen(listOf(roomA))
            advanceTimeBy(31.seconds)

            assertEquals(named, alice.published.getValue(refreshedId(bobId, "air")).first.refreshed?.air?.city)
        }
    }

    @Test
    fun aClosedAppFetchesNothingAndAnOpenedOneDoes() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size, "phone in the pocket")

        alice.onScreen(listOf(roomA))
        advanceTimeBy(31.seconds)
        assertEquals(1, alice.airFetches.size)
    }

    @Test
    fun aCardThatIsNotOnScreenIsNotRefreshed() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.view.setHost(RefreshHost.Foreground)
        alice.view.setCards(setOf(CardKey(roomB, bobId), CardKey(roomA, markId)))

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size)
    }

    @Test
    fun withoutAKeyNothingIsFetched() = runTest {
        val mark = airStage().viewer(markId, inFirstSeconds, keys = emptySet())
        mark.onScreen(listOf(roomA))

        advanceTimeBy(10.minutes)
        assertEquals(0, mark.airFetches.size)
    }

    @Test
    fun twoViewersMakeOneFetchBecauseTheSecondCancelsOnTheResult() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        val mark = stage.viewer(markId, lateInTheDelay)
        alice.onScreen(listOf(roomA))
        mark.onScreen(listOf(roomA))

        advanceTimeBy(2.minutes)

        assertEquals(1, alice.airFetches.size)
        assertEquals(0, mark.airFetches.size)
        assertEquals(1, alice.published.size)
        assertEquals(0, mark.published.size)
    }

    @Test
    fun theNextCycleStartsAfterTheLimitFromTheFriendsFetch() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(40.minutes)
        assertEquals(1, alice.airFetches.size)
        advanceTimeBy(30.minutes)
        assertEquals(2, alice.airFetches.size, "an hour after the first fetch")
    }

    @Test
    fun aValueAFriendFetchedMinutesAgoKeepsEveryoneWaiting() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        stage.plant(markId, refreshedAirElement(TestEpoch - 10.minutes), setOf(roomA))
        alice.onScreen(listOf(roomA))

        advanceTimeBy(45.minutes)
        assertEquals(0, alice.airFetches.size)
        advanceTimeBy(20.minutes)
        assertEquals(1, alice.airFetches.size)
    }

    @Test
    fun aReconnectEndsTheOfflineWaitButNotTheOneTheServerNamed() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.airFailure = ClientError.Limit("rate_limited", 20.minutes)
        alice.onScreen(listOf(roomA))
        advanceTimeBy(5.minutes)
        assertEquals(1, alice.airFetches.size)

        alice.airFailure = ClientError.Offline
        alice.reconnect.signal()
        advanceTimeBy(31.seconds)
        assertEquals(1, alice.airFetches.size, "a 429 keeps the time the server named")

        advanceTimeBy(30.minutes)
        val failed = alice.airFetches.size
        alice.airFailure = null
        alice.reconnect.signal()
        advanceTimeBy(31.seconds)

        assertEquals(failed + 1, alice.airFetches.size, "the network is back")
        assertEquals(1, alice.published.size)
    }

    @Test
    fun theTrayWaitsThreeHoursWhereAnOpenAppWaitsOne() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.view.setHost(RefreshHost.Tray)

        advanceTimeBy(30.minutes)
        assertEquals(0, alice.airFetches.size, "the value is 2 hours old, the tray limit is 3")
        advanceTimeBy(1.hours)
        assertEquals(1, alice.airFetches.size)
    }

    @Test
    fun theRefreshedElementReachesOnlyTheRoomsWhereTheOwnersCardShowsTheTile() = runTest {
        val stage = airStage(
            cards = mapOf(roomA to cardOf(airWidget), roomB to cardOf(weatherWidget)),
            members = mapOf(roomA to setOf(bobId, aliceId), roomB to setOf(bobId, aliceId)),
        )
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(31.seconds)

        assertEquals(setOf(roomA), alice.published.getValue(refreshedId(bobId, "air")).second)
    }

    @Test
    fun aTileInTwoRoomsGetsOneFetchPublishedToBoth() = runTest {
        val stage = airStage(
            cards = mapOf(roomA to cardOf(airWidget), roomB to cardOf(airWidget)),
            members = mapOf(roomA to setOf(bobId, aliceId), roomB to setOf(bobId, aliceId)),
        )
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA, roomB))

        advanceTimeBy(31.seconds)

        assertEquals(1, alice.airFetches.size)
        assertEquals(setOf(roomA, roomB), alice.published.getValue(refreshedId(bobId, "air")).second)
    }

    @Test
    fun theElementLeavesARoomWhenTheTileIsRemovedThere() = runTest {
        val stage = airStage(
            cards = mapOf(roomA to cardOf(airWidget), roomB to cardOf(airWidget)),
            members = mapOf(roomA to setOf(bobId, aliceId), roomB to setOf(bobId, aliceId)),
        )
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA, roomB))
        advanceTimeBy(31.seconds)

        stage.state.value = StageState(
            stage.state.value.members,
            mapOf(roomA to mapOf(bobId to cardOf()), roomB to mapOf(bobId to cardOf(airWidget))),
            stage.state.value.owned,
            stage.state.value.refreshed,
        )
        advanceTimeBy(1.seconds)

        assertEquals(setOf(roomB), alice.published.getValue(refreshedId(bobId, "air")).second)

        stage.state.value = StageState(
            stage.state.value.members,
            mapOf(roomA to mapOf(bobId to cardOf()), roomB to mapOf(bobId to cardOf())),
            stage.state.value.owned,
            stage.state.value.refreshed,
        )
        advanceTimeBy(1.seconds)

        assertEquals(emptySet(), alice.published.keys)
    }

    @Test
    fun aHeldElementIsNotDroppedWhileNoCardIsLoaded() = runTest {
        val stage = airStage(cards = emptyMap())
        stage.plant(aliceId, refreshedAirElement(TestEpoch), setOf(roomA))
        val alice = stage.viewer(aliceId, inFirstSeconds)

        advanceTimeBy(2.minutes)

        assertEquals(setOf(refreshedId(bobId, "air")), alice.published.keys)
    }

    @Test
    fun theElementLeavesWhenTheSharedRoomGoes() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))
        advanceTimeBy(31.seconds)
        assertEquals(1, alice.published.size)

        stage.state.value = StageState(
            mapOf(roomA to setOf(bobId, markId)),
            stage.state.value.cards,
            stage.state.value.owned,
            stage.state.value.refreshed,
        )
        advanceTimeBy(1.seconds)

        assertEquals(0, alice.published.size)
    }

    @Test
    fun weatherIsNeverRefreshedForAFriend() = runTest {
        val stage = Stage(
            this,
            mapOf(roomA to cardOf(weatherWidget)),
            mapOf(roomA to setOf(bobId, aliceId)),
            mapOf(ElementId("weather") to weatherElement(TestEpoch - 20.hours)),
        )
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size + alice.flightFetches.size)
        assertEquals(0, alice.published.size)
    }

    @Test
    fun anIncognitoDeviceDoesNotRefresh() = runTest {
        val alice = airStage().viewer(aliceId, inFirstSeconds)
        alice.privacy.value = Privacy(incognito = true)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size)
    }

    @Test
    fun aFlightBeforeTheWindowIsNotFetched() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(inTwoDays))), mapOf(roomA to setOf(bobId, aliceId)), emptyMap())
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { null })
        alice.onScreen(listOf(roomA))

        advanceTimeBy(30.minutes)
        assertEquals(0, alice.flightFetches.size)
    }

    @Test
    fun aFlightInTheWindowIsFetchedByCallsignAndAskedAgainAfterTheLimitWhenNotSeen() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), emptyMap())
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { null })
        alice.onScreen(listOf(roomA))

        advanceTimeBy(31.seconds)
        assertEquals(listOf("AFL1234"), alice.flightFetches)
        assertEquals(0, alice.published.size, "an aircraft that is not seen publishes nothing")

        advanceTimeBy(3.minutes)
        assertEquals(1, alice.flightFetches.size)
        advanceTimeBy(3.minutes)
        assertEquals(2, alice.flightFetches.size)
    }

    @Test
    fun aSeenFlightIsPublishedWithItsOwnShortLifetime() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), emptyMap())
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { flightSighting(TestEpoch, 56f, 38f, 11_000f, 800f) })
        alice.onScreen(listOf(roomA))

        advanceTimeBy(31.seconds)

        val (element, _) = assertNotNull(alice.published[refreshedId(bobId, "flight")])
        assertEquals(1800L, element.valid_for?.getSeconds())
        assertEquals(11_000f, element.refreshed?.flight?.altitude_m)
    }

    @Test
    fun aLandedFlightIsNotFetchedAgain() = runTest {
        val landed = flightSighting(TestEpoch - 10.minutes, 59.80f, 30.26f, 0f, 5f, onGround = true)
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), mapOf(ElementId("flight") to landed))
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { landed })
        alice.onScreen(listOf(roomA))

        advanceTimeBy(20.minutes)
        assertEquals(0, alice.flightFetches.size)
    }

    @Test
    fun aRandomSourceOfOneStillWaitsAtMostTheMaximumDelay() = runTest {
        val alice = airStage().viewer(aliceId, ConstRandom(0.999))
        alice.onScreen(listOf(roomA))

        advanceTimeBy(29.seconds)
        assertEquals(0, alice.airFetches.size)
        advanceTimeBy(2.seconds)
        assertEquals(1, alice.airFetches.size)
    }

    @Test
    fun friendsKeepRefreshingTheSameCellWhileTheOwnerHasBeenOfflineForDays() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(airWidget)), mapOf(roomA to setOf(bobId, aliceId, markId, carlId)), emptyMap())
        stage.plant(markId, refreshedAirElement(TestEpoch - 2.hours), setOf(roomA))
        stage.plant(carlId, refreshedAirElement(TestEpoch - 3.hours, lat = 525, lon = 134), setOf(roomA))
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(31.seconds)
        assertEquals(listOf(558 to 376), alice.airFetches.map { it.latE1 to it.lonE1 })

        advanceTimeBy(2.days)
        assertTrue(alice.airFetches.size >= 40, "an hour apart for two days, got ${alice.airFetches.size}")
        assertEquals(setOf(558 to 376), alice.airFetches.map { it.latE1 to it.lonE1 }.toSet())
    }

    @Test
    fun noCellMeansNoFetchWhenNeitherTheOwnerNorAFriendHasAValue() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(airWidget)), mapOf(roomA to setOf(bobId, aliceId)), emptyMap())
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size)
    }

    @Test
    fun aClockAheadFriendValueDoesNotMoveTheCellOrHoldBackTheRefresh() = runTest {
        val stage = Stage(this, mapOf(roomA to cardOf(airWidget)), mapOf(roomA to setOf(bobId, aliceId, markId, carlId)), emptyMap())
        stage.plant(markId, refreshedAirElement(TestEpoch - 2.hours), setOf(roomA))
        stage.plant(carlId, refreshedAirElement(TestEpoch + 3.hours, lat = 525, lon = 134), setOf(roomA))
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(31.seconds)
        assertEquals(listOf(558 to 376), alice.airFetches.map { it.latE1 to it.lonE1 })
    }

    @Test
    fun anOfflineOwnersTileIsRefreshedAtTheRememberedCellAfterNobodyViewedItForEightHours() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        advanceTimeBy(2.minutes)
        stage.expireEverything()
        advanceTimeBy(8.hours)
        assertEquals(0, alice.airFetches.size, "nothing is fetched while the card is not shown")

        alice.onScreen(listOf(roomA))
        advanceTimeBy(31.seconds)

        assertEquals(listOf(558 to 376), alice.airFetches.map { it.latE1 to it.lonE1 })
        assertNotNull(alice.published[refreshedId(bobId, "air")])
    }

    @Test
    fun aRestartedDeviceStillRemembersTheCell() = runTest {
        val home = TestHome()
        val stage = airStage()
        val before = stage.viewer(aliceId, inFirstSeconds, home = home)
        advanceTimeBy(2.minutes)
        before.stop()
        stage.expireEverything()
        advanceTimeBy(8.hours)

        val after = stage.viewer(aliceId, inFirstSeconds, home = home)
        after.onScreen(listOf(roomA))
        advanceTimeBy(31.seconds)

        assertEquals(listOf(558 to 376), after.airFetches.map { it.latE1 to it.lonE1 })
    }

    @Test
    fun aDeviceThatNeverSawAValueHasNoCellToRefreshAt() = runTest {
        val stage = airStage()
        stage.expireEverything()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        alice.onScreen(listOf(roomA))

        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size)
    }

    @Test
    fun theOwnersNewerElementWinsOverTheRememberedCell() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        advanceTimeBy(2.minutes)
        stage.expireEverything()
        advanceTimeBy(8.hours)
        val now = TestEpoch + testScheduler.currentTime.milliseconds
        stage.state.update { s -> StageState(s.members, s.cards, mapOf(ElementId("air") to airElement(now - 2.hours, lat = 525, lon = 134)), s.refreshed) }

        alice.onScreen(listOf(roomA))
        advanceTimeBy(31.seconds)

        assertEquals(listOf(525 to 134), alice.airFetches.map { it.latE1 to it.lonE1 })
    }

    @Test
    fun theRememberedCellGoesWhenTheOwnersCardNoLongerShowsTheTile() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        advanceTimeBy(2.minutes)
        assertEquals(1, alice.sync.state.value.remembered_cells.size)

        stage.showCard(roomA, cardOf())
        advanceTimeBy(2.minutes)
        assertEquals(0, alice.sync.state.value.remembered_cells.size)

        stage.showCard(roomA, cardOf(airWidget))
        stage.expireEverything()
        alice.onScreen(listOf(roomA))
        advanceTimeBy(10.minutes)
        assertEquals(0, alice.airFetches.size)
    }

    @Test
    fun theRememberedCellGoesWhenTheSharedRoomGoes() = runTest {
        val stage = airStage()
        val alice = stage.viewer(aliceId, inFirstSeconds)
        advanceTimeBy(2.minutes)

        stage.state.update { s -> StageState(mapOf(roomA to setOf(aliceId, markId)), s.cards, s.owned, s.refreshed) }
        advanceTimeBy(2.minutes)

        assertEquals(0, alice.sync.state.value.remembered_cells.size)
    }

    @Test
    fun aLandedFlightWhoseElementExpiredIsNotFetchedAgain() = runTest {
        val landed = flightSighting(TestEpoch - 10.minutes, 59.80f, 30.26f, 0f, 5f, onGround = true)
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), mapOf(ElementId("flight") to landed))
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { landed })
        advanceTimeBy(2.minutes)
        stage.expireEverything()
        advanceTimeBy(2.hours)

        alice.onScreen(listOf(roomA))
        advanceTimeBy(30.minutes)

        assertEquals(0, alice.flightFetches.size)
    }

    @Test
    fun aLandedFlightIsNotFetchedAfterARestartEither() = runTest {
        val home = TestHome()
        val landed = flightSighting(TestEpoch - 10.minutes, 59.80f, 30.26f, 0f, 5f, onGround = true)
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), mapOf(ElementId("flight") to landed))
        val before = stage.viewer(aliceId, inFirstSeconds, flight = { landed }, home = home)
        advanceTimeBy(2.minutes)
        before.stop()
        stage.expireEverything()
        advanceTimeBy(2.hours)

        val after = stage.viewer(aliceId, inFirstSeconds, flight = { landed }, home = home)
        after.onScreen(listOf(roomA))
        advanceTimeBy(30.minutes)

        assertEquals(0, after.flightFetches.size)
    }

    @Test
    fun aFlightThatNeverLandedOnThisDeviceKeepsBeingFetchedAfterItsSightingExpires() = runTest {
        val flying = flightSighting(TestEpoch - 10.minutes, 56f, 38f, 11_000f, 800f)
        val stage = Stage(this, mapOf(roomA to cardOf(flightWidget(today))), mapOf(roomA to setOf(bobId, aliceId)), mapOf(ElementId("flight") to flying))
        val alice = stage.viewer(aliceId, inFirstSeconds, flight = { null })
        advanceTimeBy(2.minutes)
        stage.expireEverything()

        alice.onScreen(listOf(roomA))
        advanceTimeBy(30.minutes)

        assertTrue(alice.flightFetches.isNotEmpty())
    }
}
