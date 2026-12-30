package app.fresence.ui.rooms

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.grid.LocalTileMountPage
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.resolveCard
import app.fresence.ui.PageDoor
import app.fresence.ui.WARM_ALPHA
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.NameInput
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.onboarding.FirstAccountUi
import app.fresence.ui.onboarding.StarterSet
import app.fresence.ui.onboarding.tryOnLayouts
import app.fresence.ui.platform.ListGap
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.app_name
import app.fresence.ui.resources.home_rename
import app.fresence.ui.room.CardLanes
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.NameEdit
import app.fresence.ui.room.NamePencil
import app.fresence.ui.room.NamePencilGap
import app.fresence.ui.room.SignInButton
import app.fresence.ui.room.sticker.NoteInFlight
import app.fresence.ui.splash.SplashLanding
import app.fresence.ui.splash.findSplashLanding
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.awaitSteadyFrames
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Stagger
import app.fresence.uikit.theme.TextFocusBleed
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.Layout
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val DEMO_TAPS = 5
private const val DEMO_TAP_WINDOW_MS = 2000L
private val SampleGap = 12.dp
private val SampleLaneWidth = 300.dp
private val SampleDash = 6.dp
private val SampleDashGap = 4.dp
private val SampleStroke = 1.dp
internal const val SAMPLE_CONTENT_ALPHA = 0.8f
private val EntryRise = 48.dp
private const val ENTRY_START_MS = 50L
private const val ENTRY_STAGGER_MS = 120L
private const val STEADY_FRAMES = 4
private val SteadyFrame = 25.milliseconds
private val SteadyWait = 1200.milliseconds
private val ReadyWait = 1.seconds
private const val LANDED_RISE = 0.9f

// What home needs while the first launch makes the account.
class HomeStart(val account: FirstAccount, val onDemo: (() -> Unit)?, val onShowCode: (() -> Unit)?) {
    fun showCodeFrom(home: () -> Unit): (() -> Unit)? = onShowCode?.let { show ->
        {
            home()
            show()
        }
    }
}

@Composable
internal fun previewCard(ui: FirstAccountUi, set: StarterSet?, readings: Map<DeviceId, Map<ElementId, Element>>, platform: Platform): PersonUi? {
    val layout by produceState<Layout?>(null, set) { value = set?.layout(PreviewDevice) ?: Layout() }
    val views = previewViews(ui.name, layout?.let(::listOf), readings, platform)
    return remember(views, ui.offline) {
        views?.let {
            PersonUi(
                AccountId(ByteString.EMPTY),
                me = true,
                card = it.single(),
                presence = if (ui.offline) MemberPresence.Unknown else MemberPresence.Online,
            )
        }
    }
}

@Composable
internal fun rememberOwnTryOn(ui: RoomsUiState, actions: RoomsActions, start: HomeStart?, platform: Platform): CardTryOn? {
    if (!ui.samples) return null
    val account = start?.account
    val first = account?.ui?.collectAsStateWithLifecycle()?.value
    val real = ui.own != null && (first?.done != false || ui.current != null)
    if (real) return rememberCardTryOn(ui.tryOn, platform.hasHover, actions::tryOn)
    if (account == null || first?.done != false) return null
    return previewTryOn(first.name, account.set, ui.roomlessReadings, platform, first.set, account::tryOn)
}

@Composable
private fun previewTryOn(
    name: String,
    set: StarterSet?,
    readings: Map<DeviceId, Map<ElementId, Element>>,
    platform: Platform,
    page: Int,
    onPick: (Int) -> Unit,
): CardTryOn? {
    val layouts by produceState<List<Layout>?>(null, set) { value = set?.let { tryOnLayouts(it, PreviewDevice) } }
    val views = previewViews(name, layouts, readings, platform)
    return remember(views, page, onPick) { views?.let { CardTryOn(it, page, platform.hasHover, onPick) } }
}

private val PreviewDevice = DeviceId(ByteString.EMPTY)

@Composable
private fun previewViews(name: String, layouts: List<Layout>?, readings: Map<DeviceId, Map<ElementId, Element>>, platform: Platform): List<PersonCardView>? {
    val own = remember(platform.deviceName, platform.deviceKind) {
        Device(device_id = PreviewDevice.bytes, name = platform.deviceName.orEmpty(), kind = platform.deviceKind)
    }
    val now by LocalNow.current
    return remember(name, layouts, readings, now, own) {
        val elements = mapOf(PreviewDevice to readings.values.flatMap { it.entries }.associate { it.toPair() })
        layouts?.map { resolveCard(Card(name = name, layout = it, devices = listOf(own)), setOf(PreviewDevice), elements, now, behind = emptySet()) }
    }
}

