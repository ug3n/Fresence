package app.fresence.ui.factory

import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.UnnamedRequest
import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import fresence.content.v1.Layout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val AT = Instant.fromEpochSeconds(1_000)

private inline fun <reified T : Any> answering(vararg getters: Pair<String, Any>): T {
    val answers = getters.toMap()
    return Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> answers.getValue(method.name) } as T
}

class AgentSignStateTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val run = MutableStateFlow<TileRun?>(null)
    private val view = MutableStateFlow(CustomTilesView())
    private val tiles = answering<CustomTiles>(
        "getView" to view,
        "getTileAgentHost" to answering<TileAgentHost>("getRun" to run),
    )
    private val cards = MutableStateFlow(emptyList<CustomCard>())
    private val link = MutableStateFlow<ShellLink>(ShellLink.Ready(null, folder = true))
    private val shell = answering<ShellHost>("getLink" to link)
    private val drawnCards = object : CustomCards by CustomCards.None {
        override val cards = this@AgentSignStateTest.cards
    }
    private val state = AgentSignState(TileWaitState(tiles, drawnCards, scope), tiles, drawnCards, shell, scope)
    private val sign get() = state.sign.value

    @AfterTest
    fun close() = scope.cancel()

    @Test
    fun aCardBeingDrawnHasASignAndOneOnceItIsMadeUntilCardsAreSeen() {
        cards.value = listOf(CustomCard("sea", "Sea", Layout(), CardMakeup.OWN, AT, null))
        run.value = TileRun.Drawing("sea", "Helper", AT)
        assertEquals(AgentSign.DrawingCard, sign)

        run.value = TileRun.Made("sea", "Helper", card = true)
        assertEquals(AgentSign.CardReady, sign)

        scope.launch(start = CoroutineStart.UNDISPATCHED) { state.seeingCards() }
        assertEquals(AgentSign.Quiet, sign)
    }

    @Test
    fun aRequestOfNoKindIsNotCalledATileUntilItIsNamedOne() {
        view.value = CustomTilesView(unnamed = listOf(UnnamedRequest("t", TileWishView.Working("tea"))))
        run.value = TileRun.Drawing("t", "Helper", AT)
        assertEquals(AgentSign.ReadingRequest, sign)

        view.value = CustomTilesView(listOf(CustomTile("t", "", null, emptyList(), TileWishView.Working("tea"), null)))
        assertEquals(AgentSign.DrawingTile, sign)
    }

    @Test
    fun aShellBeingConnectedHasASignAndOneOnceItIsConnectedUntilThePageIsSeen() {
        link.value = ShellLink.Connecting(DesktopShell("Known", null), "Helper", AT)
        assertEquals(AgentSign.ConnectingShell, sign)

        link.value = ShellLink.Connected(null, opensList = false, byHand = false)
        assertEquals(AgentSign.ShellReady, sign)

        scope.launch(start = CoroutineStart.UNDISPATCHED) { state.seeingShell() }
        assertEquals(AgentSign.Quiet, sign)
    }

    @Test
    fun aShellConnectedBeforeTheAppOpenedHasNoSign() {
        link.value = ShellLink.Connected(null, opensList = false, byHand = false)
        assertEquals(AgentSign.Quiet, sign)
    }
}
