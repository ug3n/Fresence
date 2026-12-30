package app.fresence.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.model.GoneReason
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsItem
import app.fresence.ui.feedback.FeedbackSheet
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.platform.KeyringNotice
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.app_name
import app.fresence.ui.resources.keyring_locked_body
import app.fresence.ui.resources.keyring_locked_title
import app.fresence.ui.resources.keyring_lost_body
import app.fresence.ui.resources.keyring_lost_link
import app.fresence.ui.resources.keyring_lost_link_body
import app.fresence.ui.resources.keyring_lost_link_line
import app.fresence.ui.resources.keyring_lost_link_title
import app.fresence.ui.resources.keyring_lost_new
import app.fresence.ui.resources.keyring_lost_new_body
import app.fresence.ui.resources.keyring_lost_new_confirm
import app.fresence.ui.resources.keyring_lost_new_line
import app.fresence.ui.resources.keyring_lost_new_title
import app.fresence.ui.resources.keyring_lost_title
import app.fresence.ui.resources.keyring_prompt_body
import app.fresence.ui.resources.keyring_prompt_title
import app.fresence.ui.resources.keyring_unlock
import app.fresence.ui.resources.keyring_waiting_body
import app.fresence.ui.resources.keyring_waiting_title
import app.fresence.ui.resources.newer_data_body
import app.fresence.ui.resources.newer_data_open
import app.fresence.ui.resources.newer_data_version
import app.fresence.ui.resources.shell_account_deleted
import app.fresence.ui.resources.shell_account_deleted_computer_body
import app.fresence.ui.resources.shell_account_deleted_phone_body
import app.fresence.ui.resources.shell_continue
import app.fresence.ui.resources.shell_signed_out_computer
import app.fresence.ui.resources.shell_signed_out_computer_body
import app.fresence.ui.resources.shell_signed_out_phone
import app.fresence.ui.resources.shell_signed_out_phone_body
import app.fresence.ui.resources.shell_start_over
import app.fresence.ui.resources.shell_update_body
import app.fresence.ui.resources.shell_update_failed
import app.fresence.ui.resources.shell_update_store
import app.fresence.ui.resources.shell_update_title
import app.fresence.ui.resources.start_failed_body
import app.fresence.ui.resources.start_failed_report
import app.fresence.ui.resources.start_failed_report_line
import app.fresence.ui.resources.start_failed_retry
import app.fresence.ui.resources.start_failed_retry_line
import app.fresence.ui.resources.start_failed_title
import app.fresence.ui.resources.update_now
import app.fresence.ui.settings.ReadyUpdate
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val PageWidth = 400.dp
private val WideFrom = 600.dp
private val MarkSize = 128.dp
private val OpeningMarkSize = 160.dp
private const val MARK_STROKE = 0.057f
private const val MARK_SYMBOL = 0.22f
private val PhoneTop = 40.dp
private val ButtonHeight = 56.dp
private val StatusHeight = 40.dp
private const val DOUBLE_CLICK_GUARD_MS = 700
private const val RELEASES_URL = "https://github.com/ug3n/Fresence/releases/latest"

// Stands in where no core is built, so it provides for itself what Shell would.
@Composable
private fun StartSurface(dynamicColors: DynamicColors?, actions: CoroutineScope, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FresenceTheme(dynamicColors) {
        CompositionLocalProvider(LocalRunner provides rememberRunner(actions)) {
            Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
        }
    }
}

