package app.fresence.ui.editor

import app.fresence.card.tile.cols
import app.fresence.card.tile.kind
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownForm
import app.fresence.demo.DEMO_START
import app.fresence.model.AppModel
import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.firstHomeModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private val Accounts = with(Sample) {
    mapOf(me to "me", theo to "theo", maya to "maya", jonas to "jonas", ilya to "ilya", nora to "nora", mira to "mira", anton to "anton", lena to "lena")
}

private val Rooms = with(Sample) {
    mapOf(friends to "friends", weekend to "weekend", office to "office", bookClub to "bookClub", oldCrew to "oldCrew")
}

private fun Layout?.tiles(owner: String): List<Pair<String, Widget>> = this?.let { layout ->
    layout.row.map { "$owner row" to it } + layout.detail.map { "$owner detail" to it }
}.orEmpty()

private fun AppModel.sampleCards(): List<Pair<String, Widget>> {
    val own = me?.content
    val mine = own?.let { content ->
        content.main_card?.layout.tiles("me main card") +
            content.room_cards.flatMap { (room, card) -> card.layout.tiles("me card of room $room") } +
            content.packs.flatMap { it.layout.tiles("pack ${it.id}") }
    }.orEmpty()
    val shared = cards.flatMap { (room, members) ->
        members.flatMap { (account, card) -> card.card.layout.tiles("${Rooms[room]} / ${Accounts[account]}") }
    }
    return mine + shared
}

private val late = SampleTimeline(60.minutes)

private val models = mapOf(
    "sampleModel" to sampleModel(DEMO_START),
    "regularModel" to regularModel(DEMO_START),
    "firstHomeModel still" to firstHomeModel(DEMO_START),
    "firstHomeModel late" to firstHomeModel(DEMO_START, late),
)

class SampleCatalogTest {
    @Test
    fun sampleCardsShowNoParkedOrRemovedLook() {
        val hidden = models.values.flatMap { model ->
            model.sampleCards().filterNot { (_, widget) -> widget.looksOffered() }.map { (where, widget) ->
                "$where: ${widget.kind} form ${widget.shownForm} ${widget.cols}x${widget.rows} shape ${widget.shape}"
            }
        }.distinct()
        assertEquals(emptyList(), hidden, "tiles the catalog does not offer")
    }

    @Test
    fun sampleCardsAreNotEmpty() {
        models.forEach { (name, model) -> assertTrue(model.sampleCards().isNotEmpty(), name) }
    }
}