@Composable
private fun RenameMark(label: String) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Symbol("edit", size = NamePencil, tint = tint, contentDescription = label)
}

// The name in the own card header; a tap or the pencil of the hold menu turns it into a field with the name selected.
// Done, a touch outside, the keyboard closing or leaving the field saves, Escape drops what was typed, a blank field
// keeps the name. A saved name shows until the card brings it back.
@Composable
internal fun OwnName(
    name: String,
    renamable: Boolean,
    place: NameField? = null,
    pencil: Boolean = true,
    edit: NameEdit = remember { NameEdit() },
    onRename: (String) -> Unit,
) {
    val alone = remember { NameField() }
    val field = place ?: alone
    val shown = field.shown(name)
    val label = stringResource(Res.string.home_rename)
    if (!edit.open) {
        Row(
            Modifier
                .heightIn(min = 24.dp)
                .clickable(
                    interactionSource = null,
                    indication = FocusLayer(MaterialTheme.shapes.extraSmall, bleed = TextFocusBleed),
                    onClickLabel = label,
                    role = Role.Button,
                ) { edit.open = true }
                .testTag("own_name"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NamePencilGap),
        ) {
            Text(
                shown,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (renamable && field.saving == null && pencil) RenameMark(label)
        }
        return
    }
    NameInput(
        field,
        shown,
        MaterialTheme.typography.bodyLarge,
        onSave = { typed ->
            edit.open = false
            if (typed.isNotEmpty() && typed != name) onRename(typed)
        },
        onCancel = { edit.open = false },
        modifier = Modifier.width(IntrinsicSize.Max).claimsHold(cardAmbient().claims).testTag("own_name_field"),
    )
}

@Composable
internal fun rememberDemoTaps(onDemo: (() -> Unit)?): (() -> Unit)? {
    var taps by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf(TimeSource.Monotonic.markNow()) }
    return onDemo?.let { open ->
        {
            if (taps == 0 || first.elapsedNow().inWholeMilliseconds > DEMO_TAP_WINDOW_MS) {
                taps = 0
                first = TimeSource.Monotonic.markNow()
            }
            taps++
            if (taps >= DEMO_TAPS) {
                taps = 0
                open()
            }
        }
    }
}

// The first friend arrives where the samples were: the samples slide off sideways one after another,
// the friend's card rises to the spot a room with one lane gives it next and a ring ripples out of it. The block keeps its
// height, so the page under the finger does not move; onDone gets the height left below the friend's card, which the caller
// keeps as space.
@Composable
internal fun SamplesHandoff(samples: List<RoomCardUi>, friend: PersonUi, follow: ExpandFollow?, onDone: (Int) -> Unit) {
    val leaves = remember { samples.map { Animatable(0f) } }
    val arrival = remember { Animatable(0f) }
    val pulse = remember { Animatable(0f) }
    var block by remember { mutableIntStateOf(0) }
    var card by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { ListGap.roundToPx() }
    val ring = MaterialTheme.colorScheme.outlineVariant
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(friend.account) {
        coroutineScope {
            leaves.forEachIndexed { i, leave ->
                launch {
                    delay(i * LEAVE_STEP_MS)
                    leave.animateTo(1f, Motion.flyOff())
                }
            }
            launch {
                delay(ARRIVE_AFTER_MS)
                arrival.animateTo(1f, Motion.settle)
            }
            launch {
                delay(ARRIVE_AFTER_MS + PULSE_AFTER_MS)
                pulse.ringOnce()
            }
        }
        done((block - card - gap).coerceAtLeast(0))
    }
    val minHeight = with(LocalDensity.current) { block.toDp() }
    Column(Modifier.fillMaxWidth().heightIn(min = minHeight).onSizeChanged { if (block == 0) block = it.height }) {
        Box {
            Column(Modifier.padding(top = SampleGap), verticalArrangement = Arrangement.spacedBy(SampleGap)) {
                samples.forEachIndexed { i, sample ->
                    SampleCard(
                        sample,
                        follow,
                        Modifier.graphicsLayer {
                            val p = leaves[i].value
                            translationX = p * size.width * LEAVE_TRAVEL
                            alpha = 1f - p
                        },
                    )
                }
            }
            Box(
                Modifier.onSizeChanged { card = it.height }.arrivalRings(ring) { pulse.value }.graphicsLayer {
                    val p = arrival.value
                    alpha = (p / ARRIVE_FADE).coerceAtMost(1f)
                    translationY = (1f - p) * ArriveRise.toPx()
                },
            ) {
                PersonCard(friend, hold = null, media = null, follow = follow)
            }
        }
    }
}

