package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveLayout
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.WidgetView
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.Presence
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.Button
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Form
import fresence.content.v1.Place
import kotlinx.datetime.TimeZone

// Shared pieces of the first-screens options (design/tasks/first-screens).

internal const val FS_SCALE = 2f
internal const val FS_PHONE_W = 360
internal const val FS_PHONE_H = 780
internal const val FS_DESK_W = 1100
internal const val FS_DESK_H = 700
internal const val FS_SLOWDOWN = 3
internal const val FS_DIR = "first-screens"

internal typealias FsScheme = @Composable () -> ColorScheme

internal val FsDark: FsScheme = { dynamicColorScheme(seedColor = RenderSeed, isDark = true) }
internal val FsLight: FsScheme = { dynamicColorScheme(seedColor = RenderSeed, isDark = false) }

internal val FsClock = DemoClock()
internal val FsPeople = roomUi(SampleAgent(FsClock).model.value, Sample.friends, FsClock.now())!!.cards.filterIsInstance<PersonUi>()
internal val FsMe = FsPeople.first { it.me }
internal val FsFriends = FsPeople.filterNot { it.me }
internal fun fsFriend(name: String) = FsFriends.first { it.card.name.value == name }

private val Media = setOf(WidgetKind.PHOTOS, WidgetKind.CLIPS)
internal val FsCardShape = RoundedCornerShape(28.dp)
internal const val FS_DEVICE = "Pixel 8"
internal const val FS_COMPUTER = "Desktop PC"
internal const val FS_NAME = "Quiet Otter"

@Composable
internal fun FsLocals(content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalNow provides remember { mutableStateOf(FsClock.now()) },
    LocalRunner provides rememberRunner(rememberCoroutineScope()),
    LocalZone provides TimeZone.UTC,
    content = content,
)

@Composable
internal fun FsThemed(scheme: FsScheme, content: @Composable () -> Unit) {
    val colors = scheme()
    MaterialTheme(colorScheme = colors, typography = fresenceTypography()) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            Box(Modifier.fillMaxSize().background(colors.surface)) { content() }
        }
    }
}

private fun fsScene(width: Int, height: Int, scheme: FsScheme, screen: @Composable () -> Unit) =
    ImageComposeScene((width * FS_SCALE).toInt(), (height * FS_SCALE).toInt(), Density(FS_SCALE)) {
        FsLocals { FsThemed(scheme, screen) }
    }

// One file per screen and scheme: <dir>/<option>-<screen>-<dark|light>.png, with its layout.txt.
internal fun fsShoot(name: String, width: Int, height: Int, screen: @Composable () -> Unit) {
    listOf("dark" to FsDark, "light" to FsLight).forEach { (label, scheme) ->
        fsScene(width, height, scheme, screen).use { scene ->
            val path = "$FS_DIR/$name-$label"
            saveMockup(path, scene.settle())
            saveLayout(path, scene, Density(FS_SCALE))
        }
    }
}

internal fun fsPhone(name: String, screen: @Composable () -> Unit) = fsShoot("$name-phone", FS_PHONE_W, FS_PHONE_H, screen)

internal fun fsDesk(name: String, screen: @Composable () -> Unit) = fsShoot("$name-desktop", FS_DESK_W, FS_DESK_H, screen)

// Real speed and slowed, phone, dark; the scene reads the clock through `at`.
internal fun fsFilm(name: String, durationMs: Int, at: MutableIntState, width: Int = FS_PHONE_W, height: Int = FS_PHONE_H, screen: @Composable () -> Unit) {
    listOf(1 to "real", FS_SLOWDOWN to "slow").forEach { (slowdown, label) ->
        at.intValue = 0
        fsScene(width, height, FsDark, screen).use { scene ->
            scene.settle()
            saveVideo("$FS_DIR/$name-$label", scene, durationMs, slowdown) { at.intValue = it }
        }
    }
}

internal fun clamp01(x: Float) = x.coerceIn(0f, 1f)

internal fun easeOut(p: Float) = 1f - (1f - p) * (1f - p) * (1f - p)

