package app.fresence.ui.editor.city

import androidx.compose.runtime.snapshots.Snapshot
import app.fresence.model.ClientError
import app.fresence.model.PlaceSearch
import app.fresence.ui.platform.CityFix
import app.fresence.ui.platform.CityLocator
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val ontario = WeatherPlace("London", "Ontario, Canada", 429_834, -812_330)
private val england = WeatherPlace("London", "England, United Kingdom", 515_085, -1_257)
private val inKent = CityFix.Found("London", 51.3, 0.5)

private class Places(var found: List<WeatherPlace> = listOf(ontario, england), var failure: ClientError? = null) : PlaceSearch {
    val asked = mutableListOf<String>()
    var answering: CompletableDeferred<Unit>? = null

    override suspend fun searchPlaces(query: String): List<WeatherPlace> {
        asked += query
        answering?.await()
        failure?.let { throw it }
        return found
    }
}

private fun locator(fix: CityFix) = object : CityLocator {
    override suspend fun locate() = fix
}

@OptIn(ExperimentalCoroutinesApi::class)
class CityQueryTest {
    private val places = Places()

    private suspend fun CityQuery.ask(text: String): CityResults {
        type(text)
        search()
        return results
    }

    @Test
    fun oneLetterAsksNobody() = runTest {
        assertEquals(CityResults.Idle, CityQuery(places, null).ask(" L "))
        assertEquals(emptyList(), places.asked)
    }

    @Test
    fun aTypedNameShowsThePlacesBestFirst() = runTest {
        assertEquals(CityResults.Found(listOf(ontario, england)), CityQuery(places, null).ask("London "))
        assertEquals(listOf("London"), places.asked)
    }

    @Test
    fun doneNeverTakesAPlaceOfTheNameTypedBefore() = runTest {
        val query = CityQuery(places, null)
        query.ask("London")
        assertEquals(ontario, query.best)

        query.type("Londonderry")
        assertEquals(null, query.best)
    }

    private fun TestScope.letTheSearchRun() {
        Snapshot.sendApplyNotifications()
        advanceTimeBy(TypingPause * 2)
        runCurrent()
    }

    @Test
    fun doneSearchesAgainAfterAnAnswerThatNeverCame() = runTest {
        for (failure in listOf(ClientError.Offline, ClientError.Failed("weather_answer"))) {
            val places = Places(failure = failure)
            val query = CityQuery(places, null)
            backgroundScope.launch { query.follow() }
            runCurrent()
            query.type("London")
            letTheSearchRun()

            places.failure = null
            assertEquals(null, query.done())
            letTheSearchRun()

            assertEquals(CityResults.Found(listOf(ontario, england)), query.results)
            assertEquals(ontario, query.done())
            letTheSearchRun()
            assertEquals(listOf("London", "London"), places.asked)
        }
    }

    @Test
    fun donePressedAgainDoesNotRestartARunningSearch() = runTest {
        places.failure = ClientError.Offline
        val query = CityQuery(places, null)
        backgroundScope.launch { query.follow() }
        runCurrent()
        query.type("London")
        letTheSearchRun()
        places.failure = null
        places.answering = CompletableDeferred()

        repeat(3) {
            query.done()
            letTheSearchRun()
        }
        places.answering?.complete(Unit)
        runCurrent()

        assertEquals(listOf("London", "London"), places.asked)
        assertEquals(CityResults.Found(listOf(ontario, england)), query.results)
    }

    @Test
    fun anUnknownNameIsNamedBack() = runTest {
        places.found = emptyList()

        assertEquals(CityResults.Missing("Qqq"), CityQuery(places, null).ask("Qqq"))
    }

    @Test
    fun noNetworkIsToldApartFromAFailure() = runTest {
        val query = CityQuery(places, null)
        places.failure = ClientError.Offline
        assertEquals(CityResults.Offline, query.ask("London"))

        places.failure = ClientError.Failed("weather_answer")
        assertEquals(CityResults.Failed, query.ask("Londo"))
    }

    @Test
    fun theLocatedCityOffersTheNearestNamesakeFirst() = runTest {
        val query = CityQuery(places, locator(inKent))

        query.locate()
        query.search()

        assertEquals("London", query.text)
        assertEquals(CityResults.Found(listOf(england, ontario)), query.results)
    }

    @Test
    fun typingAfterAFixGoesBackToTheSearchOrder() = runTest {
        val query = CityQuery(places, locator(inKent))
        query.locate()

        assertEquals(CityResults.Found(listOf(ontario, england)), query.ask("Londo"))
    }

    @Test
    fun aFixThatArrivesAfterTheUserTypedIsIgnored() = runTest {
        val fix = CompletableDeferred<CityFix>()
        val query = CityQuery(
            places,
            object : CityLocator {
                override suspend fun locate() = fix.await()
            },
        )
        launch { query.locate() }
        runCurrent()

        query.type("Oslo")
        fix.complete(inKent)
        runCurrent()

        assertEquals("Oslo", query.text)
        assertEquals(false, query.locating)
    }

    @Test
    fun aRefusedOrMissingLocationSaysWhich() = runTest {
        val refused = CityQuery(places, locator(CityFix.Denied))
        refused.locate()
        assertEquals(CityResults.Denied, refused.results)

        val lost = CityQuery(places, locator(CityFix.Unavailable))
        lost.locate()
        assertEquals(CityResults.Unlocated, lost.results)
    }
}
