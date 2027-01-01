@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.postId
import app.fresence.model.MediaId
import app.fresence.ui.CornerJump
import app.fresence.ui.PageLoading
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.editor.sets.LineApproval
import app.fresence.ui.editor.sets.PanelSets
import app.fresence.ui.editor.shell.EditorAsk
import app.fresence.ui.editor.shell.PanelPlaces
import app.fresence.ui.factory.ApprovalSheet
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.CardTiles
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.layer.drawnWhile
import app.fresence.ui.layer.inertUnless
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.layer.rememberPageRecording
import app.fresence.ui.model.Presence
import app.fresence.ui.model.roomLabel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.card_editor_main_back
import app.fresence.ui.resources.card_editor_open_sets
import app.fresence.ui.resources.card_editor_scope_own_state
import app.fresence.ui.resources.card_editor_set_applied_main
import app.fresence.ui.resources.card_editor_set_applied_room
import app.fresence.ui.resources.card_editor_tiles_left_out
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.card_editor_unpublished
import app.fresence.ui.resources.card_editor_unpublished_title
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.devices_scope_all
import app.fresence.ui.resources.settings
import app.fresence.ui.settings.AvatarEdit
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.ScreenColumnWidth
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.minute
import app.fresence.uikit.segmentedWidth
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Layout
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString.Companion.decodeHex
import org.jetbrains.compose.resources.stringResource

private val ScopeSwitchEnd = 8.dp
private val AvatarButtonEnd = 4.dp
private val TopBarAvatarSize = 32.dp
private const val EDITOR_POSTS = "card-editor"
private val HeaderGap = 12.dp
private val PaneHeaderGap = 4.dp

@Composable
fun CardEditor(
    state: EditorState,
    platform: Platform,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    startBrowsing: Boolean = false,
    onIntegrations: (() -> Unit)? = null,
    onPacks: () -> Unit = {},
    layoutClass: LayoutClass = LayoutClass.PHONE,
    ask: AskState? = null,
    sets: PanelSets? = null,
    onSettings: (() -> Unit)? = null,
    journal: JournalLinks? = null,
) {
    val ui = state.ui
    val mounted = rememberSpreadState(1)
    PageLoading(mounted.value == 0)
    val photo = state.avatar.uiState.collectAsStateWithLifecycle().value.open
    val shown = rememberUpdatedState(!photo)
    val places = remember { PanelPlaces(journal?.face) }
    val focus = LocalFocusManager.current
    LaunchedEffect(photo, focus) { if (photo) focus.clearFocus() }
    AskForOwnPosts(state)
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalPageBack provides LocalPageBack.current.let { it.copy(enabled = it.enabled && !photo) }) {
            val covered = Modifier.inertUnless(shown).drawnWhile(rememberPageRecording(shown::value))
            Box(covered) {
                val links = EditorLinks(onIntegrations, onPacks, journal, places, ask.fieldFor(platform.hasHover), ask, sets)
                EditorPage(state, platform, onBack, mounted.value > 0, startBrowsing, links, layoutClass)
                if (onSettings != null && layoutClass == LayoutClass.DESKTOP) {
                    SettingsJump(state.opening) {
                        state.leave()
                        onSettings()
                    }
                }
            }
        }
        if (photo) Spacer(Modifier.fillMaxSize().pointerInput(Unit) {})
        state.cardTiles.review?.let { asked ->
            key(asked) {
                ApprovalSheet(
                    asked.line,
                    onAllow = { state.cardTiles.answerLine(asked, approved = true) },
                    onDismiss = { state.cardTiles.answerLine(asked, approved = false) },
                )
            }
        }
        state.approval?.let { asked ->
            key(asked) { AgentApproval(state, asked) }
        }
        AvatarEdit(state.avatar, platform, ui.accountName.orEmpty(), ui.avatar?.bytes, ui.ownAvatar, followsAccount = true)
    }
}

