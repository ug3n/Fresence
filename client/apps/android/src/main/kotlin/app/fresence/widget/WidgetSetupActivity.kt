package app.fresence.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import app.fresence.AndroidPlatform
import app.fresence.R
import app.fresence.app
import app.fresence.model.AppModel
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.room_online
import app.fresence.ui.resources.settings_demo
import app.fresence.ui.resources.widgets_no_tiles
import app.fresence.ui.settings.HomeTile
import app.fresence.ui.settings.HomeTileChoice
import app.fresence.ui.settings.homeTiles
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.theme.FresenceTheme
import fresence.content.v1.TileArt
import kotlinx.coroutines.flow.StateFlow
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
            TileWidgetReceiver::class.java.name -> TileWidget()
            else -> return finish()
        }
        val core = app.running?.core ?: return finish()
        if (widget is TileWidget) return setContent { TileSetup(core.model, core.customTiles.canvases, widget, widgetId) }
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
            val saved by produceState<Preferences?>(null) { value = savedState(widgetId) }
            val looks = if (widget is FriendsWidget) lookChoices else emptyList()
            FresenceTheme(AndroidPlatform(app).dynamicColors) {
                val ticker = rememberTicker()
                CompositionLocalProvider(LocalNow provides ticker, LocalMinute provides rememberMinute(ticker)) {
                    val title = if (widget !is FriendWidget) R.string.widget_setup_room else R.string.widget_setup_friend
                    var look by remember(saved) { mutableStateOf(friendsLook(saved?.get(LookKey))) }
                    val pickLook = { choice: Choice ->
                        look = friendsLook(choice.value)
                        scope.launch { save(widget, widgetId, choice.key, choice.value, done = saved?.get(RoomKey) != null) }
                        Unit
                    }
                    SetupScreen(title, model.me != null, looks, look, pickLook, real, demo) { choice ->
                        scope.launch { save(widget, widgetId, choice.key, choice.value) }
                    }
                }
            }
        }
    }

    @Composable
    private fun TileSetup(source: StateFlow<AppModel>, drawn: StateFlow<Map<CanvasSlot, TileArt>>, widget: TileWidget, widgetId: Int) {
        val scope = rememberCoroutineScope()
        val model by source.collectAsState()
        val canvases by drawn.collectAsState()
        val real = remember(model, canvases) { model.homeTiles(Clock.System.now(), canvases).map { it.key to it } }
        val demo = remember {
            val now = Clock.System.now()
            widgetDemos.flatMap { demo -> demo.model(now).homeTiles(now).map { demo.friendChoice(it.key) to it } }
        }
        val saved by produceState<Preferences?>(null) { value = savedState(widgetId) }
        FresenceTheme(AndroidPlatform(app).dynamicColors) {
            TileSetupScreen(model.me != null, real, demo, saved?.get(TileKey)) { key ->
                scope.launch { save(widget, widgetId, TileKey, key) }
            }
        }
    }

    private suspend fun savedState(widgetId: Int): Preferences =
        getAppWidgetState(this, PreferencesGlanceStateDefinition, GlanceAppWidgetManager(this).getGlanceIdBy(widgetId))

    private suspend fun save(widget: GlanceAppWidget, widgetId: Int, key: Preferences.Key<String>, value: String, done: Boolean = true) {
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)
        updateAppWidgetState(this, glanceId) { it[key] = value }
        widget.update(this, glanceId)
        if (!done) return
        setResult(RESULT_OK, resultOf(widgetId))
        finish()
    }

    private val lookChoices = FriendsLook.entries.map { look ->
        when (look) {
            FriendsLook.COLOR ->
                Choice(LookKey, look.name, "palette", { stringResource(R.string.widget_look_color) }, { stringResource(R.string.widget_look_color_summary) })
            FriendsLook.PLAIN ->
                Choice(LookKey, look.name, "contrast", { stringResource(R.string.widget_look_plain) }, { stringResource(R.string.widget_look_plain_summary) })
        }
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
private fun SetupScreen(
    title: Int,
    ready: Boolean,
    looks: List<Choice>,
    look: FriendsLook,
    onLook: (Choice) -> Unit,
    real: List<Choice>,
    demo: List<Choice>,
    onPick: (Choice) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(title)) }) }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            if (looks.isNotEmpty()) ChoiceGroup(stringResource(R.string.widget_look), looks, onLook, picked = look.name)
            if (ready && real.isEmpty()) NothingToPick(stringResource(R.string.widget_join))
            if (real.isNotEmpty()) ChoiceGroup(null, real, onPick)
            if (demo.isNotEmpty()) ChoiceGroup(resource(Res.string.settings_demo), demo, onPick)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TileSetupScreen(
    ready: Boolean,
    real: List<Pair<String, HomeTile>>,
    demo: List<Pair<String, HomeTile>>,
    picked: String?,
    onPick: (String) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.widget_setup_tile)) }) }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            if (real.isEmpty()) NothingToPick(if (ready) resource(Res.string.widgets_no_tiles) else stringResource(R.string.widget_join))
            TileGrid(real, picked, onPick)
            if (demo.isNotEmpty()) SettingsGroup(resource(Res.string.settings_demo)) { TileGrid(demo, picked, onPick) }
        }
    }
}

@Composable
private fun TileGrid(tiles: List<Pair<String, HomeTile>>, picked: String?, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((key, tile) in tiles) HomeTileChoice(tile, key == picked, onClick = { onPick(key) })
    }
}

@Composable
private fun NothingToPick(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

@Composable
private fun ChoiceGroup(title: String?, choices: List<Choice>, onPick: (Choice) -> Unit, picked: String? = null) {
    SettingsGroup(title) {
        choices.forEachIndexed { i, choice ->
            SettingsItem(
                groupPosition(i, choices.size),
                choice.icon,
                IconTone.SECONDARY,
                choice.title(),
                choice.summary(),
                onClick = { onPick(choice) },
                trailing = { if (choice.value == picked) Symbol("check", tint = MaterialTheme.colorScheme.primary) },
            )
        }
    }
}