internal fun easeInOut(p: Float) = if (p < 0.5f) 4f * p * p * p else 1f - (-2f * p + 2f).let { it * it * it } / 2f

// 0..1 progress of a segment [from, from + length) at time ms.
internal fun seg(ms: Int, from: Int, length: Int) = clamp01((ms - from).toFloat() / length)

// Damped spring step response, close to an expressive spatial spring (damping ~0.8).
internal fun springOut(p: Float, damping: Float = 0.8f): Float {
    if (p <= 0f) return 0f
    if (p >= 1f) return 1f
    val w = 9.5f
    val t = p * 1.6f
    val wd = w * kotlin.math.sqrt(1f - damping * damping)
    return 1f - kotlin.math.exp(-damping * w * t) * (kotlin.math.cos(wd * t) + damping * w / wd * kotlin.math.sin(wd * t))
}

internal fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

internal fun PersonUi.tiles() = card.detail.filterNot { it.widget.kind in Media }

private fun ownTile(kind: WidgetKind, col: Int, row: Int, cols: Int, rows: Int, form: Form? = null): WidgetView? =
    (FsMe.card.row + FsMe.card.detail).firstOrNull { it.widget.kind == kind }?.let { view ->
        val widget = view.widget.copy(place = Place(col = col, row = row, cols = cols, rows = rows))
        view.copy(widget = if (form == null) widget else widget.copy(forms = listOf(form)))
    }

// A newcomer's default set on this device's readings, laid out fresh instead of Nika's personal card.
internal val FsOwnPhone = listOfNotNull(
    ownTile(WidgetKind.BATTERY, 0, 0, 1, 1),
    ownTile(WidgetKind.MEASURE, 1, 0, 3, 1),
    ownTile(WidgetKind.WEATHER, 0, 1, 2, 2),
    ownTile(WidgetKind.MEDIA, 2, 1, 2, 2, Form.FORM_COVER),
)

internal val FsOwnComputer = listOfNotNull(
    ownTile(WidgetKind.MEDIA, 0, 0, 2, 2, Form.FORM_COVER),
    ownTile(WidgetKind.COMPUTER, 2, 0, 2, 1),
    ownTile(WidgetKind.WEATHER, 2, 1, 2, 1, Form.FORM_TEMP),
)

// The newcomer's card: name header (typed name or a field with a caret) and this device's tiles.
@Composable
internal fun FsOwnCard(
    name: String,
    modifier: Modifier = Modifier,
    editing: Boolean = false,
    renamable: Boolean = false,
    device: String = FS_DEVICE,
    tiles: Boolean = true,
    enter: ((Int) -> Float)? = null,
    surface: Color = MaterialTheme.colorScheme.cardSurface,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.background(surface, FsCardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(name.ifEmpty { null }, if (name.isEmpty()) Presence.Offline(null) else Presence.Online, 40.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (name.isEmpty() && editing) {
                        Text("Your name", style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                    } else {
                        Text(
                            name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (editing) Box(Modifier.padding(start = 1.dp).width(2.dp).height(20.dp).background(colors.primary))
                    if (renamable) Symbol("edit", Modifier.padding(start = 8.dp), size = 18.dp, tint = colors.onSurfaceVariant)
                }
                if (editing) Box(Modifier.padding(top = 2.dp).fillMaxWidth().height(2.dp).background(colors.primary))
                Text(device, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (tiles) {
            val own = if (device == FS_DEVICE) FsOwnPhone else FsOwnComputer
            CardGrid(own, GridKind.DETAIL, photoFile = null, clipFile = null, live = false, warmUp = false, tileEnter = enter)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FsPrimary(text: String, modifier: Modifier = Modifier, height: Dp = 56.dp, enabled: Boolean = true) {
    Button(onClick = {}, enabled = enabled, modifier = modifier.fillMaxWidth().height(height), shapes = ButtonDefaults.shapes()) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FsSecondary(text: String, modifier: Modifier = Modifier) {
    TextButton(onClick = {}, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) {
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun FsDisplay(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, large: Boolean = false) {
    BasicText(
        text,
        modifier,
        style = (if (large) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall).copy(color = color),
    )
}
