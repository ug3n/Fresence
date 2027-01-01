@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.desktop.flyout

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.Art
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.clipFirstFrame
import app.fresence.desktop.Intake
import app.fresence.desktop.IntakeWay
import app.fresence.desktop.MediaIntake
import app.fresence.desktop.clipboardContents
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clock_until
import app.fresence.ui.resources.flyout_clip_in_window
import app.fresence.ui.resources.flyout_drop_short
import app.fresence.ui.resources.flyout_open_window
import app.fresence.ui.resources.flyout_paste
import app.fresence.ui.resources.incognito_active_until
import app.fresence.ui.resources.incognito_open
import app.fresence.ui.resources.incognito_show
import app.fresence.ui.resources.incognito_title
import app.fresence.ui.resources.media_add
import app.fresence.ui.resources.media_send_title
import app.fresence.ui.resources.photo_send
import app.fresence.ui.resources.photo_sent
import app.fresence.ui.resources.photo_source_file
import app.fresence.ui.resources.room_post_photo
import app.fresence.ui.resources.status_incognito
import app.fresence.ui.room.Lifetime
import app.fresence.ui.status.HiddenLine
import app.fresence.ui.status.StatusEvent
import app.fresence.uikit.Button
import app.fresence.uikit.Failure
import app.fresence.uikit.FailureText
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.failureOf
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.clockText
import app.fresence.uikit.time.localTimeText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.awt.datatransfer.Transferable

private const val PHOTO_ACTION = "photo"
private const val PICK_ACTION = "pick_photo"
private const val SENT_SHOWN_MS = 1500L
private const val VIDEO_STILL_PX = 256
private const val PASTE_SHORTCUT = "Ctrl+V"
private const val CHOICES_PER_ROW = 3
private val TileShape = RoundedCornerShape(16.dp)
private val ButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
private val PanelPadding = 12.dp
private val PanelGap = 8.dp
private val TitleHeight = 28.dp
private val ChoiceGap = 6.dp
private val CaptionHeight = 16.dp
private val TitleShape = RoundedCornerShape(8.dp)

// Every panel takes the same height, so switching between them moves no button from under the cursor.
private val PanelHeight = 190.dp
internal val FlyoutActionsHeight = PanelHeight + PanelPadding * 2 + 1.dp

sealed interface FlyoutPanel {
    data object Buttons : FlyoutPanel
    data object Hide : FlyoutPanel
    data class Photo(val notice: StringResource? = null, val downloading: Boolean = false) : FlyoutPanel
    data class Preview(val path: String, val notice: String? = null) : FlyoutPanel
    data class Video(val path: String) : FlyoutPanel
    data object Sent : FlyoutPanel
}

internal val FlyoutPanel.hasTitle get() = this is FlyoutPanel.Hide || waitsForPhoto

internal val FlyoutPanel.waitsForPhoto get() = this is FlyoutPanel.Photo || this is FlyoutPanel.Preview || this is FlyoutPanel.Video

@Stable
class FlyoutActionsState(
    private val reports: LogReports,
    private val scope: CoroutineScope,
    http: OkHttpClient,
    private val handOver: (TakenMedia) -> Unit,
    private val openWindow: () -> Unit,
) {
    var panel by mutableStateOf<FlyoutPanel>(FlyoutPanel.Buttons)
    var failure by mutableStateOf<Failure?>(null)

    fun show(panel: FlyoutPanel) {
        this.panel = panel
        failure = null
    }

    private val intake = MediaIntake(reports, "flyout", http)

    fun paste() = take(IntakeWay.PASTE, ::clipboardContents)

    fun drop(contents: Transferable) = take(IntakeWay.DROP) { contents }

    private fun take(way: IntakeWay, read: () -> Transferable?) {
        when (val read = intake.read(way, read)) {
            is Intake.Found -> show(listOf(read.media) + read.rest)
            is Intake.Linked -> prepare { listOf(intake.download(way, read) ?: TakenMedia.Rejected(way.missing)) }
            is Intake.Unconverted -> prepare { intake.converted(way, read).toList() }
            is Intake.Missing -> show(FlyoutPanel.Photo(notice = read.notice))
        }
    }

    fun openInWindow(media: List<TakenMedia>) {
        show(FlyoutPanel.Buttons)
        media.forEach(handOver)
        openWindow()
    }

    fun show(media: TakenMedia) = show(
        when (media) {
            is TakenMedia.Photo -> FlyoutPanel.Preview(media.path)
            is TakenMedia.Video -> FlyoutPanel.Video(media.path)
            is TakenMedia.Rejected -> FlyoutPanel.Photo(notice = media.notice)
        },
    )

    private fun show(media: List<TakenMedia>) = if (media.size == 1) show(media.single()) else openInWindow(media)

    private fun prepare(read: suspend () -> List<TakenMedia>) {
        val waiting = FlyoutPanel.Photo(downloading = true)
        show(waiting)
        scope.launch {
            val media = read()
            if (panel == waiting) show(media)
        }
    }
}

