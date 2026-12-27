package app.fresence.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.resources.action_close
import app.fresence.model.AccountLeaving
import app.fresence.ui.offer.rememberOfferQr
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.device_link_new_title
import app.fresence.ui.resources.link_new_code
import app.fresence.ui.resources.link_show_account_step_open
import app.fresence.ui.resources.link_show_account_step_open_new
import app.fresence.ui.resources.link_show_account_step_scan
import app.fresence.ui.resources.link_show_account_title
import app.fresence.ui.resources.link_show_account_title_new
import app.fresence.ui.resources.link_show_copy
import app.fresence.ui.resources.link_show_link_computer
import app.fresence.ui.resources.link_show_refused_phone
import app.fresence.ui.resources.link_show_step_compare
import app.fresence.ui.resources.link_show_step_open_other
import app.fresence.ui.resources.link_show_step_open_phone
import app.fresence.ui.resources.link_show_step_scan
import app.fresence.ui.resources.link_show_this_phone
import app.fresence.ui.resources.link_show_try_again
import app.fresence.ui.resources.server_open
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.QrPlate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes
import app.fresence.uikit.resources.Res as KitRes

private val WideFrom = 720.dp
private val NarrowWidth = 480.dp
private val StepsWidth = 460.dp
private val ColumnsGap = 72.dp
private val NarrowPlate = 280.dp
private val DialogPlate = 392.dp
private val DialogAround = 300.dp
private val WidePlateMin = 240.dp
private val WidePlateMax = 452.dp
private val UnderPlate = 120.dp
private val UnderPlateGap = 16.dp
private val PageInset = 24.dp
private val QuietZone = 24.dp
private val PictureSize = 40.dp
private val UnderCode = PictureSize + UnderPlateGap
private val ButtonHeight = 48.dp
private val ButtonWidth = 200.dp

private sealed interface ShownCode {
    data object Making : ShownCode

    data class Code(val code: String) : ShownCode

    data class Stopped(val problem: LinkProblem) : ShownCode
}

@Composable
fun NewShowScreen(
    state: NewShowState,
    computer: Boolean,
    onBack: () -> Unit,
    done: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onServer: (() -> Unit)? = null,
    leaving: AccountLeaving? = null,
    onCancelLeaving: () -> Unit = {},
) {
    val ui by state.ui.collectAsStateWithLifecycle()
    LaunchedEffect(state) { state.show() }
    HapticOnChange(Haptic.JOINED.takeIf { ui == NewShowUi.Done })
    val back = {
        state.dismiss()
        onBack()
    }
    AnimatedContent(
        leaving.takeIf { ui == NewShowUi.Making },
        modifier.fillMaxSize(),
        transitionSpec = { swapInPlace() },
        contentKey = { it != null },
        label = "link_show_leaving",
    ) { step ->
        if (step != null) {
            LinkBusy(step, onCancelLeaving, back)
        } else {
            NewShowContent(ui, computer, back, state::retry, done, onServer = onServer)
        }
    }
}

@Composable
fun NewShowContent(
    ui: NewShowUi,
    computer: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    done: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onServer: (() -> Unit)? = null,
) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedContent(
        ui,
        modifier.fillMaxSize(),
        transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
        contentKey = { shown -> shown.takeIf { it.joined } },
        label = "link_show_new",
    ) { shown ->
        val code = when (shown) {
            NewShowUi.Arriving -> {
                LinkArriving(onBack)
                return@AnimatedContent
            }
            NewShowUi.Done -> {
                done()
                return@AnimatedContent
            }
            NewShowUi.Making -> ShownCode.Making
            is NewShowUi.Showing -> ShownCode.Code(shown.code)
            is NewShowUi.Stopped -> ShownCode.Stopped(shown.problem)
        }
        ShowPage(onBack, onServer = onServer, action = { (code as? ShownCode.Code)?.let { CopyCode(it.code) } }) { wide, height ->
            val title = stringResource(if (computer) Res.string.device_link_new_title else Res.string.link_show_this_phone)
            val steps = listOf(
                if (computer) Res.string.link_show_step_open_phone else Res.string.link_show_step_open_other,
                Res.string.link_show_step_scan,
                Res.string.link_show_step_compare,
            )
            val below: @Composable ColumnScope.(ShownCode) -> Unit = { face ->
                when (face) {
                    is ShownCode.Code -> LinkPictureRow(face.code, size = PictureSize)
                    is ShownCode.Stopped -> Stopped(face.problem, computer, onRetry)
                    ShownCode.Making -> Unit
                }
            }
            if (wide) {
                val plate = (height - UnderPlate - PageInset * 2).coerceIn(WidePlateMin, WidePlateMax)
                Row(horizontalArrangement = Arrangement.spacedBy(ColumnsGap), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false).widthIn(max = StepsWidth), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                        Text(title, style = MaterialTheme.typography.displaySmall)
                        Steps(steps, large = true)
                    }
                    CodeFace(code, plate, Modifier.width(plate), UnderCode, below)
                }
            } else {
                Column(
                    Modifier.widthIn(max = NarrowWidth).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    CodeFace(code, NarrowPlate, Modifier.widthIn(max = NarrowPlate), UnderCode, below)
                    Steps(steps, large = false)
                }
            }
        }
    }
}

