package app.fresence.client.catalog

import app.fresence.client.FakeHost
import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.vectorText
import app.fresence.model.ClientError
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val DAY_START = 1_799_971_200L
private const val HOURS_SERVED = 72

private fun forecast(): String {
    fun column(value: (Int) -> String) = List(HOURS_SERVED, value).joinToString(",", "[", "]")
    val code = column {
        when (it) {
            9 -> "61"
            10 -> "51"
            11 -> "61"
            13 -> "4"
            else -> "3"
        }
    }
    val precip = column {
        if (it == 9) {
            "0.6"
        } else if (it == 10) {
            "0.1"
        } else {
            "0.0"
        }
    }
    val cloud = column {
        if (it == 9) {
            "27.0"
        } else if (it == 10) {
            "60.0"
        } else {
            "100.0"
        }
    }
    return """{
        "hourly": {
            "time": ${column { (DAY_START + it * 3600).toString() }},
            "temperature_2m": ${column { "$it.5" }},
            "weather_code": $code,
            "precipitation": $precip,
            "cloud_cover": $cloud,
            "wind_speed_10m": ${column { (10 + it).toString() }},
            "wind_direction_10m": ${column { "180.0" }}
        },
        "daily": {
            "time": [$DAY_START, ${DAY_START + 86400}, ${DAY_START + 2 * 86400}],
            "sunrise": [${DAY_START + 21600}, ${DAY_START + 86400 + 21700}, ${DAY_START + 2 * 86400 + 21800}],
            "sunset": [${DAY_START + 61200}, ${DAY_START + 86400 + 61300}, null]
        }
    }"""
}

class WeatherFetcherTest {
    private val berlin = WeatherPlace(name = "Berlin", lat_e4 = 525_200, lon_e4 = 134_100)
    private val host = FakeHost()
    private val log = RecordingLogger()
    private val http = OkHttpClient()

    @AfterTest
    fun stop() = host.close()

    private fun TestScope.weather() = WeatherFetcher(
        http,
        "test",
        log,
        TestClock(testScheduler),
        WeatherUrls("${host.url}/v1/search", listOf("${host.url}/ip", "${host.url}/ip2"), "${host.url}/v1/forecast"),
    )

    private fun serveBerlin() {
        host.serve("/v1/forecast", forecast())
    }

    @Test
    fun weatherConditionsMatchTheSharedVectors() {
        for (case in Json.parseToJsonElement(vectorText("collect_weather")).jsonArray.map { it.jsonObject }) {
            val condition = case["condition"]?.jsonPrimitive?.contentOrNull
                ?.let { WeatherCondition.valueOf("WEATHER_CONDITION_" + it.uppercase()) }
            assertEquals(
                condition,
                conditionOf(
                    case.getValue("code").jsonPrimitive.int,
                    case.getValue("precip_mm").jsonPrimitive.double,
                    case.getValue("cloud_cover").jsonPrimitive.double,
                ),
                case.toString(),
            )
        }
    }

