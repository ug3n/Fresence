package app.fresence.card.builtin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.fresence.card.media.MediaRule
import app.fresence.card.media.asMedia
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_nothing_playing
import app.fresence.card.scene.Scene
import app.fresence.card.scene.rememberSceneTexts
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.Backdrop
import app.fresence.card.tile.FitReports
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.MediaSource
import app.fresence.card.tile.RuleSlots
import app.fresence.card.tile.activeSlots
import app.fresence.card.tile.backdrop
import app.fresence.card.tile.candidates
import app.fresence.card.tile.cols
import app.fresence.card.tile.deviceKindResource
import app.fresence.card.tile.idle
import app.fresence.card.tile.idleMedia
import app.fresence.card.tile.layoutFor
import app.fresence.card.tile.mediaConditions
import app.fresence.card.tile.mediaSource
import app.fresence.card.tile.mediaTarget
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownShape
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toDuration
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.time.clock
import app.fresence.uikit.time.loadShortSpanText
import fresence.content.v1.DeviceKind
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Widget
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

private fun tileRoles(color: ColorRole): Pair<String, String> = when (color) {
    ColorRole.COLOR_PRIMARY -> "primary" to "onPrimary"
    ColorRole.COLOR_SECONDARY -> "secondary" to "onSecondary"
    ColorRole.COLOR_TERTIARY -> "tertiary" to "onTertiary"
    ColorRole.COLOR_ERROR -> "error" to "onError"
    ColorRole.COLOR_PRIMARY_CONTAINER -> "primaryContainer" to "onPrimaryContainer"
    ColorRole.COLOR_SECONDARY_CONTAINER -> "secondaryContainer" to "onSecondaryContainer"
    ColorRole.COLOR_TERTIARY_CONTAINER -> "tertiaryContainer" to "onTertiaryContainer"
    ColorRole.COLOR_ERROR_CONTAINER -> "errorContainer" to "onErrorContainer"
    else -> "surfaceContainerHighest" to "onSurface"
}

class SceneStrings internal constructor(
    internal val kinds: Map<DeviceKind, String>,
    internal val nothingPlaying: String,
    internal val shortSpanText: (Duration) -> String,
)

suspend fun loadSceneStrings(): SceneStrings = SceneStrings(
    DeviceKind.entries.associateWith { loadString(deviceKindResource(it)) },
    loadString(Res.string.tile_nothing_playing),
    loadShortSpanText(),
)

/** [parked] are the keys of the rows whose charging sweep has not started: the next scene without them plays it. */
fun builtinBatteryScene(
    view: WidgetView,
    strings: SceneStrings,
    measure: (text: String, face: String) -> Float,
    now: Instant = Clock.System.now(),
    parked: Set<String> = emptySet(),
): Scene? {
    if (view.batteries.isEmpty()) return null
    val cols = view.widget.cols
    val space = BatterySpace(cols, sceneSpan(cols), sceneSpan(view.widget.rows), textScale = 1f)
    val texts = BatteryStrings({ strings.kinds.getValue(it) }) { row ->
        row.lastSeen?.takeIf { row.offline }?.let { strings.shortSpanText(now - it).replace(" ", "") }
    }
    val (plate, content) = tileRoles(view.widget.color)
    return batteryScene(view.batteries, space, BatteryInks(plate, content), texts, parked, measure)
}

/** Null until the strings are read. */
@Composable
fun rememberBatteryStill(view: WidgetView): Scene? {
    val texts = rememberSceneTexts()
    val strings by produceState<SceneStrings?>(null) { value = loadSceneStrings() }
    return remember(view, texts, strings) { strings?.let { builtinBatteryScene(view, it, texts::widthOf) } }
}

/**
 * [coverPath] gives the cover or the tile's background at `url` as the player of the scene reads it, or null while it has none.
 * Null for the video and YouTube forms, which have no scene.
 */
fun builtinMusicScene(
    view: WidgetView,
    coverPath: (url: String) -> String?,
    strings: SceneStrings,
    measure: (text: String, face: String) -> Float,
    now: Instant = Clock.System.now(),
): Scene? {
    val widget = view.widget
    val element = (view.state as? WidgetState.Shown)?.elements?.get(MEDIA_ELEMENT)?.element?.media
    val real = element?.takeUnless { it.title.isEmpty() }
    val media = real ?: element?.recent?.firstOrNull()?.asMedia()?.copy(artist = "") ?: idleMedia(strings.nothingPlaying)
    val source = mediaSource(widget, media)
    if (source == MediaSource.YOUTUBE || media.kind == MediaKind.MEDIA_KIND_VIDEO) return null
    val drawn = if (media.idle) media else media.copy(art_url = media.art_url.takeIf { it.isNotEmpty() }?.let(coverPath).orEmpty())
    val space = MusicSpace(
        widget.cols,
        widget.rows,
        sceneSpan(widget.cols),
        sceneSpan(widget.rows),
        textScale = 1f,
        shape = widget.shownShape,
        candidates = musicCandidates(widget, media, now),
    )
    val (plate, content) = tileRoles(widget.color)
    val background = view.backdrop(photoFile = null, clipFile = null, now) as? Backdrop.Picture
    val inks = MusicInks(plate, content, background?.let { coverPath(it.data) })
    return if (source == MediaSource.VINYL) {
        recordScene(drawn, onRecord = real != null, space, inks, measure)
    } else {
        musicScene(drawn, space, inks, MusicStrings(media.length?.toDuration()?.let { clock(it).text() }), measure)
    }
}

/** What the native tile tries in turn: every slot of its rule, then the rule without the slots that give way. */
internal fun musicCandidates(widget: Widget, media: Media, now: Instant): List<RuleSlots> {
    val conditions = mediaConditions(widget, media, now)
    val layout = MediaRule.layoutFor(mediaTarget(widget, media), conditions) ?: return listOf(RuleSlots(null, null, FitReports()))
    val specs = layout.activeSlots(conditions).associateBy { it.id }
    return layout.candidates(conditions).map { RuleSlots(specs, it, FitReports()) }
}
