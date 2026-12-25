package app.fresence.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import app.fresence.model.AppModel
import app.fresence.ui.platform.HomeWidget
import app.fresence.uikit.time.ago
import kotlin.time.Clock
import kotlin.time.Instant

val RoomKey = stringPreferencesKey("room")

class FriendsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition
    override val previewSizeMode = SizeMode.Responsive(setOf(DpSize(250.dp, 56.dp), DpSize(250.dp, 120.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideFeedContent(context, HomeWidget.FRIENDS, { friendsView(it, Clock.System.now()) }) { view, joinHint ->
            WidgetSurface { Content(view, joinHint) }
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideFeedPreview(context, { friendsView(null, Clock.System.now()) }) { view, joinHint ->
            WidgetSurface { Content(view, joinHint) }
        }
    }

    @Composable
    private fun Content(view: FriendsView, joinHint: String) {
        val room = view.room
        if (room == null) {
            Hint(joinHint)
            return
        }
        val size = LocalSize.current
        WhoIsOnline(room.others, size.width - SurfacePadding * 2, size.height, view.offline)
    }
}

class FriendsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FriendsWidget()
}

internal data class FriendsView(val room: WidgetRoom?, val offline: Boolean)

internal fun AppModel.friendsView(roomKey: String?, now: Instant): FriendsView = FriendsView(roomView(roomKey, now), isOffline())

internal fun WidgetMember.statusTime(now: Instant): List<Any?> = listOf((presence as? WidgetPresence.Offline)?.seenAt?.let { ago(it, now) })

internal fun AppModel.friendsTime(roomKey: String?, now: Instant): List<List<Any?>>? = roomView(roomKey, now)?.others?.map { it.statusTime(now) }