// Every screen that stands in for the app: the mark and the text, then the actions, at the bottom edge of a phone and
// right under the text in a window. The mark turns while the app works on it by itself.
@Composable
private fun StartPage(
    symbol: String?,
    title: String,
    body: String?,
    working: Boolean = false,
    detail: String? = null,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)) {
        val wide = maxWidth >= WideFrom
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(24.dp),
            if (wide) Arrangement.Center else Arrangement.SpaceBetween,
            Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.padding(top = if (wide) 0.dp else PhoneTop).widthIn(max = PageWidth).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Mark(symbol, working)
                Text(title, Modifier.padding(top = 32.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                body?.let {
                    Text(
                        it,
                        Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                detail?.let {
                    Text(
                        it,
                        Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Column(Modifier.widthIn(max = PageWidth).fillMaxWidth(), content = actions)
        }
    }
}

@Composable
private fun OpeningPage() {
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Mark(symbol = null, working = true, size = OpeningMarkSize)
        Text(stringResource(Res.string.app_name), Modifier.padding(top = 32.dp), style = MaterialTheme.typography.titleLarge)
    }
}

private class MarkLayer(val polygon: RoundedPolygon, val scale: Float, val alpha: Float, val turn: Float, val filled: Boolean = false)

// The rings of the app icon. Each turn is a whole number of the layer's lobes, so the loop closes without a jump.
private val MarkLayers = listOf(
    MarkLayer(MaterialShapes.Cookie12Sided, scale = 1f, alpha = 0.3f, turn = 60f),
    MarkLayer(MaterialShapes.Cookie9Sided, scale = 0.67f, alpha = 0.6f, turn = -80f),
    MarkLayer(MaterialShapes.Cookie6Sided, scale = 0.38f, alpha = 1f, turn = 120f, filled = true),
)

@Composable
private fun Mark(symbol: String?, working: Boolean, size: Dp = MarkSize) {
    val colors = MaterialTheme.colorScheme
    val loop = if (working) {
        rememberInfiniteTransition(label = "mark").animateFloat(0f, 1f, infiniteRepeatable(Motion.markTurn), label = "mark_turn")
    } else {
        null
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        MarkLayers.forEach { layer ->
            val shape = layer.polygon.toShape()
            val ink = colors.primary.copy(alpha = layer.alpha)
            val turned = Modifier.size(size * layer.scale).graphicsLayer { rotationZ = (loop?.value ?: 0f) * layer.turn }
            Box(if (layer.filled) turned.background(ink, shape) else turned.border(size * MARK_STROKE, ink, shape))
        }
        symbol?.let { Symbol(it, size = size * MARK_SYMBOL, tint = colors.onPrimary) }
    }
}

// The gap above the button. A note or a progress bar comes into it, so the button stays where it is.
@Composable
private fun StatusSlot(content: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().heightIn(min = StatusHeight), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun MainAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, symbol: String? = null, enabled: Boolean = true) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = ButtonHeight), enabled = enabled, shapes = ButtonDefaults.shapes()) {
        if (symbol != null) {
            Symbol(symbol, size = 20.dp)
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        }
        Text(text)
    }
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        textAlign = TextAlign.Center,
    )
}

private enum class KeyringFace { HIDDEN, OPENING, PROMPTING, LOCKED, UNAVAILABLE, LOST, FAILED }

@Composable
fun KeyringWaitScreen(
    waiting: Boolean,
    notice: KeyringNotice?,
    dynamicColors: DynamicColors?,
    actions: CoroutineScope,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
    failure: @Composable () -> Unit = {},
) {
    val face = if (failed) {
        KeyringFace.FAILED
    } else if (!waiting) {
        KeyringFace.HIDDEN
    } else {
        when (notice) {
            is KeyringNotice.Locked -> if (notice.prompting) KeyringFace.PROMPTING else KeyringFace.LOCKED
            is KeyringNotice.KeyLost -> KeyringFace.LOST
            KeyringNotice.Unavailable -> KeyringFace.UNAVAILABLE
            null -> KeyringFace.OPENING
        }
    }
    AnimatedContent(face, modifier.fillMaxSize(), transitionSpec = { swapInPlace() }, label = "keyring_wait") { shown ->
        if (shown == KeyringFace.HIDDEN) {
            Box(Modifier.fillMaxSize())
        } else if (shown == KeyringFace.FAILED) {
            failure()
        } else {
            StartSurface(dynamicColors, actions) {
                when (shown) {
                    KeyringFace.PROMPTING -> StartPage("lock", stringResource(Res.string.keyring_prompt_title), stringResource(Res.string.keyring_prompt_body))
                    KeyringFace.LOCKED -> StartPage("lock", stringResource(Res.string.keyring_locked_title), stringResource(Res.string.keyring_locked_body)) {
                        StatusSlot()
                        MainAction(stringResource(Res.string.keyring_unlock), { (notice as? KeyringNotice.Locked)?.unlock?.invoke() })
                    }
                    KeyringFace.LOST -> KeyLost { link -> (notice as? KeyringNotice.KeyLost)?.startOver?.invoke(link) }
                    KeyringFace.UNAVAILABLE -> StartPage(
                        symbol = null,
                        title = stringResource(Res.string.keyring_waiting_title),
                        body = stringResource(Res.string.keyring_waiting_body),
                        working = true,
                    )
                    else -> OpeningPage()
                }
            }
        }
    }
}

