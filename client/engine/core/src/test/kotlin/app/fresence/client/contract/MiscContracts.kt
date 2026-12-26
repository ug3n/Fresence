package app.fresence.client.contract

import app.fresence.model.Agent
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.IQAIR
import app.fresence.model.IntegrationsState
import fresence.content.v1.Pack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

abstract class IntegrationKeyringContract : ContractBase() {
    private suspend fun Agent.keys(predicate: (IntegrationsState) -> Boolean): IntegrationsState = withTimeout(SLOW) { integrations.first(predicate) }

    @Test
    @Covers("integrations", "addIntegrationKey")
    fun anAddedKeyShowsAsOwnWithOnlyItsTail() = sceneCase {
        me.addIntegrationKey(IQAIR, GOOD_KEY)

        val own = me.keys { state -> state.own.any { it.provider == IQAIR } }.own.single { it.provider == IQAIR }
        assertTrue(GOOD_KEY.endsWith(own.tail))
        assertTrue(own.tail.length < GOOD_KEY.length)
        assertFalse(me.integrations.value.toString().contains(GOOD_KEY))
    }

    @Test
    @Covers("addIntegrationKey")
    fun aKeyTheProviderRejectsIsFailedAndNotSaved() = sceneCase {
        val before = me.integrations.value.own

        val failure = assertFailsWith<ClientError.Failed> { me.addIntegrationKey(IQAIR, REJECTED_KEY) }

        assertEquals("key_rejected", failure.reason)
        assertEquals(before, me.integrations.value.own)
    }

    @Test
    @Covers("addIntegrationKey")
    fun aBlankKeyIsFailedAndNotSaved() = sceneCase {
        val before = me.integrations.value.own

        assertFailsWith<ClientError.Failed> { me.addIntegrationKey(IQAIR, "  ") }

        assertEquals(before, me.integrations.value.own)
    }

    @Test
    @Covers("removeIntegrationKey")
    fun aRemovedKeyLeavesTheOwnKeys() = sceneCase {
        me.addIntegrationKey(IQAIR, GOOD_KEY)
        me.keys { state -> state.own.any { it.provider == IQAIR } }

        me.removeIntegrationKey(IQAIR)

        me.keys { state -> state.own.none { it.provider == IQAIR } }
    }
}

abstract class CardTilesContract : ContractBase() {
    @Test
    @Covers("cardsOnScreen")
    fun cardsOnScreenLeaveTheModelAsItWas() = sceneCase {
        val before = me.model.value.cards
        assertEquals(false, before[room]?.get(friend)?.sealed, "the scene has the friend's card opened")

        me.cardsOnScreen(setOf(CardKey(room, friend)))
        me.cardsOnScreen(emptySet())

        assertEquals(before, me.model.value.cards)
    }

    @Test
    @Covers("flightCallsign")
    fun aFlightNumberOfAKnownAirlineBecomesItsCallsign() = contract {
        assertEquals("AFL1234", flightCallsign("SU1234"))
        assertNull(flightCallsign("not a flight"))
    }

    @Test
    @Covers("knownAirport")
    fun anAirportIsKnownByItsCode() = contract {
        assertTrue(knownAirport("SVO"))
        assertFalse(knownAirport("ZZZ"))
        assertFalse(knownAirport(""))
    }

    @Test
    @Covers("openPack")
    fun aPublishedPackOpensByItsCode() = contract {
        val pack = Pack(id = "pack-1", name = "Evening")

        assertEquals(pack, openPack(world.publishPack(pack)))
    }

    @Test
    @Covers("openPack")
    fun aMalformedPackCodeIsAnInvalidCode() = contract {
        assertFailsWith<ClientError.InvalidCode> { openPack("short") }
        assertFailsWith<ClientError.InvalidCode> { openPack("!".repeat(22)) }
    }
}

abstract class PlaceSearchContract : ContractBase() {
    @Test
    @Covers("searchPlaces")
    fun aNameTooShortToSearchFindsNothing() = contract {
        assertEquals(emptyList(), searchPlaces(""))
        assertEquals(emptyList(), searchPlaces(" L "))
    }
}

abstract class FeedbackReaderContract : ContractBase() {
    @Test
    @Covers("feedback")
    fun reportsComeNewestFirstEachWithACode() = contract {
        signUp()

        val reports = feedback()

        assertTrue(reports.all { it.code.isNotBlank() })
        assertEquals(reports.sortedByDescending { it.createdAt }, reports)
    }
}

abstract class AppUpdatesContract : ContractBase() {
    @Test
    @Covers("updater")
    fun aBuildWithoutASelfUpdateHasNoUpdater() = contract {
        assertNull(updater)
    }
}
