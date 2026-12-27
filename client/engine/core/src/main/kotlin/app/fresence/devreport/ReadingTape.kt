package app.fresence.devreport

import app.fresence.model.AccountId
import app.fresence.model.CardKey
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.toInstant
import app.fresence.model.toWire
import com.squareup.wire.Instant
import fresence.content.v1.Element
import fresence.content.v1.Media
import fresence.content.v1.Weather

private val Taped = listOf("media", "weather").map(::ElementId)
private val Word = Regex("[\\p{L}\\p{N}]+")
private const val LETTERS = 26
private const val HOUR_SECONDS = 3600L

class StandIns {
    private val names = HashMap<Pair<String, Any>, String>()
    private val words = HashMap<String, String>()
    private val wordsOfLength = HashMap<Int, Int>()

    fun name(kind: String, value: Any): String = names.getOrPut(kind to value) { "$kind${names.keys.count { it.first == kind } + 1}" }

    fun address(url: String): String = if (url.isEmpty()) "" else "https://stand-in.invalid/" + name("address", url)

    fun text(value: String): String = Word.replace(value) { found ->
        val word = found.value
        val standIn = words.getOrPut(word.lowercase()) { nextWord(word.length) }
        if (word.first().isUpperCase()) standIn.replaceFirstChar(Char::uppercase) else standIn
    }

    private fun nextWord(length: Int): String {
        val nth = wordsOfLength.merge(length, 1, Int::plus)!! - 1
        return generateSequence(nth) { (it / LETTERS).takeIf { rest -> rest > 0 } }.map { 'a' + it % LETTERS }.joinToString("").reversed().padStart(length, 'a')
    }
}

class ReadingTape(private val standIns: StandIns = StandIns()) {
    private data class Slot(val card: CardKey, val element: ElementId)

    private var last = emptyMap<Slot, Map<String, Element>>()

    fun changes(cards: Map<RoomId, Map<AccountId, MemberCard>>, tNs: Long, wallMs: Long): List<ReportEvent.Reading> {
        val shown = cards.flatMap { (room, members) -> members.map { (account, card) -> CardKey(room, account) to card } }
        val now = shown.flatMap { (key, card) -> Taped.map { Slot(key, it) to card.told(it) } }.filter { it.second.isNotEmpty() }.toMap()
        val changed = (last.keys + now.keys).filter { last[it] != now[it] }
        last = now
        return changed.map {
            ReportEvent.Reading(tNs, wallMs, standIns.name("card", it.card), it.element.value, now[it].orEmpty().mapValues { (_, told) -> anonymous(told) })
        }
    }

    private fun MemberCard.told(id: ElementId): Map<String, Element> =
        elements.mapNotNull { (device, told) -> told[id]?.let { standIns.name("device", device) to it } }.toMap()

    private fun anonymous(told: Element) = Element(
        id = told.id,
        observed_at = told.observed_at,
        valid_for = told.valid_for,
        media = told.media?.let(::anonymous),
        weather = told.weather?.let(::anonymous),
    )

    private fun anonymous(told: Media) = Media(
        kind = told.kind,
        playing = told.playing,
        title = standIns.text(told.title),
        artist = standIns.text(told.artist),
        album = standIns.text(told.album),
        art_url = standIns.address(told.art_url),
        url = standIns.address(told.url),
        player = standIns.text(told.player),
        length = told.length,
        position = told.position,
        position_at = told.position_at,
        recent = told.recent.map { it.copy(title = standIns.text(it.title), artist = standIns.text(it.artist), art_url = standIns.address(it.art_url)) },
    )

    private fun anonymous(told: Weather) = Weather(
        place = standIns.text(told.place),
        hours = told.hours,
        days = told.days.map { it.copy(sunrise = it.sunrise?.wholeHour(), sunset = it.sunset?.wholeHour()) },
    )
}

private fun Instant.wholeHour(): Instant = kotlin.time.Instant.fromEpochSeconds(toInstant().epochSeconds.let { it - it.mod(HOUR_SECONDS) }).toWire()
