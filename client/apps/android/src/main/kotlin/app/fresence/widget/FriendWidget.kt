package app.fresence.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.layout.fillMaxSize
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import app.fresence.R
import app.fresence.model.AppModel
import app.fresence.ui.platform.HomeWidget
import app.fresence.uikit.time.shortDuration
import kotlin.time.Clock
import kotlin.time.Instant

val AccountKey = stringPreferencesKey("account")

private val WideMinWidth = 260.dp

class FriendWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition
    override val previewSizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 110.dp), DpSize(WideMinWidth, 110.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val goneHint = context.getString(R.string.widget_friend_gone)
        provideFeedContent(context, HomeWidget.FRIEND, { friendView(accountOf(it), Clock.System.now()) }) { view, joinHint ->
            FriendContent(view, joinHint, goneHint)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val goneHint = context.getString(R.string.widget_friend_gone)
        provideFeedPreview(context, { friendView(friendWithPicture(), Clock.System.now()) }) { view, joinHint ->
            FriendContent(view, joinHint, goneHint)
        }
    }
}

@Composable
private fun FriendContent(view: FriendView, joinHint: String, goneHint: String) {
    when (view) {
        FriendView.Joining -> WidgetSurface { Hint(joinHint) }
        FriendView.Gone -> WidgetSurface { Hint(goneHint) }
        is FriendView.Shown -> WidgetSurface(padding = 0.dp) { Dimmed(view.member) { FriendHero(view.member) } }
    }
}

private fun AppModel.friendWithPicture(): String? =
    roomView(null, Clock.System.now())?.others?.let { others -> (others.firstOrNull { it.post != null } ?: others.firstOrNull())?.account?.key() }

@Composable
private fun FriendHero(member: WidgetMember) {
    val size = LocalSize.current
    Hero(member, size, size.width >= WideMinWidth, GlanceModifier.fillMaxSize())
}

internal sealed interface FriendView {
    data object Joining : FriendView
    data object Gone : FriendView
    data class Shown(val member: WidgetMember) : FriendView
}

internal fun AppModel.friendView(accountKey: String?, now: Instant): FriendView {
    if (me == null) return FriendView.Joining
    val member = widgetRooms(now).firstNotNullOfOrNull { room -> room.members.find { it.account.key() == accountKey } }
    return if (member == null) FriendView.Gone else FriendView.Shown(member)
}

internal fun AppModel.friendTime(accountKey: String?, now: Instant): List<Any?> {
    val member = (friendView(accountKey, now) as? FriendView.Shown)?.member ?: return emptyList()
    return member.statusTime(now) + listOf(heroElapsed(member, now)?.let(::shortDuration), heroBackdrop(member, now))
}

class FriendWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FriendWidget()
}
