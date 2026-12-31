package app.fresence.ui.editor.sets

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.Agent
import app.fresence.model.looksLike
import app.fresence.model.savedAs
import app.fresence.model.scene.CustomCard
import app.fresence.ui.BuiltinPack
import app.fresence.ui.Packs
import app.fresence.ui.editor.EditorState
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class SetsTab { OWN, READY }

class OwnSet(val card: CustomCard, val onShow: Boolean)

class ReadySet(val pack: BuiltinPack, val onShow: Boolean)

/** What the menu of an own set asks to type or to confirm. */
sealed interface SetAsk {
    val card: String

    data class Rename(override val card: String) : SetAsk

    data class Remove(override val card: String) : SetAsk
}

/** The sets page: the user's own sets and the ready ones, marked by what is on show in the open scope of [editor]. */
@Stable
class SetsState(private val agent: Agent, private val editor: EditorState) {
    private var picked by mutableStateOf<SetsTab?>(null)
    var asked by mutableStateOf<SetAsk?>(null)
        private set

    val cards: StateFlow<List<CustomCard>> get() = agent.customCards.cards

    fun tab(own: List<OwnSet>): SetsTab = picked ?: if (own.isEmpty()) SetsTab.READY else SetsTab.OWN

    fun pick(tab: SetsTab) {
        picked = tab
    }

    /** The sets the agent has laid out; a request with no layout yet is not one. */
    fun own(cards: List<CustomCard>): List<OwnSet> {
        val shown = agent.model.value.me?.content?.savedAs(editor.ui.layout)
        return cards.filter { it.layout != null }.map { OwnSet(it, it.id == shown) }
    }

    fun ready(): List<ReadySet> {
        val offered = editor.sets.associateBy { it.id }
        val shown = editor.ui.layout
        return Packs.mapNotNull { pack -> offered[pack.id]?.let { ReadySet(pack, it.layout.looksLike(shown)) } }
    }

    fun drawings(card: String): Flow<Map<String, SceneDrawing>> = agent.customCards.cardDrawings(card)

    fun use(set: ReadySet) = editor.applySet(set.pack.id)

    fun useOwn(card: String, keepAs: String) {
        editor.useCard(card, keepAs)
    }

    fun ask(ask: SetAsk) {
        asked = ask
    }

    fun dismiss() {
        asked = null
    }

    suspend fun rename(card: String, name: String) {
        if (name.isBlank()) return
        asked = null
        agent.customCards.renameCard(card, name)
    }

    /** The page stays on the own sets when the last of them goes. */
    suspend fun remove(card: String) {
        picked = SetsTab.OWN
        asked = null
        agent.customCards.removeCard(card)
    }
}