    @Test
    fun pickedPlaceShows48HoursFromTheCurrentHourWithWindAndDays() = runTest {
        serveBerlin()

        val element = weather().fetch(berlin)

        assertEquals("weather", element.id)
        val weather = assertNotNull(element.weather)
        assertEquals("Berlin", weather.place)
        assertEquals(48, weather.hours.size)
        val first = weather.hours.first()
        assertEquals(TestEpoch.epochSeconds, assertNotNull(first.at).epochSecond)
        assertEquals(8.5f, first.temp_c)
        assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, first.condition)
        assertEquals(0.6f, first.precip_mm)
        assertEquals(18, first.wind_kmh)
        assertEquals(180, first.wind_dir_deg)
        assertEquals(3, weather.days.size)
        assertEquals(DAY_START + 21600, assertNotNull(weather.days[0].sunrise).epochSecond)
        assertEquals(DAY_START + 61200, assertNotNull(weather.days[0].sunset).epochSecond)
        assertNull(weather.days[2].sunset)
    }

    @Test
    fun hoursOfTheModelAreNotShownBeforeTheCurrentOneAndUnknownCodesAreSkipped() = runTest {
        serveBerlin()

        val weather = assertNotNull(weather().fetch(berlin).weather)

        val starts = weather.hours.map { assertNotNull(it.at).epochSecond }
        assertEquals(false, (DAY_START + 7 * 3600) in starts, "the hour that ended is gone")
        assertEquals(false, (DAY_START + 13 * 3600) in starts, "weather code 4 does not exist")
        assertEquals(DAY_START + 56 * 3600, starts.last())
    }

    @Test
    fun drizzleUnderABrokenSkyAndRainWithoutAnAmountShowTheSky() = runTest {
        serveBerlin()

        val hours = assertNotNull(weather().fetch(berlin).weather).hours.associateBy { assertNotNull(it.at).epochSecond }

        assertEquals(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, hours.getValue(DAY_START + 9 * 3600).condition)
        assertEquals(WeatherCondition.WEATHER_CONDITION_PARTLY, hours.getValue(DAY_START + 10 * 3600).condition)
    }

    @Test
    fun noPickedPlaceIsLocatedByTheIpAndCarriesNoPlaceName() = runTest {
        host.serve("/ip", """{"success": true, "city": "Bishkek", "latitude": 42.87, "longitude": 74.59}""")
        host.serve("/v1/forecast", forecast())

        val weather = assertNotNull(weather().fetch(null).weather)

        assertEquals("", weather.place)
        assertEquals(48, weather.hours.size)
        assertNull(host.requests["/v1/search"])
    }

    @Test
    fun aRateLimitedIpServiceHandsOverToTheNextOne() = runTest {
        host.statuses["/ip"] = 429
        host.serve("/ip2", """{"city": "Osh", "latitude": 40.51, "longitude": 72.8}""")
        host.serve("/v1/forecast", forecast())

        assertEquals(48, assertNotNull(weather().fetch(null).weather).hours.size)
        assertEquals(1, host.requests["/ip2"])
    }

    @Test
    fun everyIpServiceFailingFailsTheFetch() = runTest {
        host.serve("/ip", """{"success": false, "message": "limit"}""")
        host.statuses["/ip2"] = 500

        assertFailsWith<ClientError> { weather().fetch(null) }
    }

    @Test
    fun searchTellsNamesakesApartByRegionAndCountry() = runTest {
        host.serve(
            "/v1/search",
            """{"results": [
                {"name": "Springfield", "latitude": 39.80172, "longitude": -89.64371, "admin1": "Illinois", "country": "United States"},
                {"name": "Berlin", "latitude": 52.52, "longitude": 13.41, "admin1": "Berlin", "country": "Germany"},
                {"name": "Nowhere", "latitude": 1.0, "longitude": 2.0}
            ]}""",
        )

        val found = weather().search(" Spring ", "en")

        assertEquals(
            listOf(
                WeatherPlace("Springfield", "Illinois, United States", 398_017, -896_437),
                WeatherPlace("Berlin", "Germany", 525_200, 134_100),
                WeatherPlace("Nowhere", "", 10_000, 20_000),
            ),
            found,
        )
    }

    @Test
    fun aQueryOfOneLetterAsksNobody() = runTest {
        assertEquals(emptyList(), weather().search("B", "en"))

        assertNull(host.requests["/v1/search"])
    }

    @Test
    fun tooManyRequestsKeepsTheRetryAfterOfTheAnswer() = runTest {
        host.statuses["/v1/forecast"] = 429
        host.retryAfters["/v1/forecast"] = "120"

        val limit = assertFailsWith<ClientError.Limit> { weather().fetch(berlin) }

        assertEquals(120.seconds, limit.retryAfter)
    }

    @Test
    fun serverTroubleIsOfflineAndAnUnreadableAnswerIsFailed() = runTest {
        host.statuses["/v1/forecast"] = 503

        assertEquals(ClientError.Offline, assertFailsWith<ClientError> { weather().fetch(berlin) })

        host.statuses.remove("/v1/forecast")
        host.serve("/v1/forecast", "not json")
        assertEquals("weather_answer", assertFailsWith<ClientError.Failed> { weather().fetch(berlin) }.reason)
        assertEquals(listOf("error:catalog_weather_answer_unreadable"), log.events)
    }

    @Test
    fun anAnswerWithoutUsableHoursIsFailed() = runTest {
        host.serve("/v1/forecast", """{"hourly": {"time": [1], "temperature_2m": [1.0], "weather_code": [0]}}""")

        assertEquals("weather_answer", assertFailsWith<ClientError.Failed> { weather().fetch(berlin) }.reason)
    }

    @Test
    fun wmoCodesMapOntoConditions() {
        fun wet(code: Int) = conditionOf(code, 0.4, 100.0)
        assertEquals(WeatherCondition.WEATHER_CONDITION_CLEAR, wet(0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, wet(1))
        assertEquals(WeatherCondition.WEATHER_CONDITION_PARTLY, wet(2))
        assertEquals(WeatherCondition.WEATHER_CONDITION_FOG, wet(45))
        assertEquals(WeatherCondition.WEATHER_CONDITION_DRIZZLE, wet(55))
        assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, wet(65))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SHOWERS, wet(82))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW, wet(75))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, wet(77))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, wet(85))
        assertEquals(WeatherCondition.WEATHER_CONDITION_THUNDER, wet(95))
        assertEquals(WeatherCondition.WEATHER_CONDITION_HAIL, wet(96))
        assertNull(wet(4))
    }

    @Test
    fun intensityCodesOfOneKindShareACondition() {
        fun wet(code: Int) = conditionOf(code, 0.4, 100.0)
        listOf(51, 53, 55).forEach { assertEquals(WeatherCondition.WEATHER_CONDITION_DRIZZLE, wet(it), "code $it") }
        listOf(61, 63, 65).forEach { assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, wet(it), "code $it") }
        listOf(80, 81, 82).forEach { assertEquals(WeatherCondition.WEATHER_CONDITION_SHOWERS, wet(it), "code $it") }
        listOf(71, 73, 75).forEach { assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW, wet(it), "code $it") }
        listOf(85, 86).forEach { assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, wet(it), "code $it") }
    }

    @Test
    fun freezingDrizzleAndFreezingRainAreFreezingRain() {
        listOf(56, 57, 66, 67).forEach {
            assertEquals(WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, conditionOf(it, 0.4, 100.0), "code $it")
            assertEquals(WeatherCondition.WEATHER_CONDITION_PARTLY, conditionOf(it, 0.0, 60.0), "code $it without an amount")
        }
    }

    @Test
    fun heavyThunderstormIsThunderAndHailCodesStayHail() {
        assertEquals(WeatherCondition.WEATHER_CONDITION_THUNDER, conditionOf(97, 3.0, 100.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_THUNDER, conditionOf(95, 3.0, 100.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_HAIL, conditionOf(96, 3.0, 100.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_HAIL, conditionOf(99, 3.0, 100.0))
    }

    @Test
    fun aSnowShareBetweenAFifthAndFourFifthsOfThePrecipitationIsSleet() {
        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, conditionOf(61, 1.0, 100.0, 0.35))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, conditionOf(73, 1.0, 100.0, 0.35))
        assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, conditionOf(61, 1.0, 100.0, 0.07))
        assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, conditionOf(61, 1.0, 100.0, 0.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW, conditionOf(73, 1.0, 100.0, 0.7))
        assertEquals(WeatherCondition.WEATHER_CONDITION_THUNDER, conditionOf(95, 1.0, 100.0, 0.35))
        assertEquals(WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, conditionOf(66, 1.0, 100.0, 0.35))
        assertEquals(WeatherCondition.WEATHER_CONDITION_RAIN, conditionOf(61, 1.0, 100.0, null))
    }

    @Test
    fun snowGrainsMixedWithRainAreSleet() {
        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, conditionOf(77, 1.0, 100.0, 0.35))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, conditionOf(77, 1.0, 100.0, 0.7))
    }

    @Test
    fun theSleetBoundsAreInclusiveDespiteFloatError() {
        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, conditionOf(61, 1.5, 100.0, 0.21))
        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, conditionOf(73, 1.0, 100.0, 0.56))
    }

    @Test
    fun anHourReadsPrecipitationSnowfallGustsAndItsCodeFromTheRowThatEndsIt() = runTest {
        val hour = firstHour(
            "weather_code" to "[3, 61, 3]",
            "precipitation" to "[0.0, 1.0, 0.0]",
            "snowfall" to "[0.0, 0.35, 0.0]",
            "wind_gusts_10m" to "[10.0, 55.4, 12.0]",
        )

        assertEquals(WeatherCondition.WEATHER_CONDITION_SLEET, hour.condition)
        assertEquals(1.0f, hour.precip_mm)
        assertEquals(0.35f, hour.snow_cm)
        assertEquals(55, hour.gust_kmh)
    }

    @Test
    fun anHourWhoseNextRowIsDryHasNoRainEvenWhenItsOwnCodeSaysRain() = runTest {
        val hour = firstHour(
            "weather_code" to "[61, 3, 3]",
            "precipitation" to "[2.0, 0.0, 0.0]",
            "cloud_cover" to "[100.0, 100.0, 100.0]",
        )

        assertEquals(WeatherCondition.WEATHER_CONDITION_CLOUDS, hour.condition)
        assertEquals(0f, hour.precip_mm)
    }

    @Test
    fun theLastRowIsDroppedBecauseNoNextRowCoversItsHour() = runTest {
        host.serve("/v1/forecast", hourlyJson("precipitation" to "[0.0, 0.0, 2.0]", "wind_gusts_10m" to "[0.0, 0.0, 40.0]"))

        val hours = assertNotNull(weather().fetch(berlin).weather).hours

        assertEquals(listOf(TestEpoch.epochSeconds, TestEpoch.epochSeconds + 3600), hours.map { assertNotNull(it.at).epochSecond })
        assertEquals(listOf(0f, 2.0f), hours.map { it.precip_mm })
        assertEquals(listOf(0, 40), hours.map { it.gust_kmh })
    }

    @Test
    fun anHourWhoseNextRowIsDryHasNoThunderEvenWhenItsOwnCodeSaysThunder() = runTest {
        for (code in listOf(95, 96, 97, 99)) {
            val hour = firstHour(
                "weather_code" to "[$code, 3, 3]",
                "precipitation" to "[2.0, 0.0, 0.0]",
                "cloud_cover" to "[100.0, 100.0, 100.0]",
            )

            assertEquals(WeatherCondition.WEATHER_CONDITION_CLOUDS, hour.condition, "code $code")
        }
    }

    @Test
    fun visibilityIsSentInHundredsOfMetersOnlyBelowTenKilometers() = runTest {
        suspend fun hm(meters: String) = firstHour("visibility" to "[$meters, 0.0, 0.0]").visibility_hm
        assertEquals(1, hm("40.0"))
        assertEquals(2, hm("250.0"))
        assertEquals(99, hm("9999.0"))
        assertEquals(0, hm("10000.0"))
        assertEquals(0, hm("24140.0"))
        assertEquals(0, firstHour().visibility_hm)
    }

    @Test
    fun cloudCoverGoesInStepsOfFiveAndFeelsLikeInWholeDegrees() = runTest {
        val hour = firstHour(
            "temperature_2m" to "[-3.4, 0.0, 0.0]",
            "apparent_temperature" to "[-8.6, 0.0, 0.0]",
            "cloud_cover" to "[37.0, 0.0, 0.0]",
            "cloud_cover_low" to "[38.0, 0.0, 0.0]",
        )

        assertEquals(-9, hour.feels_c)
        assertEquals(35, hour.cloud_pct)
        assertEquals(40, hour.cloud_low_pct)
    }

    @Test
    fun feelsLikeFallsBackToTheAirTemperatureAndWindIsWholeNumbers() = runTest {
        val hour = firstHour(
            "temperature_2m" to "[21.6, 0.0, 0.0]",
            "wind_speed_10m" to "[17.5, 0.0, 0.0]",
            "wind_direction_10m" to "[359.6, 0.0, 0.0]",
        )

        assertEquals(22, hour.feels_c)
        assertEquals(18, hour.wind_kmh)
        assertEquals(360, hour.wind_dir_deg)
    }

    @Test
    fun theForecastRequestAsksForEveryHourlyVariable() = runTest {
        serveBerlin()

        weather().fetch(berlin)

        val query = URLDecoder.decode(host.queries.getValue("/v1/forecast"), "UTF-8")
        val asked = query.substringAfter("hourly=").substringBefore("&").split(",")
        val wanted = listOf("snowfall", "visibility", "wind_gusts_10m", "apparent_temperature", "cloud_cover", "cloud_cover_low")
        assertEquals(wanted, wanted.filter { it in asked })
    }

    private suspend fun TestScope.firstHour(vararg columns: Pair<String, String>): WeatherHour {
        host.serve("/v1/forecast", hourlyJson(*columns))
        return assertNotNull(weather().fetch(berlin).weather).hours.first()
    }

    private fun hourlyJson(vararg columns: Pair<String, String>): String {
        val start = TestEpoch.epochSeconds
        val defaults = mapOf(
            "time" to "[$start, ${start + 3600}, ${start + 7200}]",
            "temperature_2m" to "[1.0, 1.0, 1.0]",
            "weather_code" to "[3, 3, 3]",
        )
        return (defaults + columns).entries.joinToString(",", """{"hourly": {""", "}}") { (name, values) -> "\"$name\": $values" }
    }

    @Test
    fun skyReplacesPrecipitationThatCannotBeFalling() {
        assertEquals(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, conditionOf(51, 0.1, 27.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_DRIZZLE, conditionOf(51, 0.1, 90.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_PARTLY, conditionOf(61, 0.0, 60.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_PARTLY, conditionOf(95, 0.0, 60.0))
        assertEquals(WeatherCondition.WEATHER_CONDITION_CLOUDS, conditionOf(99, 0.0, 100.0))
    }
}

private const val FINAL_FEN = "8/8/p4R2/3k4/8/r4P2/2p2PKP/8 w - - 0 31"
private const val STATS = """{
    "chess_daily": {"last": {"rating": 776}, "record": {"win": 1, "loss": 0, "draw": 1}},
    "chess_rapid": {"last": {"rating": 1225}, "best": {"rating": 1272}, "record": {"win": 85, "loss": 79, "draw": 5}},
    "chess_blitz": {"last": {"rating": 922}, "best": {"rating": 1082}, "record": {"win": 1, "loss": 4, "draw": 0}},
    "fide": 0,
    "tactics": {"highest": {"rating": 1869}, "lowest": {"rating": 400}}
}"""

private fun rated(
    timeClass: String,
    end: Long,
    mineWhite: Boolean,
    myRating: Int,
    myResult: String,
    theirResult: String,
    rated: Boolean = true,
    rules: String = "chess",
    fen: String = FINAL_FEN,
): String {
    val me = """{"username": "Pawnstorm", "rating": $myRating, "result": "$myResult"}"""
    val them = """{"username": "rookie42", "rating": 1283, "result": "$theirResult"}"""
    val (white, black) = if (mineWhite) me to them else them to me
    return """{"url": "https://www.chess.com/game/live/$end", "fen": "$fen", "time_class": "$timeClass",
        "rules": "$rules", "rated": $rated, "end_time": $end, "white": $white, "black": $black}"""
}

private fun manyGames(n: Int, endBase: Long) = List(n) { rated("rapid", endBase + it, true, 1000 + it, "win", "resigned") }

class ChessFetcherTest {
    private val host = FakeHost()
    private val log = RecordingLogger()

    @AfterTest
    fun stop() = host.close()

    private fun chess() = ChessFetcher(OkHttpClient(), "test", log, "${host.url}/pub")

    private fun serve(months: Map<String, List<String>>, order: List<String> = months.keys.toList(), user: String = "pawnstorm") {
        host.serve("/pub/player/$user/stats", STATS)
        host.serve("/pub/player/$user/games/archives", """{"archives": [${order.joinToString { "\"${host.url}/pub/player/$user/games/$it\"" }}]}""")
        months.forEach { (month, games) -> host.serve("/pub/player/$user/games/$month", """{"games": [${games.joinToString()}]}""") }
    }

    private fun played(month: String) = host.requests["/pub/player/pawnstorm/games/$month"] ?: 0

    @Test
    fun elementComesFromTheBusiestModeAndItsRatedGames() = runTest {
        serve(
            mapOf(
                "2026/08" to listOf(rated("rapid", 100, true, 1190, "win", "resigned")),
                "2026/09" to listOf(
                    rated("rapid", 300, false, 1225, "win", "checkmated"),
                    rated("blitz", 250, true, 900, "win", "timeout"),
                    rated("rapid", 200, true, 1202, "checkmated", "win"),
                    rated("rapid", 1500, true, 1999, "win", "resigned", rated = false),
                    rated("rapid", 1600, true, 1998, "win", "resigned", rules = "chess960"),
                ),
            ),
        )

        val element = chess().fetch("Pawnstorm")

        assertEquals("chess", element.id)
        val chess = assertNotNull(element.chess)
        assertEquals("pawnstorm", chess.user)
        assertEquals(ChessMode.CHESS_MODE_RAPID, chess.mode)
        assertEquals(1225, chess.rating)
        assertEquals(1272, chess.best)
        assertEquals(listOf(1190, 1202, 1225), chess.history)
        val last = assertNotNull(chess.last)
        assertEquals(ChessColor.CHESS_COLOR_BLACK, last.color)
        assertEquals(ChessResult.CHESS_RESULT_WIN, last.result)
        assertEquals(ChessEnding.CHESS_ENDING_CHECKMATE, last.ending)
        assertEquals("rookie42", last.opponent)
        assertEquals(1283, last.opponent_rating)
        assertEquals(30, last.moves)
        assertEquals(FINAL_FEN, last.fen)
        assertEquals(23, last.delta)
        assertEquals(Instant.fromEpochSeconds(300).epochSeconds, assertNotNull(last.ended_at).epochSecond)
        assertEquals("https://www.chess.com/game/live/300", last.url)
    }

    @Test
    fun moveCountIsTheFullmoveNumberWhenWhiteMovedLast() = runTest {
        val whiteMovedLast = "8/8/p4R2/3k4/8/r4P2/2p2PKP/8 b - - 0 31"
        serve(mapOf("2026/09" to listOf(rated("rapid", 100, true, 1200, "win", "resigned", fen = whiteMovedLast))))

        assertEquals(31, assertNotNull(chess().fetch("pawnstorm").chess?.last).moves)
    }

    @Test
    fun theOnlyGameHasNoDelta() = runTest {
        serve(mapOf("2026/09" to listOf(rated("rapid", 100, true, 1200, "win", "resigned"))))

        assertEquals(0, assertNotNull(chess().fetch("pawnstorm").chess?.last).delta)
    }

    @Test
    fun historyStopsAtFortyGamesAndClosedMonthsAreFetchedOnce() = runTest {
        serve(mapOf("2026/07" to manyGames(30, 1000), "2026/08" to manyGames(30, 2000), "2026/09" to manyGames(30, 3000)))
        val fetcher = chess()

        val history = assertNotNull(fetcher.fetch("pawnstorm").chess).history
        fetcher.fetch("pawnstorm")

        assertEquals(40, history.size)
        assertEquals(1020 to 1029, history.first() to history.last())
        assertEquals(0, played("2026/07"), "forty games were already in August and September")
        assertEquals(2, played("2026/09"), "the current month still changes")
        assertEquals(1, played("2026/08"))
    }

    @Test
    fun anotherPlayerDropsTheClosedMonthsOfTheFirst() = runTest {
        serve(mapOf("2026/07" to manyGames(5, 1000), "2026/08" to manyGames(5, 2000), "2026/09" to manyGames(5, 3000)))
        serve(mapOf("2026/09" to manyGames(5, 3000)), user = "other")
        val fetcher = chess()

        fetcher.fetch("pawnstorm")
        fetcher.fetch("other")
        fetcher.fetch("pawnstorm")

        assertEquals(2, played("2026/08"))
    }

    @Test
    fun historyLooksBackAtMostSixMonths() = runTest {
        val order = (1..9).map { "2026/%02d".format(it) }
        serve(order.associateWith { emptyList<String>() } + ("2026/01" to listOf(rated("rapid", 100, true, 1100, "win", "resigned"))), order)

        val chess = assertNotNull(chess().fetch("pawnstorm").chess)

        assertNull(chess.last)
        assertEquals(emptyList(), chess.history)
        assertEquals(6, order.sumOf { played(it) })
    }

    @Test
    fun endingsNameHowTheLoserLost() {
        val cases = listOf(
            Triple("win", "checkmated", ChessResult.CHESS_RESULT_WIN to ChessEnding.CHESS_ENDING_CHECKMATE),
            Triple("win", "resigned", ChessResult.CHESS_RESULT_WIN to ChessEnding.CHESS_ENDING_RESIGN),
            Triple("win", "timeout", ChessResult.CHESS_RESULT_WIN to ChessEnding.CHESS_ENDING_TIMEOUT),
            Triple("win", "abandoned", ChessResult.CHESS_RESULT_WIN to ChessEnding.CHESS_ENDING_ABANDON),
            Triple("checkmated", "win", ChessResult.CHESS_RESULT_LOSS to ChessEnding.CHESS_ENDING_CHECKMATE),
            Triple("resigned", "win", ChessResult.CHESS_RESULT_LOSS to ChessEnding.CHESS_ENDING_RESIGN),
            Triple("timeout", "win", ChessResult.CHESS_RESULT_LOSS to ChessEnding.CHESS_ENDING_TIMEOUT),
            Triple("abandoned", "win", ChessResult.CHESS_RESULT_LOSS to ChessEnding.CHESS_ENDING_ABANDON),
            Triple("agreed", "agreed", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("repetition", "repetition", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("stalemate", "stalemate", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("insufficient", "insufficient", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("50move", "50move", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("timevsinsufficient", "insufficient", ChessResult.CHESS_RESULT_DRAW to ChessEnding.CHESS_ENDING_DRAW),
            Triple("win", "kingofthehill", ChessResult.CHESS_RESULT_WIN to ChessEnding.CHESS_ENDING_UNSPECIFIED),
        )
        for ((mine, theirs, want) in cases) {
            assertEquals(want, resultOf(mine) to endingOf(mine, theirs), "$mine vs $theirs")
        }
    }

    @Test
    fun tooManyRequestsKeepsTheRetryAfterOfTheAnswer() = runTest {
        host.statuses["/pub/player/pawnstorm/stats"] = 429
        host.retryAfters["/pub/player/pawnstorm/stats"] = "90"

        assertEquals(90.seconds, assertFailsWith<ClientError.Limit> { chess().fetch("pawnstorm") }.retryAfter)
    }

    @Test
    fun unreadableAnswerIsFailedAndAMissingPlayerIsNotFound() = runTest {
        host.serve("/pub/player/pawnstorm/stats", "not json")

        assertEquals("chess_answer", assertFailsWith<ClientError.Failed> { chess().fetch("pawnstorm") }.reason)
        assertFailsWith<ClientError.NotFound> { chess().fetch("nobody") }
    }

    @Test
    fun playerWithoutRatedGamesIsFailed() = runTest {
        host.serve("/pub/player/newcomer/stats", "{}")

        assertEquals("chess_no_rated_games", assertFailsWith<ClientError.Failed> { chess().fetch("newcomer") }.reason)
    }
}
