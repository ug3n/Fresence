package app.fresence.client.collect

import app.fresence.client.SeededRunner
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import fresence.content.v1.Element
import fresence.content.v1.Weather
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val weather = Element(id = "weather", weather = Weather(place = "Berlin"))

@RunWith(SeededRunner::class)
class PublicSourceTest {
    @Test
    fun isFetchedOncePerSlotAndOnlyWhileActive() = runTest {
        val env = testEnv()
        val fetchedAt = mutableListOf<Instant>()
        val active = MutableStateFlow(true)
        val source = PublicSource(env, "weather", { weather }, { fetchedAt += env.clock.now() }, { null }, Reconnect(), Random(1))
        env.scope.launch { source.run(active) }

        advanceTimeBy(9.hours)
        val slots = fetchedAt.map { it.epochSeconds / 3.hours.inWholeSeconds }
        assertEquals(slots.distinct(), slots, "one fetch per slot")
        assertTrue(slots.size in 3..4, "$slots")

        active.value = false
        val before = fetchedAt.size
        advanceTimeBy(9.hours)
        assertEquals(before, fetchedAt.size, "nothing while the user is away")
    }

    @Test
    fun backsOffAfterATooManyRequestsAnswer() = runTest {
        val env = testEnv()
        val attempts = mutableListOf<Instant>()
        val source = PublicSource(env, "weather", {
            attempts += env.clock.now()
            throw ClientError.Limit("rate_limited", null)
        }, {}, { null }, Reconnect(), Random(1))
        env.scope.launch { source.run(MutableStateFlow(true)) }

        advanceTimeBy(8.hours)
        val gaps = attempts.zipWithNext { a, b -> b - a }
        assertTrue(gaps.size >= 4, "$gaps")
        assertTrue(gaps[1] >= gaps[0] && gaps[3] >= gaps[2], "the pause does not shrink: $gaps")
        assertTrue(gaps.first() <= 1.minutes && gaps.last() > gaps.first())
    }

    @Test
    fun aChangedInputIsFetchedAtOnceAndAnUnchangedOneWaitsForTheSlot() = runTest {
        val env = testEnv()
        val fetchedAt = mutableListOf<Instant>()
        val place = MutableStateFlow("Berlin")
        val source = PublicSource(env, "weather", { weather }, { fetchedAt += env.clock.now() }, { null }, Reconnect(), Random(1))
        env.scope.launch { source.run(MutableStateFlow(true), place) }
        advanceTimeBy(4.hours)
        val before = fetchedAt.size

        place.value = "Berlin"
        advanceTimeBy(1.minutes)
        assertEquals(before, fetchedAt.size)

        val changedAt = env.clock.now()
        place.value = "Paris"
        advanceTimeBy(1.minutes)
        assertEquals(before + 1, fetchedAt.size)
        assertEquals(changedAt, fetchedAt.last())
    }

    @Test
    fun aSourceTurningActiveWithNoOwnValueIsFetchedAtOnceNotAtItsOffset() = runTest {
        val env = testEnv()
        val fetchedAt = mutableListOf<Instant>()
        val active = MutableStateFlow(false)
        val source = PublicSource(env, "air", { weather }, { fetchedAt += env.clock.now() }, { null }, Reconnect(), LastInTheSlot, 1.hours)
        env.scope.launch { source.run(active) }
        advanceTimeBy(10.minutes)

        active.value = true
        runCurrent()
        assertEquals(listOf(env.clock.now()), fetchedAt)

        active.value = false
        runCurrent()
        active.value = true
        advanceTimeBy(1.minutes)
        assertEquals(1, fetchedAt.size, "turning active again in the same slot does not ask again")
    }

    @Test
    fun aLiveOwnValueFromThisSlotWaitsForTheNextSlot() = runTest {
        val env = testEnv()
        val fetchedAt = mutableListOf<Instant>()
        val observed = env.clock.now() - 10.minutes
        val source = PublicSource(env, "weather", { weather }, { fetchedAt += env.clock.now() }, { observed }, Reconnect(), FirstInTheSlot)
        env.scope.launch { source.run(MutableStateFlow(true)) }

        advanceTimeBy(59.minutes)
        assertTrue(fetchedAt.isEmpty(), "$fetchedAt")
        advanceTimeBy(2.minutes)
        assertEquals(listOf(Instant.fromEpochSeconds(env.clock.now().epochSeconds / 3.hours.inWholeSeconds * 3.hours.inWholeSeconds)), fetchedAt)
    }

    @Test
    fun aFailedFirstFetchRetriesWithTheBackoffNotAtTheSlot() = runTest {
        val env = testEnv()
        val attempts = mutableListOf<Instant>()
        val source = PublicSource(
            env,
            "air",
            {
                attempts += env.clock.now()
                if (attempts.size == 1) error("offline") else weather
            },
            {},
            { null },
            Reconnect(),
            LastInTheSlot,
            1.hours,
        )
        env.scope.launch { source.run(MutableStateFlow(true)) }

        advanceTimeBy(5.minutes)
        assertEquals(2, attempts.size, "$attempts")
        assertTrue(attempts[1] - attempts[0] <= 1.minutes)
    }

    @Test
    fun aFetchThatFailedOfflineIsRepeatedAsSoonAsTheNetworkComesUp() = runTest {
        val env = testEnv()
        val reconnect = Reconnect()
        var reachable = false
        val attempts = mutableListOf<Instant>()
        val source = PublicSource(env, "weather", {
            attempts += env.clock.now()
            if (reachable) weather else throw ClientError.Offline
        }, {}, { null }, reconnect, Random(1))
        env.scope.launch { source.run(MutableStateFlow(true)) }
        advanceTimeBy(5.seconds)
        assertEquals(1, attempts.size, "$attempts")

        reachable = true
        reconnect.signal()
        runCurrent()
        assertEquals(2, attempts.size, "$attempts")
        advanceTimeBy(5.minutes)
        assertEquals(2, attempts.size, "$attempts")
    }

    @Test
    fun aNewNetworkDoesNotCutTheWaitAfterATooManyRequestsAnswer() = runTest {
        val env = testEnv()
        val reconnect = Reconnect()
        var attempts = 0
        val source = PublicSource(env, "weather", {
            attempts++
            throw ClientError.Limit("rate_limited", 10.minutes)
        }, {}, { null }, reconnect, Random(1))
        env.scope.launch { source.run(MutableStateFlow(true)) }
        runCurrent()

        reconnect.signal()
        advanceTimeBy(5.minutes)
        assertEquals(1, attempts)
    }
}

private object LastInTheSlot : Random() {
    override fun nextBits(bitCount: Int) = (1 shl bitCount) - 1
}
