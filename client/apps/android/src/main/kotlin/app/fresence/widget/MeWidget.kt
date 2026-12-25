package app.fresence.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import app.fresence.ACTION_RECORD_CLIP
import app.fresence.ACTION_TAKE_PHOTO
import app.fresence.FresenceActivity
import app.fresence.PhotoShareActivity
import app.fresence.R
import app.fresence.card.resources.lifetime_kind_clip
import app.fresence.card.resources.lifetime_kind_photo
import app.fresence.model.AppModel
import app.fresence.service.toggleIncognito
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_me
import app.fresence.uikit.now
import app.fresence.uikit.time.leftText
import app.fresence.uikit.time.shortDurationText
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes

private val ToggleOnlyWidth = 110.dp
private val SquaresOnlyWidth = 200.dp
private val ActionSize = 40.dp
private val ActionTarget = 48.dp
private val SquareRadius = 16.dp
private val SquareGap = 8.dp

internal data class HiddenMode(val until: Instant?)

internal data class MeView(val me: WidgetMember, val seeing: Int, val others: Int, val incognito: HiddenMode?)

internal fun AppModel.meView(now: Instant): MeView? {
    val own = me ?: return null
    val rooms = widgetRooms(now)
    val member = rooms.firstNotNullOfOrNull { room -> room.members.find { it.isMe } } ?: return null
    val others = rooms.flatMap { it.others }.distinctBy { it.account }
    val hidden = own.incognito?.let { HiddenMode(it.until?.let { until -> Instant.fromEpochSeconds(until.getEpochSecond(), until.getNano()) }) }
    return MeView(member, others.count { it.presence == WidgetPresence.Online || it.presence is WidgetPresence.Hidden }, others.size, hidden)
}

internal fun MeView.timeLeft(now: Instant): Long? = incognito?.until?.let { (it - now).coerceAtLeast(Duration.ZERO).inWholeMinutes }

class MeWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode = SizeMode.Responsive(setOf(DpSize(56.dp, 56.dp), DpSize(ToggleOnlyWidth, 56.dp), DpSize(SquaresOnlyWidth, 56.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideFeedContent(context, HomeWidget.ME, { meView(Clock.System.now()) }) { view, joinHint -> Content(view, joinHint) }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideFeedPreview(context, { meView(Clock.System.now()) }) { view, joinHint -> Content(view, joinHint) }
    }

    @Composable
    private fun Content(view: MeView?, joinHint: String) {
        val width = LocalSize.current.width
        when {
            view == null -> WidgetSurface { Hint(joinHint) }
            width < ToggleOnlyWidth -> IncognitoToggle(view.incognito)
            width < SquaresOnlyWidth -> WidgetSurface { CaptureSquares() }
            else -> WidgetSurface { MeRow(view) }
        }
    }

    @Composable
    private fun MeRow(view: MeView) {
        val palette = LocalPalette.current
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Avatar(view.me, activity = true)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(stringResource(Res.string.member_me), style = TextStyle(color = palette.card.content, fontSize = 16.sp), maxLines = 1)
                Text(audienceLine(view), style = TextStyle(color = palette.card.muted, fontSize = 12.sp), maxLines = 1)
            }
            RoundAction("photo_camera", takePhoto())
            RoundAction("videocam", recordClip())
            val hidden = view.incognito != null
            RoundAction(if (hidden) "visibility_off" else "visibility", actionRunCallback<ToggleIncognitoAction>(), on = hidden)
        }
    }

    @Composable
    private fun audienceLine(view: MeView): String {
        val context = LocalContext.current
        val incognito = view.incognito
        return when {
            incognito == null && view.others == 0 -> context.getString(R.string.tile_incognito_visible)
            incognito == null -> context.getString(R.string.widget_me_seen, view.seeing, view.others)
            else -> incognito.until?.let { context.getString(R.string.widget_me_hidden_left, leftText(remaining(it))) }
                ?: context.getString(R.string.tile_incognito_hidden)
        }
    }

    @Composable
    private fun RoundAction(glyph: String, action: Action, on: Boolean = false) {
        val palette = LocalPalette.current
        val fill = palette.of { if (on) it.primary else it.secondaryContainer }
        val tint = palette.of { if (on) it.onPrimary else it.onSecondaryContainer }
        Box(GlanceModifier.size(ActionTarget).cornerRadius(ActionTarget / 2).clickable(action), contentAlignment = Alignment.Center) {
            Box(GlanceModifier.size(ActionSize).cornerRadius(ActionSize / 2).background(fill), contentAlignment = Alignment.Center) {
                SymbolImage(glyph, ActionSize / 2, tint)
            }
        }
    }

    @Composable
    private fun CaptureSquares() {
        Row(GlanceModifier.fillMaxSize()) {
            CaptureSquare("photo_camera", stringResource(CardRes.string.lifetime_kind_photo), takePhoto())
            Spacer(GlanceModifier.width(SquareGap))
            CaptureSquare("videocam", stringResource(CardRes.string.lifetime_kind_clip), recordClip())
        }
    }

    @Composable
    private fun RowScope.CaptureSquare(glyph: String, label: String, action: Action) {
        val palette = LocalPalette.current
        val tint = palette.of { it.onSecondaryContainer }
        Column(
            GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(SquareRadius).background(palette.of { it.secondaryContainer }).clickable(action),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SymbolImage(glyph, 26.dp, tint)
            Text(label, style = TextStyle(color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }

    @Composable
    @Suppress("ktlint:standard:max-line-length")
    private fun IncognitoToggle(incognito: HiddenMode?) {
        val palette = LocalPalette.current
        val hidden = incognito != null
        val tint = palette.of { if (hidden) it.onTertiaryContainer else it.onSurface }
        WidgetSurface(
            padding = 0.dp,
            fill = palette.of { if (hidden) it.tertiaryContainer else it.surfaceContainerLow },
            onClick = actionRunCallback<ToggleIncognitoAction>(),
        ) {
            Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
                SymbolImage(if (hidden) "visibility_off" else "visibility", 30.dp, tint)
                incognito?.until?.let { until ->
                    Text(
                        shortDurationText(remaining(until)),
                        style = TextStyle(color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun remaining(until: Instant): Duration = (until - now()).coerceAtLeast(Duration.ZERO)

    @Composable
    private fun takePhoto(): Action = actionStartActivity(Intent(ACTION_TAKE_PHOTO).setClass(LocalContext.current, PhotoShareActivity::class.java))

    @Composable
    private fun recordClip(): Action = actionStartActivity(Intent(ACTION_RECORD_CLIP).setClass(LocalContext.current, FresenceActivity::class.java))
}

class ToggleIncognitoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) = context.toggleIncognito()
}

class MeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MeWidget()
}