@Composable
private fun BoxScope.SettingsJump(opening: EditorOpening, onClick: () -> Unit) {
    val clearOfCrosses = !opening.hasSelectedTile
    AnimatedVisibility(clearOfCrosses, Modifier.matchParentSize(), enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
        Box(Modifier.fillMaxSize()) { CornerJump("settings", stringResource(Res.string.settings), onClick) }
    }
}

/** An agent's waiting question on a page that is not the editor, which asks it itself. */
@Composable
internal fun AgentLineSheet(state: EditorState) {
    val asked = state.approval?.takeIf { it.forAgent } ?: return
    key(asked) { AgentApproval(state, asked) }
}

@Composable
private fun AgentApproval(state: EditorState, asked: LineApproval) =
    ApprovalSheet(asked.line, onAllow = { state.approveLine(asked) }, onDismiss = { state.leaveLine(asked) }, forAgent = asked.forAgent)

private class EditorLinks(
    val onIntegrations: (() -> Unit)?,
    val onPacks: () -> Unit,
    val journal: JournalLinks?,
    val places: PanelPlaces,
    val ask: AskState?,
    val waiting: AskState?,
    val sets: PanelSets?,
) {
    fun tiles(card: CardTiles, pane: Dp?) =
        EditorTiles(card, ask.askedIn(pane), if (pane != null) places::openJournal.takeIf { journal != null } else journal?.openPage)

    fun setsBeside(pane: Dp?): PanelSets? = sets?.inField(ask.askedIn(pane))
}

internal fun AskState?.askedIn(pane: Dp?): AskState? = this?.takeIf { pane != null || it.hostsAgent }

internal fun AskState?.fieldFor(hasHover: Boolean): AskState? = this?.takeIf { hasHover || it.hostsAgent }

@Composable
private fun AskState?.withoutAField(): Pair<AskState, StateFlow<AskMiddle>>? {
    if (this == null) return null
    val shown by pending.collectAsStateWithLifecycle()
    return (this to pending).takeIf { shown != AskMiddle.Own }
}

