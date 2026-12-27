package app.fresence.ui.factory

import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone

/** What the parts of the page report; the holder of a [FactoryState] wires them to it. */
data class FactoryEvents(
    val onTurn: (Int) -> Unit = {},
    val onTool: (FactoryTool) -> Unit = {},
    val onKnob: (String, KnobValue) -> Unit = { _, _ -> },
    val onMotion: (Boolean) -> Unit = {},
    val onTone: (TileTone) -> Unit = {},
    val onSize: (TileSize) -> Unit = {},
    val onState: (String?) -> Unit = {},
    val onText: (String) -> Unit = {},
    val onAsk: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onPlace: () -> Unit = {},
    val onDismissApproval: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onConnect: () -> Unit = {},
    /** Null where no agent can be served. */
    val onConnection: (() -> Unit)? = null,
    val onCancel: () -> Unit = {},
    /** Null where there is no tile to remove. */
    val onRemove: (() -> Unit)? = null,
    val onDisconnect: () -> Unit = {},
    val onProgram: (AgentProgram) -> Unit = {},
    val onDraw: (TileAgentProgram) -> Unit = {},
    val onHalt: () -> Unit = {},
    val onChoice: () -> Unit = {},
    val onCloseChoice: () -> Unit = {},
    /** Null is an agent the app does not know. */
    val onByHand: (TileAgentProgram?) -> Unit = {},
    /** Null where the request has no way through a chat. */
    val onDrawByChat: (() -> Unit)? = {},
    /** Turns a tile's first page into a card's and back; null where the page is about one of them for good. */
    val onCard: ((Boolean) -> Unit)? = null,
    val onMakeup: (CardMakeup) -> Unit = {},
    val onModels: () -> Unit = {},
    /** A null model or effort stays as it was. */
    val onPick: (TileAgentProgram, String?, String?) -> Unit = { _, _, _ -> },
    /** Sends what is typed and shows the lines that start `agent`, or any other one for null. */
    val onDrawByHand: (TileAgentProgram?) -> Unit = {},
    val onSaid: () -> Unit = {},
    val onCloseSaid: () -> Unit = {},
    val onChat: () -> Unit = {},
    val onCloseChat: () -> Unit = {},
    val onCopyTask: () -> Unit = {},
    val onPaste: (String) -> Unit = {},
    val onSendProblem: () -> Unit = {},
    /** False where a text for an AI app can only be copied. */
    val shares: Boolean = true,
    /** Null where this device cannot run tile programs. */
    val onTour: (() -> Unit)? = null,
)

fun FactoryState.events(onBack: () -> Unit, onPlace: FactoryState.() -> Unit): FactoryEvents = FactoryEvents(
    onBack = onBack,
    onTurn = ::turnTo,
    onTool = ::open,
    onKnob = ::turn,
    onMotion = ::move,
    onTone = ::paint,
    onSize = ::resize,
    onState = ::show,
    onText = { text = it },
    onStop = ::stop,
    onPlace = { onPlace() },
    onDismissApproval = ::dismissApproval,
    onConnect = ::connect,
    onConnection = (::connect).takeIf { serves },
    onCancel = ::cancelConnecting,
    onDisconnect = ::disconnect,
    onProgram = ::choose,
    onHalt = ::halt,
    onChoice = ::openChoice,
    onCloseChoice = ::closeChoice,
    onByHand = ::startByHand,
    onDrawByChat = ::drawByChat,
    onCard = (::makeCard).takeIf { switches },
    onMakeup = ::choose,
    onModels = ::loadModels,
    onPick = ::pick,
    onDrawByHand = ::drawTypedByHand,
    onSaid = ::openSaid,
    onCloseSaid = ::closeSaid,
    onChat = ::openChat,
    onCloseChat = ::closeChat,
    onPaste = ::paste,
)