private enum class KeyLostStep { CHOICE, LINK, NEW }

@Composable
private fun KeyLost(onStartOver: (link: Boolean) -> Unit) {
    var step by remember { mutableStateOf(KeyLostStep.CHOICE) }
    val back = { step = KeyLostStep.CHOICE }
    BackHandler(step != KeyLostStep.CHOICE, back)
    AnimatedContent(step, Modifier.fillMaxSize(), transitionSpec = { swapInPlace() }, label = "key_lost") { shown ->
        when (shown) {
            KeyLostStep.CHOICE -> KeyLostChoice { step = it }
            KeyLostStep.LINK -> StartPage("devices", stringResource(Res.string.keyring_lost_link_title), stringResource(Res.string.keyring_lost_link_body)) {
                StepActions(back, stringResource(Res.string.shell_continue), { onStartOver(true) })
            }
            KeyLostStep.NEW -> StartPage("person_off", stringResource(Res.string.keyring_lost_new_title), stringResource(Res.string.keyring_lost_new_body)) {
                StepActions(back, stringResource(Res.string.keyring_lost_new_confirm), { onStartOver(false) }, destructive = true)
            }
        }
    }
}

@Composable
private fun KeyLostChoice(onChoose: (KeyLostStep) -> Unit) {
    StartPage("devices", stringResource(Res.string.keyring_lost_title), stringResource(Res.string.keyring_lost_body)) {
        Column(Modifier.padding(top = StatusHeight), Arrangement.spacedBy(2.dp)) {
            SettingsItem(
                GroupPosition.FIRST,
                "devices",
                IconTone.SECONDARY,
                stringResource(Res.string.keyring_lost_link),
                stringResource(Res.string.keyring_lost_link_line),
                onClick = { onChoose(KeyLostStep.LINK) },
                navigates = true,
            )
            SettingsItem(
                GroupPosition.LAST,
                "person_add",
                IconTone.SECONDARY,
                stringResource(Res.string.keyring_lost_new),
                stringResource(Res.string.keyring_lost_new_line),
                onClick = { onChoose(KeyLostStep.NEW) },
                navigates = true,
            )
        }
    }
}

// The step replaces the row that was clicked, so the second click of a double click lands on its buttons.
@Composable
private fun StepActions(onBack: () -> Unit, forward: String, onForward: () -> Unit, destructive: Boolean = false) {
    val guard = remember { Animatable(0f) }
    LaunchedEffect(Unit) { guard.animateTo(1f, Motion.constantPace(DOUBLE_CLICK_GUARD_MS)) }
    val back = stringResource(KitRes.string.action_back)
    val go = { if (guard.value == 1f) onForward() }
    Column {
        StatusSlot()
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            val half = Modifier.weight(1f)
            if (destructive) {
                MainAction(back, onBack, half)
                SecondAction(forward, go, half, MaterialTheme.colorScheme.error)
            } else {
                SecondAction(back, onBack, half)
                MainAction(forward, go, half)
            }
        }
    }
}

@Composable
private fun SecondAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, ink: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    val colors = ButtonDefaults.filledTonalButtonColors(contentColor = ink)
    FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = ButtonHeight), shapes = ButtonDefaults.shapes(), colors = colors) { Text(text) }
}

@Composable
fun StartFailedScreen(platform: Platform, version: String, onRetry: () -> Unit, actions: CoroutineScope, modifier: Modifier = Modifier) {
    StartSurface(platform.dynamicColors, actions, modifier) {
        val reportable = platform.feedback != null || platform.logSharing != null
        var reporting by remember { mutableStateOf(false) }
        StartPage("error", stringResource(Res.string.start_failed_title), stringResource(Res.string.start_failed_body)) {
            Column(Modifier.padding(top = StatusHeight), Arrangement.spacedBy(2.dp)) {
                SettingsItem(
                    if (reportable) GroupPosition.FIRST else GroupPosition.SINGLE,
                    "refresh",
                    IconTone.PRIMARY,
                    stringResource(Res.string.start_failed_retry),
                    stringResource(Res.string.start_failed_retry_line),
                    onClick = onRetry,
                )
                if (reportable) {
                    SettingsItem(
                        GroupPosition.LAST,
                        "bug_report",
                        IconTone.SECONDARY,
                        stringResource(Res.string.start_failed_report),
                        stringResource(Res.string.start_failed_report_line),
                        onClick = { reporting = true },
                        navigates = true,
                    )
                }
            }
        }
        if (reporting) FailureReport(platform, version) { reporting = false }
    }
}