@Composable
fun AccountShowDialog(
    state: AccountShowState,
    computer: Boolean,
    onDismiss: () -> Unit,
    confirm: @Composable (AccountShowUi.Confirm) -> Unit,
    done: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLinkComputer: (() -> Unit)? = null,
) {
    val ui by state.ui.collectAsStateWithLifecycle()
    LaunchedEffect(state) { state.show() }
    HapticOnChange(Haptic.JOINED.takeIf { ui == AccountShowUi.Done })
    val close = {
        if ((ui as? AccountShowUi.Confirm)?.linking != true) {
            state.dismiss()
            onDismiss()
        }
    }
    AccountShowFrame(ui, computer, close, state::retry, confirm, done, modifier, onLinkComputer)
}

@Composable
fun AccountShowFrame(
    ui: AccountShowUi,
    computer: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    confirm: @Composable (AccountShowUi.Confirm) -> Unit,
    done: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLinkComputer: (() -> Unit)? = null,
) {
    if (computer) {
        FresenceDialog(
            onDismissRequest = onClose,
            confirmButton = {
                if (ui.showsCode) {
                    TextButton(onClick = onClose, shapes = ButtonDefaults.shapes(), modifier = Modifier.focusRequester(rememberFocusOnShow())) {
                        Text(stringResource(CardRes.string.action_close))
                    }
                }
            },
            dismissButton = onLinkComputer?.takeIf { ui.showsCode }?.let { link -> { LinkComputerButton(link) } },
            text = {
                AccountShowContent(ui, computer, onRetry, confirm, done, modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
            },
        )
    } else {
        ShowPage(onClose, modifier, action = { (ui as? AccountShowUi.Showing)?.let { CopyCode(it.code) } }) { _, _ ->
            AccountShowContent(ui, computer, onRetry, confirm, done, Modifier.widthIn(max = NarrowWidth).fillMaxWidth(), onLinkComputer)
        }
    }
}

@Composable
private fun LinkComputerButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.link_show_link_computer)) }
}

private val AccountShowUi.showsCode get() = this is AccountShowUi.Making || this is AccountShowUi.Showing || this is AccountShowUi.Stopped

@Composable
private fun dialogPlate(): Dp {
    val window = LocalWindowInfo.current.containerSize.height
    return (with(LocalDensity.current) { window.toDp() } - DialogAround).coerceIn(WidePlateMin, DialogPlate)
}

@Composable
fun AccountShowContent(
    ui: AccountShowUi,
    computer: Boolean,
    onRetry: () -> Unit,
    confirm: @Composable (AccountShowUi.Confirm) -> Unit,
    done: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLinkComputer: (() -> Unit)? = null,
) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedContent(
        ui,
        modifier,
        transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
        contentAlignment = Alignment.TopCenter,
        contentKey = {
            when (it) {
                is AccountShowUi.Confirm -> AccountShowUi.Confirm::class
                AccountShowUi.Done -> AccountShowUi.Done::class
                AccountShowUi.Making, is AccountShowUi.Showing, is AccountShowUi.Stopped -> null
            }
        },
        label = "link_show_account",
    ) { shown ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val code = when (shown) {
                is AccountShowUi.Confirm -> {
                    confirm(shown)
                    return@Column
                }
                AccountShowUi.Done -> {
                    done()
                    return@Column
                }
                AccountShowUi.Making -> ShownCode.Making
                is AccountShowUi.Showing -> ShownCode.Code(shown.code)
                is AccountShowUi.Stopped -> ShownCode.Stopped(shown.problem)
            }
            AccountTitle(computer, code)
            Spacer(Modifier.height(20.dp))
            CodeFace(code, if (computer) dialogPlate() else NarrowPlate, Modifier.fillMaxWidth()) { face ->
                if (face is ShownCode.Stopped) {
                    Stopped(face.problem, computer, onRetry)
                } else {
                    Steps(
                        listOf(
                            if (computer) Res.string.link_show_account_step_open else Res.string.link_show_account_step_open_new,
                            Res.string.link_show_account_step_scan,
                        ),
                        large = false,
                    )
                }
            }
            onLinkComputer?.let {
                Spacer(Modifier.height(12.dp))
                LinkComputerButton(it)
            }
        }
    }
}

