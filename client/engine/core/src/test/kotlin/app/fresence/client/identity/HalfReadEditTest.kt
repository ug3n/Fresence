package app.fresence.client.identity

import app.fresence.model.AccountContent
import app.fresence.model.RoomId
import app.fresence.model.accountKey
import app.fresence.model.assembleEntries
import app.fresence.model.cardFor
import app.fresence.model.entries
import app.fresence.model.openTiles
import app.fresence.model.openedTo
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.ProgramTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class HalfReadEditTest {
    private val home = RoomId("home".encodeUtf8())
    private val work = RoomId("work".encodeUtf8())
    private val water = Widget(id = "w", program = ProgramTile(tile = "water"))
    private val now = Instant.parse("2027-01-01T12:00:00Z")
    private val onCard = AccountContent(main_card = Card(layout = Layout(row = listOf(water))))
    private val bare = AccountContent(main_card = Card(layout = Layout()))

    @Test
    fun aTileMovedFromTheCardToTheListIsNeverGoneForAFriend() {
        assertEquals(setOf(listOf(water)), shownWhileRead(onCard, bare.openedTo(listOf(home), water, now), home))
    }

    @Test
    fun aTileMovedFromTheListToTheCardIsNeverGoneForAFriend() {
        assertEquals(setOf(listOf(water)), shownWhileRead(bare.openedTo(listOf(home), water, now), onCard, home))
    }

    @Test
    fun aTileThatGoesOnTheCardAndIsOpenToFewerRoomsIsNeverGone() {
        val open = bare.openedTo(listOf(home, work), water, now)

        assertEquals(setOf(listOf(water)), shownWhileRead(open, onCard.openedTo(listOf(home), water, now), work))
    }

    private fun shownWhileRead(before: AccountContent, after: AccountContent, room: RoomId): Set<List<Widget>> = buildSet {
        val read = before.entries.toMutableMap()
        add(cardFor(assembleEntries(read.values), room).openTiles)
        for (entry in entriesToWrite(before.entries, after.entries)) {
            read[accountKey(entry)] = entry
            add(cardFor(assembleEntries(read.values), room).openTiles)
        }
    }
}
