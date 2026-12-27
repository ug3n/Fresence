package app.fresence.devreport

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.toWire
import fresence.content.v1.App
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.Media
import fresence.content.v1.RecentTrack
import fresence.content.v1.Weather
import fresence.content.v1.WeatherDay
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ReadingTapeTest {
    private val tape = ReadingTape()
    private val room = RoomId("secret-room".encodeUtf8())
    private val account = AccountId("secret-account".encodeUtf8())
    private val phone = DeviceId("secret-phone".encodeUtf8())
    private val pc = DeviceId("secret-pc".encodeUtf8())
    private val at = Instant.parse("2026-12-28T06:47:13Z")

    private fun song(title: String, artist: String = "Secret Band", art: String = "https://secret.example/a.jpg") = Element(
        id = "media",
        observed_at = at.toWire(),
        media = Media(
            playing = true,
            title = title,
            artist = artist,
            album = "Secret Album",
            art_url = art,
            url = "https://secret.example/track",
            player = "Secret Player",
            position = 7.seconds.toWire(),
            recent = listOf(RecentTrack(title = "Secret Recent", artist = "Secret Band", art_url = "https://secret.example/r.jpg")),
        ),
    )

    private fun card(vararg told: Pair<DeviceId, Element>) = mapOf(
        room to
            mapOf(
                account to
                    MemberCard(
                        Card(name = "Secret Name"),
                        1,
                        told.groupBy({
                            it.first
                        }, { ElementId(it.second.id) to it.second }).mapValues { it.value.toMap() },
                    ),
            ),
    )

    private fun tape(vararg told: Pair<DeviceId, Element>) = tape.changes(card(*told), 5L, 6L)

    private fun media(event: ReportEvent.Reading) = event.told.values.single().media!!

    @Test
    fun `nothing that names a song, a place, a person or an address leaves in a report`() {
        val weather = Element(id = "weather", weather = Weather(place = "Secret Town", days = listOf(WeatherDay(sunrise = at.toWire()))))
        val app = Element(id = "app", app = App(name = "Secret App"))
        val events = tape(phone to song("Secret Song"), pc to weather, pc to app)
        assertEquals(setOf("media", "weather"), events.map { it.element }.toSet())
        assertFalse("secret" in events.joinToString().lowercase())
        val told = events.single { it.element == "weather" }.told.values.single()
        assertEquals(Instant.parse("2026-12-28T06:00:00Z").toWire(), told.weather!!.days.single().sunrise)
    }

    @Test
    fun `the same song, word and address keep their stand-in, another one gets another`() {
        val first = media(tape(phone to song("Man of War")).single())
        val lost = media(tape(phone to song("Man of War", artist = "", art = "")).single())
        val other = media(tape(phone to song("Man on Fire", art = "https://secret.example/b.jpg")).single())
        assertEquals(first.title, lost.title)
        assertEquals("" to "", lost.artist to lost.art_url)
        assertEquals("Man of War".length, first.title.length)
        assertEquals(first.title.substringBefore(' '), other.title.substringBefore(' '))
        assertNotEquals(first.title, other.title)
        assertNotEquals(first.art_url, other.art_url)
        assertEquals(first.artist, other.artist)
    }

    @Test
    fun `only what a device told anew is taped, and a reading that is gone is taped as gone`() {
        assertEquals(1, tape(phone to song("One")).size)
        assertEquals(emptyList(), tape(phone to song("One")))
        assertEquals(setOf("device1", "device2"), tape(phone to song("One"), pc to song("One")).single().told.keys)
        assertEquals(emptyMap(), tape().single().told)
    }

    @Test
    fun `a report after a long absence still has the reading that was on screen before it`() {
        val ring = EventRing()
        fun second(value: Long) = value.seconds.inWholeNanoseconds
        ring.record(ReportEvent.Reading(second(1), 0, "card1", "media", mapOf("device1" to song("Before"))))
        ring.record(ReportEvent.Reading(second(1), 0, "card1", "weather", emptyMap()))
        ring.record(ReportEvent.Shown(second(2), false))
        ring.record(ReportEvent.Shown(second(1800), true))
        ring.record(ReportEvent.Reading(second(1800), 0, "card1", "media", mapOf("device1" to song("After"))))
        val kept = ring.snapshot(second(1805))
        assertEquals(listOf("Before", "After"), kept.filterIsInstance<ReportEvent.Reading>().filter { it.element == "media" }.map { media(it).title })
        assertEquals(listOf(false, true), kept.filterIsInstance<ReportEvent.Shown>().map { it.shown })
    }
}
