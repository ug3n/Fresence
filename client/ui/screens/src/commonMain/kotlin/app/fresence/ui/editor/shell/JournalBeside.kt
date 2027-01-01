package app.fresence.ui.editor.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.ui.editor.EditorPane
import app.fresence.ui.editor.PaneFace
import app.fresence.ui.editor.PaneMargin
import app.fresence.ui.factory.CardTiles
import app.fresence.ui.factory.TileJournalState
import app.fresence.ui.factory.ownTile
import app.fresence.ui.layer.inertUnless
import app.fresence.ui.layer.lastWhile
import app.fresence.uikit.BackHandler
import app.fresence.uikit.theme.Motion

private val JournalWidth = 360.dp
private val JournalTakes = JournalWidth + 20.dp
private val JournalTravel = JournalTakes / 2

internal class JournalRoom(val left: Dp, val shift: Dp)

/** Where the journal stands left of a card with [edge] free beside it, moving the card by half if it has to; null without room. */
internal fun journalRoom(edge: Dp): JournalRoom? = when {
    edge >= JournalTakes -> JournalRoom(edge - JournalTakes, shift = 0.dp)
    edge >= JournalTravel -> JournalRoom(edge - JournalTravel, shift = JournalTravel)
    else -> null
}

internal class OpenJournal(
    val state: TileJournalState?,
    val room: JournalRoom?,
    val progress: State<Float>,
    val face: @Composable (TileJournalState) -> PaneFace,
) {
    @Composable
    fun faceInPanel(): PaneFace? = state?.takeIf { room == null }?.let { face(it) }
}

internal fun Modifier.besideJournal(journal: OpenJournal?): Modifier {
    val shift = journal?.room?.shift ?: return this
    return offset { IntOffset((shift * journal.progress.value).roundToPx(), 0) }
}

@Composable
internal fun openJournal(work: EditorWork, places: PanelPlaces, edge: Dp): OpenJournal? {
    val card = work.env.tiles?.card ?: return null
    val face = places.journalFace ?: return null
    val chosen = work.index?.let { work.widgets[it].ownTile }
    DisposableEffect(work.selection, work.selection.selected, chosen) { onDispose { places.closeJournal() } }
    val tile = places.journalOf?.takeIf { it == chosen }
    val state = tile?.let { followedJournal(card, it) }
    if (state != null) {
        val carried = work.drag.lifting || work.drag.dragging
        BackHandler(!carried, onBack = places::closeJournal)
        BackHandler(!carried && state.form != null, onBack = state::dismiss)
    }
    val progress = animateFloatAsState(if (state != null) 1f else 0f, Motion.panel(Motion.RestFraction), label = "journal_beside")
    return OpenJournal(state, journalRoom(edge), progress) { face(it, card.clock, places::closeJournal) }
}

@Composable
private fun followedJournal(card: CardTiles, tile: String): TileJournalState {
    val state = remember(card, tile) { card.journalPage(tile) }
    LaunchedEffect(state) { state.follow() }
    DisposableEffect(state) { onDispose { state.close() } }
    return state
}

@Composable
internal fun JournalBeside(journal: OpenJournal, modifier: Modifier = Modifier) {
    val drawn = lastWhile(journal.state, journal.state != null)
    val open = rememberUpdatedState(journal.state != null)
    val progress = journal.progress
    val seen by remember(progress) { derivedStateOf { open.value || progress.value != 0f } }
    val room = journal.room
    if (!seen || drawn == null || room == null) return
    EditorPane(
        journal.face(drawn),
        modifier
            .offset { IntOffset((room.left - JournalTravel * (1f - progress.value)).roundToPx(), 0) }
            .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
            .width(JournalWidth + PaneMargin)
            .inertUnless(open),
    )
}
