@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:standard:max-line-length")

package app.fresence.ui.feedback

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.fresence.card.resources.action_close
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsItem
import app.fresence.ui.SettingsRowGap
import app.fresence.ui.SettingsSwitch
import app.fresence.ui.SwitchItem
import app.fresence.ui.WARM_ALPHA
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_more
import app.fresence.ui.resources.feedback_account
import app.fresence.ui.resources.feedback_bug
import app.fresence.ui.resources.feedback_bug_placeholder
import app.fresence.ui.resources.feedback_context
import app.fresence.ui.resources.feedback_crash
import app.fresence.ui.resources.feedback_idea
import app.fresence.ui.resources.feedback_idea_placeholder
import app.fresence.ui.resources.feedback_idea_title
import app.fresence.ui.resources.feedback_log
import app.fresence.ui.resources.feedback_log_hint
import app.fresence.ui.resources.feedback_screenshot
import app.fresence.ui.resources.feedback_screenshot_add
import app.fresence.ui.resources.feedback_screenshot_add_hint
import app.fresence.ui.resources.feedback_screenshot_add_hint_gallery
import app.fresence.ui.resources.feedback_screenshot_hint
import app.fresence.ui.resources.feedback_screenshot_hint_desktop
import app.fresence.ui.resources.feedback_screenshot_mark
import app.fresence.ui.resources.feedback_send
import app.fresence.ui.resources.feedback_share
import app.fresence.ui.resources.feedback_title
import app.fresence.ui.resources.feedback_version
import app.fresence.ui.viewmodel.runQuietly
import app.fresence.uikit.Button
import app.fresence.uikit.DropdownMenuItem
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FilterChip
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Haptic
import app.fresence.uikit.IconButton
import app.fresence.uikit.InspectedScreen
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.isSendKey
import app.fresence.uikit.keyboardIsOpenOrComing
import app.fresence.uikit.now
import app.fresence.uikit.position
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.reportsUserActed
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.random.Random
import app.fresence.card.resources.Res as CardRes

private const val MESSAGE_MAX_LENGTH = 2000
private const val SHOWN_ACCOUNT_CHARS = 6
private const val PREVIEW_LINES = 300
private val ThumbMaxSize = 80.dp to 86.dp
private const val DETACHED_ALPHA = 0.4f
private val WarmIndicatorSize = 24.dp
private const val FEEDBACK_KEY = "feedback"
private const val FEEDBACK_DRAFT_KEY = "feedback_draft"
private const val FEEDBACK_CODE_CHARS = 4

// Without 0/O and 1/I, so a code read aloud or retyped from a screenshot stays the same.
private const val FEEDBACK_CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
internal val SendHeight = 48.dp
private val FormGap = 12.dp
private val CursorShakeTravel = 40.dp
private val ChipIconSize = 18.dp
private const val LEAVE_THRESHOLD = 0.001f
private const val SEND_WINDOW = 0.5f
private const val FORM_LEFT = 0.98f
private const val FORM_LEAVE_SCALE = 0.92f
private val FormLeaveDrop = 32.dp

@Immutable
class CrashOffer(val pending: Boolean, val tell: () -> Unit)

@Immutable
class FeedbackEntry(val crash: CrashOffer = CrashOffer(false) {}, private val open: (FeedbackRequest) -> Unit = {}) {
    operator fun invoke(request: FeedbackRequest) = open(request)
}

val LocalFeedback = compositionLocalOf { FeedbackEntry() }

fun Modifier.recordedInto(layer: GraphicsLayer, hidden: () -> Boolean = { false }): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    if (!hidden()) drawLayer(layer)
}

fun Modifier.onCursorShake(onShake: () -> Unit): Modifier = pointerInput(Unit) {
    val detector = CursorShakeDetector(CursorShakeTravel.toPx())
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull() ?: continue
            if (event.type != PointerEventType.Move || change.type != PointerType.Mouse || change.pressed) continue
            if (!event.keyboardModifiers.isShiftPressed) {
                detector.reset()
                continue
            }
            if (detector.move(change.position.x, change.uptimeMillis)) onShake()
        }
    }
}

internal fun feedbackCode(random: Random = Random.Default): String =
    (1..FEEDBACK_CODE_CHARS).map { FEEDBACK_CODE_ALPHABET[random.nextInt(FEEDBACK_CODE_ALPHABET.length)] }.joinToString("")

fun lastLines(text: String, count: Int): String = text.trimEnd().lines().takeLast(count).joinToString("\n")

class FeedbackAccount(val accountId: String?, val version: String?)