// No core is built here, so the report goes without an account and there is no page of sent reports to open.
@Composable
private fun FailureReport(platform: Platform, version: String, onDismiss: () -> Unit) {
    val state = remember { FeedbackState(null, platform.sentReports, version) }
    DisposableEffect(state) { onDispose { state.close() } }
    CompositionLocalProvider(LocalNow provides rememberTicker()) {
        FeedbackSheet(state, platform, remember { FeedbackRequest() }, onReports = null, onDismiss = onDismiss)
    }
}

@Composable
fun NewerDataScreen(version: String, dynamicColors: DynamicColors?, actions: CoroutineScope, modifier: Modifier = Modifier) {
    StartSurface(dynamicColors, actions, modifier) {
        val uri = LocalUriHandler.current
        StartPage(
            "system_update_alt",
            stringResource(Res.string.shell_update_title),
            stringResource(Res.string.newer_data_body),
            detail = stringResource(Res.string.newer_data_version, version),
        ) {
            StatusSlot()
            MainAction(stringResource(Res.string.newer_data_open), { uri.openUri(RELEASES_URL) }, symbol = "open_in_new")
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun UpdateRequiredScreen(stage: AppStage.UpdateRequired, onUpdate: () -> Unit, downloaded: ReadyUpdate? = null) {
    StartPage(
        "system_update",
        stringResource(Res.string.shell_update_title),
        stringResource(Res.string.shell_update_body),
    ) {
        KeyedContent(
            downloaded ?: stage.update,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = { swapInPlace() },
            contentAlignment = Alignment.BottomCenter,
            label = "update_action",
            contentKey = { it::class },
        ) { shown ->
            Column(Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold))) {
                when (shown) {
                    is ReadyUpdate -> RestartAction(shown)
                    is UpdateAction -> DownloadAction(shown, onUpdate)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.RestartAction(update: ReadyUpdate) {
    StatusSlot {
        Note(update.summary, if (update.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    MainAction(update.action, update.onClick, symbol = "restart_alt".takeUnless { update.blocked })
}

@Composable
private fun ColumnScope.DownloadAction(update: UpdateAction, onUpdate: () -> Unit) {
    StatusSlot {
        when (update) {
            is UpdateAction.Running -> UpdateProgress(update)
            UpdateAction.Failed -> Note(stringResource(Res.string.shell_update_failed), MaterialTheme.colorScheme.error)
            UpdateAction.Unavailable -> Note(stringResource(Res.string.shell_update_store))
            UpdateAction.Ready -> Unit
        }
    }
    if (update != UpdateAction.Unavailable) {
        MainAction(stringResource(Res.string.update_now), onUpdate, symbol = "download", enabled = update !is UpdateAction.Running)
    }
}

@Composable
private fun UpdateProgress(update: UpdateAction.Running) {
    val download = update.download
    val total = download?.total
    if (download != null && total != null && total > 0) {
        LinearProgressIndicator(progress = { download.received.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun SignedOutScreen(computer: Boolean, why: GoneReason, onStartOver: () -> Unit) {
    val deletedHere = why == GoneReason.AccountDeletedHere
    val title = when {
        deletedHere -> Res.string.shell_account_deleted
        computer -> Res.string.shell_signed_out_computer
        else -> Res.string.shell_signed_out_phone
    }
    val body = when {
        deletedHere && computer -> Res.string.shell_account_deleted_computer_body
        deletedHere -> Res.string.shell_account_deleted_phone_body
        computer -> Res.string.shell_signed_out_computer_body
        else -> Res.string.shell_signed_out_phone_body
    }
    StartPage(
        if (computer) "desktop_access_disabled" else "phonelink_erase",
        stringResource(title),
        stringResource(body),
    ) {
        StatusSlot()
        MainAction(stringResource(Res.string.shell_start_over), onStartOver)
    }
}