@Composable
private fun AccountTitle(computer: Boolean, code: ShownCode) {
    Box(Modifier.fillMaxWidth().then(if (computer) Modifier.heightIn(min = ButtonHeight) else Modifier)) {
        Text(
            stringResource(if (computer) Res.string.link_show_account_title else Res.string.link_show_account_title_new),
            Modifier.align(Alignment.Center).padding(horizontal = if (computer) ButtonHeight else 0.dp),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (computer && code is ShownCode.Code) Box(Modifier.align(Alignment.CenterEnd)) { CopyCode(code.code) }
    }
}

@Composable
private fun ShowPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onServer: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
    content: @Composable (wide: Boolean, height: Dp) -> Unit,
) {
    BackHandler { onBack() }
    Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            val label = stringResource(KitRes.string.action_back)
            Tooltip(label) {
                IconButton(onClick = onBack, Modifier.size(ButtonHeight)) { Symbol("arrow_back", contentDescription = label) }
            }
            Box(Modifier.align(Alignment.TopEnd)) { action() }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= WideFrom
            val height = maxHeight
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PageInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { content(wide, height) }
        }
        onServer?.let {
            TextButton(onClick = it, modifier = Modifier.align(Alignment.CenterHorizontally), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.server_open))
            }
        }
    }
}

@Composable
private fun Steps(texts: List<StringResource>, large: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (large) 28.dp else 12.dp)) {
        texts.forEachIndexed { index, text ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(if (large) 40.dp else 32.dp).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${index + 1}", style = if (large) type.titleMedium else type.labelLarge, color = colors.onSecondaryContainer)
                }
                Text(
                    stringResource(text),
                    Modifier.weight(1f, fill = false),
                    style = if (large) type.titleLarge else type.bodyLarge,
                    color = colors.onSurface,
                )
            }
        }
    }
}

@Composable
private fun CodeFace(
    shown: ShownCode,
    plate: Dp,
    modifier: Modifier = Modifier,
    underMin: Dp = UnderPlate,
    below: @Composable ColumnScope.(ShownCode) -> Unit,
) {
    Crossfade(shown, modifier, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { face ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val colors = MaterialTheme.colorScheme
            Surface(
                Modifier.widthIn(max = plate).fillMaxWidth().aspectRatio(1f),
                color = if (face is ShownCode.Code) QrPlate else colors.surfaceContainerHighest,
                shape = MaterialTheme.shapes.large,
            ) {
                Box(Modifier.padding(QuietZone), contentAlignment = Alignment.Center) {
                    when (face) {
                        is ShownCode.Code -> Image(rememberOfferQr(face.code), contentDescription = null, Modifier.fillMaxSize())
                        is ShownCode.Stopped -> Symbol(face.problem.icon(), size = 56.dp, tint = colors.onSurfaceVariant)
                        ShownCode.Making -> LoadingIndicator()
                    }
                }
            }
            Column(Modifier.heightIn(min = underMin).padding(top = UnderPlateGap), horizontalAlignment = Alignment.CenterHorizontally) { below(face) }
        }
    }
}

@Composable
private fun CopyCode(code: String) {
    val runner = LocalRunner.current
    val copied = rememberAnswer<Unit> { CopiedHold }
    val done = copied.value != null
    val label = stringResource(Res.string.link_show_copy)
    Tooltip(label) {
        IconButton(onClick = { runner.copy(code) { copied.show(Unit) } }, Modifier.size(ButtonHeight)) {
            CopySymbol(done, contentDescription = if (done) stringResource(KitRes.string.action_copied) else label)
        }
    }
}

private fun LinkProblem.icon() = when (this) {
    LinkProblem.Offline -> "cloud_off"
    LinkProblem.Expired -> "schedule"
    LinkProblem.Refused -> "block"
    LinkProblem.InvalidCode,
    LinkProblem.OtherServer,
    LinkProblem.CodeUsed,
    LinkProblem.CodeForNewDevice,
    LinkProblem.CodeFromNewDevice,
    LinkProblem.OwnCode,
    LinkProblem.DeletionWaiting,
    is LinkProblem.Limited,
    LinkProblem.Failed,
    -> "error"
}

@Composable
private fun ColumnScope.Stopped(problem: LinkProblem, computer: Boolean, onRetry: () -> Unit) {
    val refusedOnPhone = problem == LinkProblem.Refused && computer
    Text(
        stringResource(if (refusedOnPhone) Res.string.link_show_refused_phone else problemText(problem)),
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(12.dp))
    val again = problem == LinkProblem.Offline || problem == LinkProblem.Failed || problem is LinkProblem.Limited
    Button(onClick = onRetry, modifier = Modifier.widthIn(min = ButtonWidth).heightIn(min = ButtonHeight), shapes = ButtonDefaults.shapes()) {
        Text(stringResource(if (again) Res.string.link_show_try_again else Res.string.link_new_code))
    }
}