@Composable
fun FeedbackSheet(state: FeedbackState, platform: Platform, request: FeedbackRequest, onReports: (() -> Unit)?, onDismiss: () -> Unit) = FresenceSheet(
    onDismiss,
    dismissible = !state.sending,
    padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    spacing = FormGap,
    withKeyboard = true,
) {
    val openReports = onReports?.let { open ->
        {
            open()
            onDismiss()
        }
    }
    FeedbackForm(state, platform, request, onDismiss, onReports = openReports)
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ColumnScope.FeedbackForm(state: FeedbackState, platform: Platform, request: FeedbackRequest, onDone: () -> Unit, onReports: (() -> Unit)? = {}) {
    val initial = platform.sentReports?.draft?.value ?: FeedbackDraft()
    val runner = LocalRunner.current
    val haptics = rememberHaptics()
    val accountId = state.account.accountId
    var kind by rememberSaveable { mutableStateOf(initial.kind) }
    var message by rememberSaveable { mutableStateOf(initial.message) }
    var attachLog by rememberSaveable { mutableStateOf(false) }
    var attachScreenshot by rememberSaveable { mutableStateOf(initial.attachScreenshot) }
    var added by remember(request) { mutableStateOf<ImageBitmap?>(null) }
    var marked by remember(request) { mutableStateOf<MarkedScreenshot?>(null) }
    val othersCovers = remember(request) { othersCovered(request.tiles) }
    val coverLayer = rememberGraphicsLayer()
    val density = LocalDensity.current
    LaunchedEffect(request) {
        val shot = request.screenshot ?: return@LaunchedEffect
        if (othersCovers.isNotEmpty() && marked == null) marked = coverLayer.marked(shot, othersCovers, density)
    }
    var markingUp by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    val form = rememberSaveable { state.openForm() }
    val delivery = state.delivery(form)
    val busy = delivery == ReportDelivery.Sending || delivery is ReportDelivery.Arrived
    val leave = rememberSettle(0f, Motion.panel(LEAVE_THRESHOLD))
    MarkFrames(FrameAction.FEEDBACK_SEND) { leave.running }
    LaunchedEffect(busy) { leave.settle(if (busy) 1f else 0f) }
    val reveal = rememberDisclosure()
    val keyboardOpen = keyboardIsOpenOrComing()
    var chipsShown by remember { mutableStateOf(keyboardOpen) }
    if (!busy) chipsShown = keyboardOpen
    var formTop by remember { mutableIntStateOf(0) }
    var formHeight by remember { mutableIntStateOf(0) }
    var sentFrom by remember { mutableStateOf<Int?>(null) }
    val focus = LocalFocusManager.current
    val now = LocalNow.current
    if (previewing) LogPreview(platform) { previewing = false }
    val original = added ?: request.screenshot
    val coversPending = added == null && marked == null && othersCovers.isNotEmpty()
    val tiles = request.tiles.takeIf { added == null }.orEmpty()
    fun attach(screenshot: ImageBitmap) {
        added = screenshot
        marked = null
        attachScreenshot = true
    }
    if (markingUp && original != null) {
        Dialog(onDismissRequest = LocalPageBack.current.acting { markingUp = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ScreenshotMarkup(original, marked?.marks.orEmpty(), onDone = {
                marked = it
                attachScreenshot = true
                markingUp = false
            }, onClose = { markingUp = false }, tiles = tiles)
        }
    }
    val screen = original?.takeIf { tiles.isNotEmpty() && (attachLog || attachScreenshot) }?.let { shot ->
        val pointed = pointedTiles(marked?.marks.orEmpty(), tiles)
        InspectedScreen(shot.width, shot.height, tiles.mapIndexed { index, tile -> tile.copy(pointed = index in pointed) })
    }
    val screenshot = marked?.image ?: original?.takeUnless { coversPending }
    val report = FeedbackReport(kind, message.trim(), attachLog, screenshot?.takeIf { attachScreenshot }, request.afterCrash, accountId, screen)
    val canSend = report.message.isNotEmpty() && !busy
    fun send() {
        focus.clearFocus()
        state.send(form, report, platform, { now.value }) { action ->
            runner.run(FEEDBACK_KEY, { haptics.onFailure(Haptic.SEND_FAILED, action) })
        }
    }
    LaunchedEffect(delivery) {
        if (delivery !is ReportDelivery.Arrived || !leave.await { it >= FORM_LEFT }.arrived) return@LaunchedEffect
        sentFrom = formHeight
        state.formLeft(form)
    }
    fun keepDraft() = runner.runQuietly(FEEDBACK_DRAFT_KEY, "feedback_draft_save_failed", platform::logWarn) { state.saveDraft(kind, message) }
    if (delivery is ReportDelivery.Sent) {
        Sent(delivery.code, kind, sentFrom, onDone, onReports.takeIf { platform.sentReports != null })
        return
    }
    val scroll = rememberScrollState()
    val edge = MaterialTheme.colorScheme.outline
    val pickScreenshot = { runner.run("pick_screenshot", { platform.screenshots?.pick() }) { it?.let(::attach) } }
    Column(
        Modifier.weight(1f, fill = false).onPlaced { formTop = it.positionInRoot().y.roundToInt() }.graphicsLayer {
            val left = leave.value
            alpha = 1 - left
            scaleX = lerp(1f, FORM_LEAVE_SCALE, left)
            scaleY = scaleX
            translationY = left * FormLeaveDrop.toPx()
            transformOrigin = TransformOrigin(0.5f, 1f)
        }.drawWithContent {
            drawContent()
            if (scroll.canScrollForward) drawLine(edge, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }.verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(FormGap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    if (kind ==
                        FeedbackKind.IDEA
                    ) {
                        Res.string.feedback_idea_title
                    } else {
                        Res.string.feedback_title
                    },
                ),
                Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            if ((platform.logSharing != null) && (platform.feedback != null)) ShareMenu { runner.run("logs", { platform.logSharing?.share(message) }) }
        }
        Overlap(request.afterCrash) { afterCrash ->
            if (afterCrash) {
                CrashNote()
            } else {
                SegmentedChoice(FeedbackKind.entries, kind, label = {
                    stringResource(
                        if (it ==
                            FeedbackKind.BUG
                        ) {
                            Res.string.feedback_bug
                        } else {
                            Res.string.feedback_idea
                        },
                    )
                }) {
                    kind = it
                    keepDraft()
                }
            }
        }
        MessageField(
            message,
            stringResource(if (kind == FeedbackKind.BUG) Res.string.feedback_bug_placeholder else Res.string.feedback_idea_placeholder),
            onKey = key@{ event ->
                if (event.isSendKey() && (platform.feedback != null)) {
                    if (event.type == KeyEventType.KeyDown && canSend) send()
                    return@key true
                }
                val pasted = if (event.isPaste() && (platform.screenshots != null)) platform.screenshots?.pasted() else null
                pasted?.let(::attach)
                pasted != null
            },
            onEdit = {
                message = it
                keepDraft()
            },
        )
        Column {
            AnimatedVisibility(!chipsShown, enter = reveal.enter, exit = reveal.exit) {
                Column(Modifier.padding(bottom = FormGap), verticalArrangement = Arrangement.spacedBy(SettingsRowGap)) {
                    val screenshotRow = screenshot != null || (platform.screenshots != null)
                    if ((platform.logSharing != null)) {
                        SwitchItem(
                            if (screenshotRow) GroupPosition.FIRST else GroupPosition.SINGLE,
                            "description",
                            IconTone.NEUTRAL,
                            stringResource(Res.string.feedback_log),
                            stringResource(Res.string.feedback_log_hint),
                            attachLog,
                            onCheckedChange = { attachLog = it },
                            onClick = { previewing = true },
                        )
                    }
                    val screenshotPosition = if ((platform.logSharing != null)) GroupPosition.LAST else GroupPosition.SINGLE
                    if (screenshot != null) {
                        ScreenshotItem(screenshotPosition, screenshot, attachScreenshot, platform.hasHover, onMarkUp = { markingUp = true }, onAttach = {
                            attachScreenshot =
                                it
                        })
                    } else if ((platform.screenshots != null)) {
                        SettingsItem(
                            screenshotPosition,
                            "add_photo_alternate",
                            IconTone.NEUTRAL,
                            stringResource(Res.string.feedback_screenshot_add),
                            stringResource(
                                if (PhotoSource.GALLERY in
                                    platform.photoSources?.sources.orEmpty()
                                ) {
                                    Res.string.feedback_screenshot_add_hint_gallery
                                } else {
                                    Res.string.feedback_screenshot_add_hint
                                },
                            ),
                            onClick = { pickScreenshot() },
                        )
                    }
                }
            }
            Text(
                stringResource(Res.string.feedback_context, contextLine(platform, state.version, accountId)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Column(Modifier.fillMaxWidth()) {
        AnimatedVisibility(chipsShown, enter = reveal.enter, exit = reveal.exit) {
            AttachChips(
                showLog = (platform.logSharing != null),
                attachLog = attachLog,
                onLog = { attachLog = it },
                hasScreenshot = screenshot != null,
                canAddScreenshot = (platform.screenshots != null),
                attachScreenshot = attachScreenshot,
                onScreenshot = { attachScreenshot = it },
                onAddScreenshot = { pickScreenshot() },
                onMarkUp = { markingUp = true },
                modifier = Modifier.padding(bottom = FormGap),
            )
        }
        if ((platform.feedback != null)) {
            LoadingIndicatorWarmup()
            Button(
                onClick = { send() },
                modifier = Modifier.align(Alignment.CenterHorizontally).narrowedTo(SendHeight) {
                    (leave.value / SEND_WINDOW).coerceIn(0f, 1f)
                }.heightIn(min = SendHeight)
                    .onPlaced { formHeight = (it.positionInRoot().y + it.size.height).roundToInt() - formTop },
                enabled = canSend,
                colors = if (busy) {
                    ButtonDefaults.buttonColors(
                        disabledContainerColor = MaterialTheme.colorScheme.primary,
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                contentPadding = if (busy) PaddingValues() else ButtonDefaults.ContentPadding,
                shapes = ButtonDefaults.shapes(),
            ) {
                if (busy) {
                    LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
                } else {
                    Text(stringResource(Res.string.feedback_send), softWrap = false)
                }
            }
        } else if ((platform.logSharing != null)) {
            Button(onClick = {
                runner.run("logs", { platform.logSharing?.share(message) })
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.feedback_share))
            }
        }
    }
}

@Composable
private fun MessageField(message: String, placeholder: String, onKey: (KeyEvent) -> Boolean, onEdit: (String) -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(message, TextRange(message.length))) }
    OutlinedTextField(
        shape = FieldShape,
        value = field.copy(text = message),
        onValueChange = {
            val next = it.copy(text = it.text.take(MESSAGE_MAX_LENGTH))
            val edited = next.text != field.text
            field = next
            if (edited) onEdit(next.text)
        },
        modifier = Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()).onPreviewKeyEvent(onKey),
        placeholder = { Text(placeholder) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        minLines = 4,
    )
}

@Composable
private fun AttachChips(
    showLog: Boolean,
    attachLog: Boolean,
    onLog: (Boolean) -> Unit,
    hasScreenshot: Boolean,
    canAddScreenshot: Boolean,
    attachScreenshot: Boolean,
    onScreenshot: (Boolean) -> Unit,
    onAddScreenshot: () -> Unit,
    onMarkUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!showLog && !hasScreenshot && !canAddScreenshot) return
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showLog) AttachChip(attachLog, { onLog(!attachLog) }, stringResource(Res.string.feedback_log), if (attachLog) "check" else "description")
        if (hasScreenshot || canAddScreenshot) {
            AttachChip(
                selected = hasScreenshot && attachScreenshot,
                onClick = if (hasScreenshot) ({ onScreenshot(!attachScreenshot) }) else onAddScreenshot,
                label = stringResource(if (hasScreenshot) Res.string.feedback_screenshot else Res.string.feedback_screenshot_add),
                icon = if (!hasScreenshot) {
                    "add_photo_alternate"
                } else if (attachScreenshot) {
                    "check"
                } else {
                    "image"
                },
                markable = hasScreenshot,
                onMarkUp = onMarkUp,
            )
        }
    }
}

private val OverlapSize = SizeTransform { _, _ -> Motion.panel(IntSize.VisibilityThreshold) }

@Composable
private fun <T> Overlap(target: T, content: @Composable (T) -> Unit) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(target, transitionSpec = { (fadeIn(effects) togetherWith fadeOut(fastEffects)).using(OverlapSize) }) { content(it) }
}

@Composable
private fun AttachChip(selected: Boolean, onClick: () -> Unit, label: String, icon: String, markable: Boolean = false, onMarkUp: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    val colorSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(if (selected) scheme.secondaryContainer else Color.Transparent, colorSpec)
    val edge by animateColorAsState(if (selected) Color.Transparent else scheme.outlineVariant, colorSpec)
    val content by animateColorAsState(if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant, colorSpec)
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    FilterChip(
        selected,
        onClick,
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(label, transitionSpec = { swapInPlace() }) { Text(it) }
                AnimatedVisibility(
                    markable,
                    enter = fadeIn(effects) + expandHorizontally(Motion.panel(IntSize.VisibilityThreshold)),
                    exit = fadeOut(fastEffects) + shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold)),
                ) {
                    Symbol(
                        "edit",
                        Modifier.padding(start = 8.dp).clip(CircleShape).clickable(onClick = onMarkUp),
                        size = ChipIconSize,
                        contentDescription = stringResource(Res.string.feedback_screenshot_mark),
                    )
                }
            }
        },
        leadingIcon = { Overlap(icon) { Symbol(it, size = ChipIconSize) } },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = container,
            selectedContainerColor = container,
            labelColor = content,
            selectedLabelColor = content,
            iconColor = content,
            selectedLeadingIconColor = content,
        ),
        border = BorderStroke(1.dp, edge),
    )
}