@Composable
internal fun FlyoutActions(
    state: FlyoutActionsState,
    flyout: FlyoutState,
    platform: Platform,
    lifetime: Lifetime,
    canPost: Boolean,
    takesDrops: Boolean,
    onPicking: (Boolean) -> Unit,
    onOpenVideo: (String) -> Unit = {},
) {
    val runner = LocalRunner.current
    val fail = { failure: Failure -> state.failure = failure }
    val status = flyout.status
    val ui by status.ui.collectAsStateWithLifecycle()
    val incognito = ui.hidden
    ui.events.firstOrNull()?.let { event ->
        LaunchedEffect(event) {
            if (event is StatusEvent.Failed) fail(failureOf(event.error))
            status.consumed(event)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    KeyedContent(
        state.panel,
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = { (fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)).using(null) },
        contentKey = { it::class },
        label = "flyout_panel",
    ) { panel ->
        Column(Modifier.fillMaxWidth().padding(PanelPadding).height(PanelHeight), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
            when (panel) {
                FlyoutPanel.Buttons -> {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (incognito != null) {
                            HiddenTile(incognito, busy = ui.working, Modifier.weight(1f), onShow = status::show)
                        } else {
                            ActionTile("visibility_off", stringResource(Res.string.incognito_open), Modifier.weight(1f)) { state.show(FlyoutPanel.Hide) }
                        }
                        ActionTile("add_photo_alternate", stringResource(Res.string.media_add), Modifier.weight(1f), enabled = canPost) {
                            state.show(FlyoutPanel.Photo())
                        }
                    }
                }
                FlyoutPanel.Hide -> {
                    PanelTitle(stringResource(Res.string.incognito_title), state.failure?.text) { state.show(FlyoutPanel.Buttons) }
                    HideChoices(Modifier.weight(1f), enabled = !ui.working) { choice ->
                        status.hide(choice, note = null)
                        state.show(FlyoutPanel.Buttons)
                    }
                }
                is FlyoutPanel.Photo -> {
                    val notice = panel.notice?.let { stringResource(it) }
                    PanelTitle(stringResource(Res.string.media_send_title), state.failure?.text ?: notice) { state.show(FlyoutPanel.Buttons) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionTile(
                            "content_paste",
                            stringResource(Res.string.flyout_paste),
                            Modifier.weight(1f),
                            caption = PASTE_SHORTCUT,
                            enabled = !panel.downloading,
                            onClick = state::paste,
                        )
                        ActionTile(
                            "folder_open",
                            stringResource(Res.string.photo_source_file),
                            Modifier.weight(1f),
                            caption = if (takesDrops) stringResource(Res.string.flyout_drop_short) else null,
                            enabled = !runner.busy(PICK_ACTION) && !panel.downloading,
                        ) {
                            onPicking(true)
                            runner.run(
                                PICK_ACTION,
                                { platform.mediaPicker?.pick() },
                                onFailure = {
                                    onPicking(false)
                                    fail(it)
                                },
                            ) { media ->
                                onPicking(false)
                                media?.let(state::show)
                            }
                        }
                    }
                }
                is FlyoutPanel.Preview -> {
                    PanelTitle(stringResource(Res.string.room_post_photo), state.failure?.text ?: panel.notice) { state.show(FlyoutPanel.Buttons) }
                    PhotoPreview(panel.path, lifetime, enabled = canPost && !runner.busy(PHOTO_ACTION), Modifier.weight(1f)) {
                        runner.run(PHOTO_ACTION, { flyout.postPhoto(panel.path) }, onFailure = fail, onResult = state::show)
                    }
                }
                is FlyoutPanel.Video -> {
                    PanelTitle(stringResource(Res.string.media_send_title), state.failure?.text) { state.show(FlyoutPanel.Buttons) }
                    VideoHandoff(panel.path, enabled = canPost, Modifier.weight(1f)) { onOpenVideo(panel.path) }
                }
                FlyoutPanel.Sent -> {
                    Text(stringResource(Res.string.photo_sent), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(4.dp))
                    LaunchedEffect(Unit) {
                        delay(SENT_SHOWN_MS)
                        state.show(FlyoutPanel.Buttons)
                    }
                }
            }
            if (!panel.hasTitle) state.failure?.let { FailureText(it) }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun VideoHandoff(path: String, enabled: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val decoder = cardAmbient().decoder
    val still by produceState<ImageBitmap?>(null, path, decoder) { value = clipFirstFrame(path, side = VIDEO_STILL_PX, decoder = decoder) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(TileShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            still?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.flyout_clip_in_window), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpen, Modifier.fillMaxWidth(), enabled = enabled) {
                Text(stringResource(Res.string.flyout_open_window), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun ActionTile(symbol: String, label: String, modifier: Modifier, caption: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier.fillMaxHeight(), enabled = enabled, shape = TileShape, contentPadding = ButtonPadding) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Symbol(symbol, size = 24.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                caption?.let { TileCaption(it) }
            }
        }
    }
}

@Composable
private fun TileCaption(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PanelTitle(title: String, notice: String?, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(TitleHeight).clip(TitleShape).clickable(onClick = onBack).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Symbol("arrow_back", size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            notice ?: title,
            style = MaterialTheme.typography.labelLarge,
            color = if (notice != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun HideChoices(modifier: Modifier, enabled: Boolean, onPick: (IncognitoChoice) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ChoiceGap)) {
        IncognitoChoice.entries.chunked(CHOICES_PER_ROW).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(ChoiceGap)) {
                row.forEach { choice -> ChoiceTile(choice, enabled, Modifier.weight(1f)) { onPick(choice) } }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun ChoiceTile(choice: IncognitoChoice, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val until = choice.until(LocalNow.current.value, LocalZone.current)
    FilledTonalButton(onClick = onClick, modifier.fillMaxHeight(), enabled = enabled, shape = TileShape, contentPadding = PaddingValues(4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(choice.label), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (until != null) {
                TileCaption(stringResource(Res.string.clock_until, localTimeText(until)))
            } else {
                Symbol("all_inclusive", Modifier.height(CaptionHeight), size = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun HiddenTile(incognito: HiddenLine, busy: Boolean, modifier: Modifier, onShow: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onShow,
        modifier.fillMaxHeight(),
        enabled = !busy,
        shape = TileShape,
        colors = ButtonDefaults.buttonColors(containerColor = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer),
        contentPadding = ButtonPadding,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Symbol("visibility", size = 24.dp)
            Text(stringResource(Res.string.incognito_show), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                incognito.until?.let { stringResource(Res.string.incognito_active_until, clockText(it)) } ?: stringResource(Res.string.status_incognito),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun PhotoPreview(path: String, lifetime: Lifetime, enabled: Boolean, modifier: Modifier, onSend: () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Art(path, "photo_camera", Modifier.weight(1f).fillMaxHeight(), shape = TileShape)
        Button(onClick = onSend, Modifier.weight(1f).fillMaxHeight(), enabled = enabled, shape = TileShape, contentPadding = ButtonPadding) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Symbol("send", size = 24.dp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(Res.string.photo_send))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Symbol("timer", size = 12.dp)
                        Text(stringResource(lifetime.label), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