private const val LEAVE_STEP_MS = 70L
private const val LEAVE_TRAVEL = 1.1f
private const val ARRIVE_AFTER_MS = 160L
private const val ARRIVE_FADE = 0.6f
private val ArriveRise = 24.dp
private const val PULSE_AFTER_MS = 200L

@Stable
internal class SampleTouch(val stickers: StickerActions, val hold: HoldMenu, val media: MediaFiles?, private val overlay: () -> RoomsOverlayState) {
    val incoming: NoteInFlight? get() = overlay().incomingSticker(SamplesRoom)
    val viewing: AccountId? get() = overlay().viewingStickers(SamplesRoom)
}

// Sample friends are touched like real cards, with the hold menu (stickers only, as on a friend's card), their posts in
// the media viewer and the stickers put on them; what a touch leaves stays in RoomsState and never reaches the agent.
@Composable
internal fun SampleCards(
    samples: List<RoomCardUi>,
    modifier: Modifier = Modifier,
    laneWidth: Dp = SampleLaneWidth,
    follow: ExpandFollow? = null,
    touch: SampleTouch? = null,
    onExampleTap: (() -> Unit)? = null,
    cardModifier: (Int) -> Modifier = { Modifier },
) {
    CardLanes(samples, keyOf = { it.account.bytes.hex() }, minLaneWidth = laneWidth, gap = SampleGap, animateMoves = false, modifier = modifier) { card ->
        val index = samples.indexOf(card)
        SampleCard(card, follow, cardModifier(index), touch, onExampleTap = onExampleTap.takeIf { index == 0 })
    }
}

@Composable
private fun SampleCard(card: RoomCardUi, follow: ExpandFollow?, modifier: Modifier = Modifier, touch: SampleTouch? = null, onExampleTap: (() -> Unit)? = null) {
    val stickers = touch?.stickers
    // The home of the first room composes the samples anew, and a queued tile mount would blank the tiles already on screen.
    CompositionLocalProvider(LocalTileMountPage provides null) {
        CardItem(
            card, follow, touch?.hold, null, { _, _ -> }, touch?.media,
            incomingSticker = touch?.incoming,
            onOpenSticker = stickers?.let { open -> { owner, index, bounds, row -> open.openStickers(SamplesRoom, owner.account, index, bounds, row) } },
            viewingStickers = touch?.viewing,
            stickerOrder = { owner -> stickers?.stickerOrder(SamplesRoom, owner).orEmpty() },
            modifier = modifier,
            onExampleTap = onExampleTap,
        )
    }
}

// One surface step below a real card, so a sample sits back from the own card.
internal val ColorScheme.sampleSurface: Color get() = if (surface.luminance() < 0.5f) surfaceContainer else surfaceContainerLowest

internal fun Modifier.sampleOutline(color: Color): Modifier = drawWithContent {
    drawContent()
    val stroke = SampleStroke.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(CardCorner.toPx() - stroke / 2),
        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(SampleDash.toPx(), SampleDashGap.toPx()))),
    )
}

@Composable
internal fun NoRoomBar(
    onSettings: PageDoor,
    connection: ConnectionPanelHost?,
    account: FirstAccount?,
    onSignIn: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val first = account?.ui?.collectAsStateWithLifecycle()?.value
    DisposableEffect(connection) { onDispose { connection?.state?.account(null) } }
    SideEffect { connection?.state?.account(first?.problem, first?.trying == true) { account?.retry() } }
    HomeBar(onSettings, connection, modifier) {
        HomeTitle(stringResource(Res.string.app_name), Modifier.weight(1f))
        if (onSignIn != null) SignInButton(onSignIn)
    }
}