@Composable
private fun EditorPage(
    state: EditorState,
    platform: Platform,
    onBack: () -> Unit,
    mounted: Boolean,
    startBrowsing: Boolean,
    links: EditorLinks,
    layoutClass: LayoutClass,
    modifier: Modifier = Modifier,
) {
    val ui = state.ui
    var explained by remember(ui.scope) { mutableStateOf(false) }
    val main = stringResource(Res.string.devices_scope_all)
    var previewing by remember { mutableStateOf<Layout?>(null) }
    val quick = remember<@Composable () -> QuickPacks?>(state) {
        {
            rememberQuickPacks(
                state.sets,
                onHover = { set -> previewing = set?.layout },
                onEnd = { set ->
                    previewing = null
                    set?.let { state.applySet(it.id) }
                },
            )
        }
    }
    val minute = minute()
    val shownLayout = previewing ?: ui.layout
    val kept = remember(shownLayout, minute) { derivedStateOf(structuralEqualityPolicy()) { state.own.resolve(shownLayout, minute.value) } }
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize()) {
            val inRoom = ui.scope is EditorScope.Room
            val avatarShown by animateFloatAsState(if (inRoom) 1f else 0f, Motion.panel(Motion.RestFraction))
            val pane = widePane(layoutClass)
            val places = links.places
            val openSets = if (pane != null && links.sets != null) places::askSets else links.onPacks
            val topBar: @Composable (Boolean) -> Unit = { acrossZone ->
                FresenceTopBar(
                    {
                        state.leave()
                        onBack()
                    },
                    maxWidth = when {
                        acrossZone -> Dp.Unspecified
                        pane != null -> editorWidth(layoutClass)
                        else -> ScreenColumnWidth
                    },
                    height = EditorBarHeight,
                    centered = acrossZone,
                    actions = {
                        ui.unpublished?.let { missing ->
                            val label = stringResource(Res.string.card_editor_unpublished_title, roomLabel(missing.name))
                            Tooltip(label) {
                                IconButton(onClick = { explained = !explained }, modifier = Modifier.semantics { contentDescription = label }) {
                                    Symbol("error", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        AnimatedVisibility(
                            inRoom,
                            enter = expandHorizontally(Motion.panel(IntSize.VisibilityThreshold), Alignment.Start) + fadeIn(Motion.swapIn),
                            exit = shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold), Alignment.Start) + fadeOut(Motion.swapOut),
                        ) {
                            val label = stringResource(Res.string.avatar_title)
                            Tooltip(label, Modifier.padding(end = AvatarButtonEnd)) {
                                IconButton(onClick = state::editAvatar, modifier = Modifier.semantics { contentDescription = label }) {
                                    val image = rememberAvatarImage(lastWhile(ui.avatar, inRoom)?.bytes)
                                    Avatar(ui.accountName, Presence.Unknown, size = TopBarAvatarSize, image = image)
                                }
                            }
                        }
                    },
                ) { EditorScopeTitle(state, main, acrossZone, avatarShown) }
            }
            var browsing by remember { mutableStateOf(startBrowsing) }
            val keptName = stringResource(Res.string.card_kept_name)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (mounted) {
                    Editor(
                        card = ui.card(shownLayout),
                        env = EditorEnv(
                            platform = platform,
                            keys = links.onIntegrations?.let { KeyAccess(ui.keys, it) },
                            lookups = state.lookups,
                            kept = { kept.value },
                            own = { state.own },
                            tiles = links.tiles(state.cardTiles, pane),
                            media = state.media,
                        ),
                        frame = EditorFrame(
                            onPacks = links.onPacks,
                            quick = quick,
                            previewing = previewing != null,
                            ownCard = ui.line == ScopeLine.RoomOwn,
                            onUseMain = state::useMainCard,
                            undo = state.undoOffer,
                            top = topBar,
                            header = { EditorNotice(editorLine(ui, explained), state, openSets, if (pane != null) PaneHeaderGap else HeaderGap) },
                            ask = (links.ask.askedIn(pane)?.let { it to it.middle } ?: links.waiting.withoutAField())?.let { (ask, shown) ->
                                EditorAsk(ask, shown, links.ask.askedIn(pane) == null, ui.scope.askKey(), ui.refusal?.cardsFull == true) { result ->
                                    if (state.useCard(result.card.id, keptName)) ask.answer(result)
                                }
                            },
                            sets = links.setsBeside(pane),
                            places = places,
                        ),
                        browsing = browsing,
                        onBrowsing = { browsing = it },
                        onEdit = state::submit,
                        layoutClass = layoutClass,
                        scope = ui.scope,
                        opening = state.opening,
                    )
                }
            }
        }
    }
}

internal fun EditorScope.askKey(): String = (this as? EditorScope.Room)?.room?.bytes?.hex().orEmpty()

@Composable
private fun EditorScopeTitle(state: EditorState, main: String, acrossZone: Boolean, avatarShown: Float) {
    val ui = state.ui
    val known = ui.offered.takeIf { ui.roomSwitch }
    val ownCardDot = animateFloatAsState(if (ui.line == ScopeLine.RoomOwn) 1f else 0f, Motion.swapIn)
    val ownCardLabel = stringResource(Res.string.card_editor_scope_own_state)
    val dotColor = MaterialTheme.colorScheme.let { if (ui.scope is EditorScope.Room) it.onSecondary else it.primary }
    if (known == null) {
        Text(stringResource(Res.string.card_editor_title))
    } else {
        val natural = segmentedWidth(listOf(main, roomLabel(known.name)))
        SegmentedChoice(
            listOf<EditorScope>(EditorScope.Main, EditorScope.Room(known.id)),
            ui.scope,
            label = { if (it is EditorScope.Room) roomLabel(known.name) else main },
            modifier = if (acrossZone) {
                Modifier.width(natural)
            } else {
                Modifier.fillMaxWidth().padding(end = ScopeSwitchEnd * (1f - avatarShown).coerceIn(0f, 1f))
            },
            itemModifier = { if (it is EditorScope.Room) Modifier.ownCardDot(ownCardDot, dotColor, ownCardLabel) else Modifier },
            oneRow = true,
        ) { state.select(it) }
    }
}

