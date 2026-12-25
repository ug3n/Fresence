package app.fresence.client.catalog

import app.fresence.client.RecordingLogger
import app.fresence.client.testEnv
import app.fresence.client.vectorText
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CoversTest {
    @Test
    fun coverLookupsMatchTheSharedVectors() {
        for (case in Json.parseToJsonElement(vectorText("collect_cover")).jsonArray.map { it.jsonObject }) {
            fun text(key: String) = case[key]?.jsonPrimitive?.content.orEmpty()
            val query = CoverQuery(text("artist"), text("title"))
            val found = when (text("source")) {
                "yandex" -> decodeYandex(text("body"), query)
                "itunes" -> decodeItunes(text("body"), query)
                "youtube" -> youtubeFrame(text("link"))
                else -> error("unknown cover source")
            }
            assertEquals(text("url"), found.orEmpty(), text("name"))
        }
    }

    @Test
    fun noCatalogIsAskedWhileCoverLookupIsOff() = runTest {
        var enabled = false
        var calls = 0
        val search: CoverSearch = { _, _ -> "https://covers.invalid/cover.jpg".also { calls++ } }
        val covers = CoverResolver(testEnv(RecordingLogger()), OkHttpClient(), listOf(search, search), enabled = { enabled })

        assertNull(covers.url("Daft Punk", "One More Time"))
        advanceTimeBy(15.seconds)
        assertEquals(0, calls)

        enabled = true
        assertNull(covers.url("Daft Punk", "One More Time"))
        advanceTimeBy(15.seconds)
        assertEquals("https://covers.invalid/cover.jpg", covers.url("Daft Punk", "One More Time"))

        enabled = false
        assertNull(covers.url("Daft Punk", "One More Time"))
    }

    @Test
    fun turningCoverLookupOffStopsALookupAlreadyStarted() = runTest {
        var enabled = true
        var calls = 0
        val miss: CoverSearch = { _, _ -> null.also { calls++ }.also { enabled = false } }
        val covers = CoverResolver(testEnv(RecordingLogger()), OkHttpClient(), listOf(miss, miss), enabled = { enabled })

        covers.url("Daft Punk", "One More Time")
        advanceTimeBy(15.seconds)

        assertEquals(1, calls)
        assertFalse(covers.pending)
    }

    @Test
    fun aLookupThatTimesOutIsRetriedLikeANetworkError() = runTest {
        val log = RecordingLogger()
        var calls = 0
        val search: CoverSearch = { _, _ -> if (++calls == 1) awaitCancellation() else "https://covers.invalid/cover.jpg" }
        val covers = CoverResolver(testEnv(log), OkHttpClient(), listOf(search))

        assertNull(covers.url("Daft Punk", "One More Time"))
        advanceTimeBy(15.seconds)
        assertEquals(1, log.events.count { it == "warn:catalog_cover_lookup_failed" })
        advanceTimeBy(3.minutes)
        assertNull(covers.url("Daft Punk", "One More Time"))
        advanceTimeBy(15.seconds)

        assertEquals("https://covers.invalid/cover.jpg", covers.url("Daft Punk", "One More Time"))
        assertEquals(2, calls)
    }

    @Test
    fun aCatalogClosedForTheRegionIsSkippedAndWarnedAboutOnceADay() = runTest {
        val log = RecordingLogger()
        val asked = mutableListOf<String>()
        val covers = CoverResolver(
            testEnv(log),
            OkHttpClient(),
            listOf(
                { _, query ->
                    asked += "closed ${query.title}"
                    throw CoverCatalogBlocked("music.invalid: status 451")
                },
                { _, query ->
                    asked += "open ${query.title}"
                    "https://covers.invalid/${query.title}.jpg"
                },
            ),
        )

        covers.url("Daft Punk", "One More Time")
        advanceTimeBy(15.seconds)
        covers.url("Daft Punk", "Digital Love")
        advanceTimeBy(15.seconds)
        advanceTimeBy(25.hours)
        covers.url("Daft Punk", "Aerodynamic")
        advanceTimeBy(15.seconds)

        assertEquals("https://covers.invalid/One More Time.jpg", covers.url("Daft Punk", "One More Time"))
        assertEquals(listOf("closed One More Time", "open One More Time", "open Digital Love", "closed Aerodynamic", "open Aerodynamic"), asked)
        assertEquals(2, log.events.count { it == "warn:catalog_cover_catalog_blocked" })
        assertEquals(0, log.events.count { it.endsWith(":catalog_cover_lookup_failed") })
    }

    @Test
    fun theCatalogArtistMustBeWholeWordsOfThePlayerArtist() {
        val query = CoverQuery("Steve Lacy", "Bad Habit")

        assertFalse(query.matches(listOf("Eve"), "Bad Habit"))
        assertTrue(query.matches(listOf("Steve Lacy"), "Bad Habit"))
        assertTrue(CoverQuery("A, B & C", "Song").matches(listOf("B"), "Song"))
        assertFalse(CoverQuery("A feat. Bob", "Song").matches(listOf("B"), "Song"))
    }

    @Test
    fun aYoutubeLinkGivesItsFrame() {
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", youtubeFrame("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", youtubeFrame("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(youtubeFrame("https://example.com/watch?v=dQw4w9WgXcQ"))
    }
}
