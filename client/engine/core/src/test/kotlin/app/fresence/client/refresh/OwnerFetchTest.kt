package app.fresence.client.refresh

import app.fresence.client.SeededRunner
import app.fresence.client.collect.PublicSource
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testEnv
import fresence.content.v1.Element
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@RunWith(SeededRunner::class)
class OwnerFetchTest {
    @Test
    fun anAirSourceFetchesAtMostOncePerHourWhileThePresentDeviceShowsTheTile() = runTest {
        val env = testEnv()
        var fetches = 0
        val source = PublicSource(env, "air", {
            fetches++
            airElement(env.clock.now())
        }, {}, { null }, Reconnect(), Random(1), slot = 1.hours)
        env.scope.launch { source.run(MutableStateFlow(true)) }

        advanceTimeBy(3.hours)

        assertTrue(fetches in 2..3, "$fetches fetches in 3 hours")
    }

    @Test
    fun aFlightSourceAsksEveryFiveMinutesAndPublishesNothingWhenTheAircraftIsNotSeen() = runTest {
        val env = testEnv()
        var fetches = 0
        val published = mutableListOf<Element>()
        val source = PublicSource(env, "flight", {
            fetches++
            null
        }, { published += it }, { null }, Reconnect(), Random(1), slot = 5.minutes)
        env.scope.launch { source.run(MutableStateFlow(true)) }

        advanceTimeBy(30.minutes)

        assertTrue(fetches in 5..7, "$fetches fetches in 30 minutes")
        assertEquals(emptyList(), published)
    }

    @Test
    fun nothingIsFetchedWhenTheDeviceIsNotPresent() = runTest {
        val env = testEnv()
        var fetches = 0
        val source = PublicSource(env, "air", {
            fetches++
            airElement(env.clock.now())
        }, {}, { null }, Reconnect(), Random(1), slot = 1.hours)
        env.scope.launch { source.run(MutableStateFlow(false)) }

        advanceTimeBy(5.hours)

        assertEquals(0, fetches)
    }
}