@Composable
private fun AskForOwnPosts(state: EditorState) {
    val minute = minute()
    val posts by remember(state, minute) {
        derivedStateOf { state.own.resolve(Layout(), minute.value).posts.mapTo(HashSet()) { MediaId(it.postId.decodeHex()) } }
    }
    DisposableEffect(state) { onDispose { state.media.hide(EDITOR_POSTS) } }
    LaunchedEffect(state, posts) { state.media.show(EDITOR_POSTS, posts) }
}

internal val OwnCardDotRadius = 3.dp
internal val OwnCardDotInset = 7.dp

private fun Modifier.ownCardDot(alpha: State<Float>, color: Color, label: String): Modifier = semantics { if (alpha.value > 0f) stateDescription = label }
    .drawWithContent {
        drawContent()
        drawCircle(color, OwnCardDotRadius.toPx(), Offset(size.width - OwnCardDotInset.toPx(), size.height / 2), alpha.value)
    }

private sealed interface EditorLine {
    data class SetApplied(val text: String) : EditorLine

    data class Refused(val text: String, val cardsFull: Boolean) : EditorLine

    data class Unpublished(val text: String) : EditorLine

    data class TilesLeftOut(val text: String) : EditorLine
}

@Composable
private fun editorLine(ui: EditorUi, explained: Boolean): EditorLine? {
    val refusal = ui.refusal
    val undo = ui.undo
    return when {
        refusal != null -> EditorLine.Refused(saveRefusalText(refusal), refusal.cardsFull)
        ui.tilesLeftOut -> EditorLine.TilesLeftOut(stringResource(Res.string.card_editor_tiles_left_out))
        explained && ui.unpublished != null -> EditorLine.Unpublished(stringResource(Res.string.card_editor_unpublished))
        undo != null -> EditorLine.SetApplied(setUndoText(undo))
        else -> null
    }
}

@Composable
private fun setUndoText(undo: SetUndo): String {
    val set = undo.set ?: return stringResource(Res.string.card_editor_main_back, roomLabel(undo.roomName.orEmpty()))
    return undo.roomName?.let { stringResource(Res.string.card_editor_set_applied_room, roomLabel(it), set.title()) }
        ?: stringResource(Res.string.card_editor_set_applied_main, set.title())
}

@Composable
private fun EditorNotice(said: EditorLine?, state: EditorState, onSets: () -> Unit, gap: Dp) {
    AnimatedVisibility(
        said != null,
        enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(Motion.swapIn),
        exit = shrinkVertically(Motion.shrinkAfterSwapOut) + fadeOut(Motion.swapOut),
    ) {
        val line = lastWhile(said, said != null)
        Column(Modifier.padding(bottom = gap).fillMaxWidth().minimumInteractiveComponentSize()) {
            AnimatedContent(
                targetState = line,
                transitionSpec = { swapInPlace() },
                contentAlignment = Alignment.CenterStart,
            ) { EditorLineRow(it, state, onSets) }
        }
    }
}

@Composable
private fun EditorLineRow(line: EditorLine?, state: EditorState, onSets: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        when (line) {
            is EditorLine.SetApplied -> {
                Symbol("dashboard", size = 18.dp, tint = scheme.primary)
                Text(line.text, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = state::undo) { Text(stringResource(Res.string.action_undo)) }
            }
            is EditorLine.Refused -> {
                Symbol("error", size = 18.dp, tint = scheme.error)
                Text(line.text, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.error)
                if (line.cardsFull) TextButton(onClick = onSets) { Text(stringResource(Res.string.card_editor_open_sets)) }
            }
            is EditorLine.Unpublished -> Text(line.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            is EditorLine.TilesLeftOut -> Text(line.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            null -> Unit
        }
    }
}

@Composable
internal fun EditorSet.title(): String = name ?: label?.let { stringResource(it) }.orEmpty()