private fun KeyEvent.isPaste(): Boolean = type == KeyEventType.KeyDown && key == Key.V && (isCtrlPressed || isMetaPressed)

@Composable
private fun contextLine(platform: Platform, version: String?, accountId: String?): String = listOfNotNull(
    platform.osName,
    version?.let { stringResource(Res.string.feedback_version, it) },
    accountId?.let { stringResource(Res.string.feedback_account, it.take(SHOWN_ACCOUNT_CHARS)) },
).joinToString(", ")

@Composable
private fun ShareMenu(onShare: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    val more = stringResource(Res.string.action_more)
    Tooltip(more) {
        IconButton(onClick = { open = true }, shapes = IconButtonDefaults.shapes()) { Symbol("more_vert", contentDescription = more) }
    }
    val acted = LocalPageBack.current.userActed
    val dismiss = {
        acted()
        open = false
    }
    DropdownMenu(open, onDismissRequest = dismiss, modifier = Modifier.reportsUserActed()) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.feedback_share)) },
            leadingIcon = { Symbol("share") },
            onClick = {
                open = false
                onShare()
            },
        )
    }
}

@Composable
private fun CrashNote() = Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp)) {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Symbol("error", tint = MaterialTheme.colorScheme.onErrorContainer)
        Text(stringResource(Res.string.feedback_crash), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
private fun ScreenshotItem(
    position: GroupPosition,
    screenshot: ImageBitmap,
    attached: Boolean,
    desktop: Boolean,
    onMarkUp: () -> Unit,
    onAttach: (Boolean) -> Unit,
) = PressSurface(
    onClick = { onAttach(!attached) },
    shape = position.shape,
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
) {
    Row(
        Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(8.dp)
        Box(Modifier.clickable(interactionSource = null, indication = null, onClick = onMarkUp)) {
            Image(
                screenshot,
                contentDescription = null,
                modifier = Modifier.sizeIn(
                    maxWidth = ThumbMaxSize.first,
                    maxHeight = ThumbMaxSize.second,
                ).aspectRatio(screenshot.width.toFloat() / screenshot.height).clip(shape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).fadedAlpha(if (attached) 1f else DETACHED_ALPHA),
                contentScale = ContentScale.Crop,
            )
            Surface(Modifier.align(Alignment.BottomEnd).padding(2.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                Symbol("edit", Modifier.padding(3.dp), size = 14.dp, tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(Res.string.feedback_screenshot), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (desktop) Res.string.feedback_screenshot_hint_desktop else Res.string.feedback_screenshot_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsSwitch(attached, onAttach)
    }
}

private fun Modifier.narrowedTo(width: Dp, progress: () -> Float): Modifier = layout { measurable, constraints ->
    val narrowed = lerp(constraints.maxWidth.toFloat(), width.toPx(), progress()).roundToInt()
    val placeable = measurable.measure(constraints.copy(minWidth = narrowed, maxWidth = narrowed))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun LogPreview(platform: Platform, onDismiss: () -> Unit) {
    val log by produceState<String?>(null, platform) { value = lastLines(platform.logSharing?.logs().orEmpty(), PREVIEW_LINES) }
    FresenceDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.feedback_log)) },
        text = {
            Box(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE))) {
                log?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily)) }
                    ?: LoadingIndicator(Modifier.size(28.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRequester(rememberFocusOnShow()), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(CardRes.string.action_close))
            }
        },
    )
}

// The Send button's LoadingIndicator draws a path that needs a GPU pipeline of its own; compiled on the first send it
// froze the form's leave for 40-80 ms on the Pixel 6 Pro, so it is drawn once here at an invisible alpha, outside the layout.
@Composable
private fun LoadingIndicatorWarmup() {
    var warming by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        withFrameNanos {}
        warming = false
    }
    if (warming) {
        LoadingIndicator(
            Modifier.layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(WarmIndicatorSize.roundToPx(), WarmIndicatorSize.roundToPx()))
                layout(0, 0) { placeable.place(0, 0) }
            }.graphicsLayer { alpha = WARM_ALPHA },
        )
    }
}
