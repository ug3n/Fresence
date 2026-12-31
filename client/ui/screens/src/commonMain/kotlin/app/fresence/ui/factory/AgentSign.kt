package app.fresence.ui.factory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileRun
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.agent_sign_card
import app.fresence.ui.resources.agent_sign_card_ready
import app.fresence.ui.resources.agent_sign_shell
import app.fresence.ui.resources.agent_sign_shell_ready
import app.fresence.ui.resources.tile_wait_open
import app.fresence.ui.resources.tile_wait_reading
import app.fresence.ui.resources.tile_wait_ready
import app.fresence.ui.resources.tile_wait_sign
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal const val AGENT_SIGN_TAG = "agent_sign"

private val SignHeight = 36.dp
private val SignFigure = 20.dp
private val SignNameMost = 160.dp

/** What a header says of the agent the app runs, or of what it made and the user has not seen. */
sealed interface AgentSign {
    data object Quiet : AgentSign

    sealed interface Working : AgentSign

    sealed interface Ready : AgentSign

    data object DrawingTile : Working

    data object DrawingCard : Working

    /** At work on a request whose kind it has not named. */
    data object ReadingRequest : Working

    data object ConnectingShell : Working

    data class TileReady(val tile: String, val name: String) : Ready

    data object CardReady : Ready

    data object ShellReady : Ready
}

private fun AgentSign.after(run: TileRun?, card: Boolean): AgentSign {
    if (run is TileRun.Drawing && card) return AgentSign.DrawingCard
    if (this != AgentSign.DrawingCard) return this
    return if (run is TileRun.Made && run.card) AgentSign.CardReady else AgentSign.Quiet
}

private fun AgentSign.after(link: ShellLink): AgentSign = when (link) {
    is ShellLink.Connecting -> AgentSign.ConnectingShell
    is ShellLink.Connected -> if (this == AgentSign.ConnectingShell || this == AgentSign.ShellReady) AgentSign.ShellReady else AgentSign.Quiet
    is ShellLink.Ready -> AgentSign.Quiet
    ShellLink.Looking -> this
}

private val TileWait.sign: AgentSign
    get() = when (this) {
        TileWait.Quiet -> AgentSign.Quiet
        is TileWait.Drawing -> if (named) AgentSign.DrawingTile else AgentSign.ReadingRequest
        is TileWait.Made -> AgentSign.TileReady(tile, name)
    }

/** One for the whole app, so that a finish nobody saw outlives the screen it happened behind. */
class AgentSignState(waits: TileWaitState, tiles: CustomTiles, cards: CustomCards, shell: ShellHost?, scope: CoroutineScope) {
    private val card = MutableStateFlow<AgentSign>(AgentSign.Quiet)
    private val linked = MutableStateFlow<AgentSign>(AgentSign.Quiet)

    val sign: StateFlow<AgentSign> = combine(waits.wait, card, linked) { wait, card, linked ->
        val all = listOf(wait.sign, card, linked)
        all.firstOrNull { it is AgentSign.Working } ?: all.firstOrNull { it is AgentSign.Ready } ?: AgentSign.Quiet
    }.stateIn(scope, SharingStarted.Eagerly, AgentSign.Quiet)

    init {
        scope.launch {
            combine(tiles.tileAgentHost?.run ?: flowOf(null), cards.cards) { run, drawn -> run to drawn.any { it.id == run?.tile } }
                .collect { (run, isCard) -> card.update { it.after(run, isCard) } }
        }
        scope.launch { shell?.link?.collect { link -> linked.update { it.after(link) } } }
    }

    /** While the user is where a card shows, its finish needs no sign. */
    suspend fun seeingCards(): Unit = card.collect { if (it == AgentSign.CardReady) card.value = AgentSign.Quiet }

    suspend fun seeingShell(): Unit = linked.collect { if (it == AgentSign.ShellReady) linked.value = AgentSign.Quiet }
}

/** Says in a header that the agent is at work or left something to see; `compact` is for a narrow window. */
@Composable
internal fun AgentSignChip(state: AgentSignState, tiles: CustomTiles, compact: Boolean, onOpen: (AgentSign) -> Unit) {
    val sign by state.sign.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<AgentSign>(AgentSign.Quiet) }
    SideEffect { if (sign != AgentSign.Quiet) last = sign }
    AnimatedVisibility(
        sign != AgentSign.Quiet,
        enter = fadeIn(Motion.swapIn) + expandHorizontally(Motion.disclose(), expandFrom = Alignment.End),
        exit = fadeOut(Motion.swapOut) + shrinkHorizontally(Motion.disclose(), shrinkTowards = Alignment.End),
    ) {
        val shown = sign.takeUnless { it == AgentSign.Quiet } ?: last
        val words = shown.words()
        Surface(
            { onOpen(shown) },
            Modifier.padding(horizontal = 4.dp).height(SignHeight).testTag(AGENT_SIGN_TAG).semantics { contentDescription = words },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (shown is AgentSign.Working) {
                    Box(Modifier.size(SignFigure), Alignment.Center) { WorkShape(true, SignFigure) }
                }
                val thumbnail = (shown as? AgentSign.TileReady)?.also { MadeThumbnail(tiles, it.tile) }
                if (!compact) SignWords(words)
                if (shown is AgentSign.Ready && (!compact || thumbnail == null)) {
                    Text(stringResource(Res.string.tile_wait_open), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun AgentSign.words(): String = when (this) {
    AgentSign.Quiet -> ""
    AgentSign.DrawingTile -> stringResource(Res.string.tile_wait_sign)
    AgentSign.DrawingCard -> stringResource(Res.string.agent_sign_card)
    AgentSign.ReadingRequest -> stringResource(Res.string.tile_wait_reading)
    AgentSign.ConnectingShell -> stringResource(Res.string.agent_sign_shell)
    is AgentSign.TileReady -> stringResource(Res.string.tile_wait_ready, name)
    AgentSign.CardReady -> stringResource(Res.string.agent_sign_card_ready)
    AgentSign.ShellReady -> stringResource(Res.string.agent_sign_shell_ready)
}

@Composable
private fun MadeThumbnail(tiles: CustomTiles, tile: String) {
    val view by tiles.view.collectAsStateWithLifecycle()
    val custom = view.tiles.firstOrNull { it.id == tile && it.versions.isNotEmpty() }
    val drawn = custom?.let { rememberMadeTile(tiles, it).drawings[MadeTileSize] }
    val scene = remember(drawn) { drawn?.let(::sceneOf) }
    if (scene != null) SceneTile(scene, Modifier.size(SignFigure).clip(RoundedCornerShape(7.dp)), turnable = false)
}

@Composable
private fun SignWords(text: String) = Text(
    text,
    Modifier.widthIn(max = SignNameMost),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)
