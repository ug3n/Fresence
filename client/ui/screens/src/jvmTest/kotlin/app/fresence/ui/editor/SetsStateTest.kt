package app.fresence.ui.editor

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.withCardRenamed
import app.fresence.model.withoutSavedCard
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.editor.sets.SetAsk
import app.fresence.ui.editor.sets.SetsState
import app.fresence.ui.editor.sets.SetsTab
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class AccountCards(private val sample: SampleAgent) : CustomCards by CustomCards.None {
    override val cards = MutableStateFlow(emptyList<CustomCard>())

    override suspend fun renameCard(card: String, name: String) = edit { it.withCardRenamed(card, name) }

    override suspend fun removeCard(card: String) = edit { it.withoutSavedCard(card) }

    suspend fun edit(change: (AccountContent) -> AccountContent) {
        sample.editAccount(null, change)
        cards.value = sample.model.value.me!!.content.saved_cards
            .map { (id, saved) -> CustomCard(id, saved.name, saved.layout, null, null, null) }
    }
}

class SetsStateTest : MainClockTest() {
    private class Rig(val cards: AccountCards, val sets: SetsState) {
        val names get() = cards.cards.value.map { it.name }
        val tab get() = sets.tab(sets.own(cards.cards.value))
    }

    private suspend fun TestScope.rig(): Rig {
        val sample = SampleAgent(DemoClock())
        val cards = AccountCards(sample)
        cards.edit { it.copy(saved_cards = mapOf("tokyo" to SavedCard(name = "Tokyo", layout = Layout()))) }
        val agent = object : Agent by sample {
            override val customCards: CustomCards = cards
        }
        val editor = closing(EditorState(agent, emptyList(), null, closing(EditorSaves(agent))))
        runCurrent()
        return Rig(cards, SetsState(agent, editor))
    }

    @Test
    fun aBlankNameIsRefusedAndTheQuestionStays() = runTestOnMain {
        val rig = rig()
        rig.sets.ask(SetAsk.Rename("tokyo"))
        rig.sets.rename("tokyo", "   ")
        assertEquals(listOf("Tokyo"), rig.names)
        assertEquals(SetAsk.Rename("tokyo"), rig.sets.asked)
    }

    @Test
    fun aRenamedSetShowsItsNewName() = runTestOnMain {
        val rig = rig()
        rig.sets.ask(SetAsk.Rename("tokyo"))
        rig.sets.rename("tokyo", "  Night Tokyo ")
        assertEquals(listOf("Night Tokyo"), rig.names)
        assertNull(rig.sets.asked)
    }

    @Test
    fun thePageStaysOnOwnSetsWhenTheLastOneIsThrownAway() = runTestOnMain {
        val rig = rig()
        assertEquals(SetsTab.OWN, rig.tab)
        rig.sets.ask(SetAsk.Remove("tokyo"))
        rig.sets.remove("tokyo")
        assertEquals(emptyList(), rig.names)
        assertEquals(SetsTab.OWN, rig.tab)
        assertNull(rig.sets.asked)
    }
}