@Composable
internal fun samplesBeside(
    samples: List<RoomCardUi>,
    onDemo: (() -> Unit)?,
    touch: SampleTouch?,
    under: @Composable () -> Unit,
    onCardHeight: (RoomId?, Int) -> Unit,
    entry: LaunchEntry? = null,
    onArrive: () -> Unit = {},
): SamplesPlace.Beside {
    val demo = rememberDemoTaps(onDemo)
    return SamplesPlace.Beside(if (entry == null || entry.cardsMounted) samples else emptyList(), under, onCardHeight, onArrive) { card, follow ->
        val index = samples.indexOfFirst { it.account == card.account }
        SampleCard(card, follow, Modifier.launchEntry(entry, LaunchEntry.OWN + 1 + index), touch, onExampleTap = demo.takeIf { index == 0 })
    }
}

@Composable
internal fun SamplesBlock(
    samples: List<RoomCardUi>,
    onDemo: (() -> Unit)?,
    modifier: Modifier = Modifier,
    laneWidth: Dp = SampleLaneWidth,
    follow: ExpandFollow? = null,
    entry: LaunchEntry? = null,
    touch: SampleTouch? = null,
) {
    val demo = rememberDemoTaps(onDemo)
    Column(modifier.fillMaxWidth().padding(top = SampleGap).findSplashLanding { entry?.landing = it }) {
        val shown = if (entry == null || entry.cardsMounted) samples else emptyList()
        SampleCards(shown, laneWidth = laneWidth, follow = follow, touch = touch, onExampleTap = demo) { Modifier.launchEntry(entry, LaunchEntry.OWN + 1 + it) }
    }
}

// The own card and each sample card rise and fade in one after another. A part that has not
// started yet stays hidden, so the first frame shows none of them. After the first frame every part is composed and
// drawn at an invisible alpha, so its layout, images and shaders are ready before anything moves (the first draw of a
// card after a fresh install took the renderer 40-115 ms on the Xiaomi). The entry then waits, up to a second, for the
// own card, and for steady frames after that. With a splash landing it also waits for the splash to be handed over,
// and starts as the letter takes off, so the card rises to meet it.
@Stable
internal class LaunchEntry(val plays: Boolean) {
    var landing: SplashLanding? = null
    private val stagger = Stagger(ENTRY_START_MS, ENTRY_STAGGER_MS)
    val done get() = !plays || stagger.done
    val moving get() = stagger.moving
    var cardsMounted by mutableStateOf(!plays)
        private set

    fun alpha(part: Int): Float = when {
        done -> 1f
        cardsMounted -> stagger.alpha(part).coerceAtLeast(WARM_ALPHA)
        else -> 0f
    }

    fun rise(part: Int): Float = if (done) 1f else stagger.rise(part)

    fun landed(): Boolean = rise(OWN) >= LANDED_RISE

    suspend fun play(parts: Int, effects: FiniteAnimationSpec<Float>, ownCardReady: () -> Boolean = { true }) {
        awaitDrawn()
        cardsMounted = true
        awaitUntil(ReadyWait, ownCardReady)
        landing?.awaitCover()
        val began = awaitSteadyFrames(STEADY_FRAMES, SteadyFrame, SteadyWait).inWholeMilliseconds
        landing?.takeOff()
        stagger.play(parts, began, effects)
    }

    companion object {
        const val OWN = 0
    }
}

internal fun Modifier.launchEntry(entry: LaunchEntry?, part: Int): Modifier = if (entry == null || !entry.plays) {
    this
} else {
    graphicsLayer {
        alpha = entry.alpha(part)
        translationY = (1f - entry.rise(part)) * EntryRise.toPx()
    }
}

// The friend whose first card has just come. hadRow: their row stood in the room before the card, so it opens there.
internal class FirstFriend(val card: PersonUi?, val hadRow: Boolean)

@Composable
internal fun rememberFirstFriend(handoff: AccountId?, room: RoomId?, pages: @Composable (RoomId) -> State<RoomUiState?>?): FirstFriend {
    val page = room?.let { pages(it) }
    val waited = remember { HashSet<AccountId>() }
    val waiting by remember(page) {
        derivedStateOf { page?.value?.cards.orEmpty().filter { (it as? SealedUi)?.why is SealedWhy.KeyMissing }.map { it.account } }
    }
    SideEffect { waited += waiting }
    val hadRow = handoff in waited
    val card by remember(page, handoff) { derivedStateOf { page?.value?.cards.orEmpty().firstOrNull { it.account == handoff } as? PersonUi } }
    return FirstFriend(card.takeUnless { hadRow }, hadRow)
}
