package app.fresence.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import app.fresence.AndroidPlatform
import app.fresence.R
import app.fresence.app
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.room_online
import app.fresence.ui.resources.settings_demo
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.launch
import kotlin.time.Clock
import org.jetbrains.compose.resources.stringResource as resource

private const val DEMO_ICON = "science"

@Suppress("ktlint:standard:max-line-length")
private class Choice(
    val key: Preferences.Key<String>,
    val value: String,
    val icon: String,
    val title: @Composable () -> String,
    val summary: @Composable () -> String,
)

class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, resultOf(widgetId))
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className
        val widget = when (provider) {
            FriendsWidgetReceiver::class.java.name -> FriendsWidget()
            FriendWidgetReceiver::class.java.name -> FriendWidget()
            PhotoWidgetReceiver::class.java.name -> PhotoWidget()
            else -> return finish()
        }
        val core = app.running?.core ?: return finish()
        setContent {
            val scope = rememberCoroutineScope()
            val model by core.model.collectAsState()
            val now = Clock.System.now()
            val rooms = model.widgetRooms(now)
            val real = if (widget !is FriendWidget) {
                rooms.map { room ->
                    Choice(RoomKey, room.id.key(), "group", { room.name }, { resource(Res.string.room_online, room.onlineCount, room.members.size) })
                }
            } else {
                rooms.flatMap { it.others }.distinctBy { it.account }.map { member ->
                    Choice(AccountKey, member.account.key(), "person", { memberName(member) }, { statusLine(member) })
                }
            }
            val demo = demoChoices(widget)
            FresenceTheme(AndroidPlatform(app).dynamicColors) {
                val ticker = rememberTicker()
                CompositionLocalProvider(LocalNow provides ticker, LocalMinute provides rememberMinute(ticker)) {
                    val title = if (widget !is FriendWidget) R.string.widget_setup_room else R.string.widget_setup_friend
                    SetupScreen(title, model.me != null, real, demo) { choice ->
                        scope.launch { save(widget, widgetId, choice) }
                    }
                }
            }
        }
    }

    private suspend fun save(widget: GlanceAppWidget, widgetId: Int, choice: Choice) {
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)
        updateAppWidgetState(this, glanceId) { it[choice.key] = choice.value }
        widget.update(this, glanceId)
        setResult(RESULT_OK, resultOf(widgetId))
        finish()
    }

    private fun demoChoices(widget: GlanceAppWidget): List<Choice> {
        val now = Clock.System.now()
        if (widget is FriendWidget) {
            return widgetDemos.flatMap { demo ->
                demo.model(now).widgetRooms(now).first().others.map { member ->
                    Choice(AccountKey, demo.friendChoice(member.account.key()), DEMO_ICON, { memberName(member) }, { statusLine(member) })
                }
            }
        }
        return widgetDemos.map { demo ->
            val room = demo.model(now).widgetRooms(now).first()
            Choice(RoomKey, demo.choice, DEMO_ICON, { resource(demo.title) }, { resource(Res.string.room_online, room.onlineCount, room.members.size) })
        }
    }

    private fun resultOf(widgetId: Int) = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen(title: Int, ready: Boolean, real: List<Choice>, demo: List<Choice>, onPick: (Choice) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(title)) }) }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            if (ready && real.isEmpty()) {
                Text(
                    stringResource(R.string.widget_join),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            if (real.isNotEmpty()) ChoiceGroup(null, real, onPick)
            if (demo.isNotEmpty()) ChoiceGroup(resource(Res.string.settings_demo), demo, onPick)
        }
    }
}

@Composable
private fun ChoiceGroup(title: String?, choices: List<Choice>, onPick: (Choice) -> Unit) {
    SettingsGroup(title) {
        choices.forEachIndexed { i, choice ->
            SettingsItem(
                groupPosition(i, choices.size),
                choice.icon,
                IconTone.SECONDARY,
                choice.title(),
                choice.summary(),
                onClick = { onPick(choice) },
            )
        }
    }
}
