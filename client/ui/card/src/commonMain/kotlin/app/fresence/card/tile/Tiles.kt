package app.fresence.card.tile

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaTile
import app.fresence.card.media.OpensFullScreen
import app.fresence.card.media.Placeholder
import app.fresence.card.media.SeriesLanding
import app.fresence.card.media.SeriesPager
import app.fresence.card.media.TileStage
import app.fresence.card.media.overLanding
import app.fresence.card.media.rememberMediaFace
import app.fresence.card.motion.shownFloat
import app.fresence.card.resources.Res
import app.fresence.card.resources.lifetime_kind_clip
import app.fresence.card.scene.CanvasPicture
import app.fresence.card.scene.LocalLivingTiles
import app.fresence.card.scene.SceneWidget
import app.fresence.card.scene.rememberScene
import app.fresence.card.scene.sceneTile
import app.fresence.media.ViewerPhase
import app.fresence.model.DeviceId
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.programTile
import app.fresence.uikit.FrameCount
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.Symbol
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.flexFamily
import app.fresence.uikit.theme.pressSpring
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Scene
import fresence.content.v1.TextValue
import fresence.content.v1.TileArt
import fresence.content.v1.Value
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant
import androidx.compose.ui.graphics.lerp as lerpColor
import app.fresence.card.scene.Scene as PlayedScene
import fresence.content.v1.Color as ColorRole
import fresence.content.v1.Widget as FreshWidget

val RoundedTileRadius = 16.dp
val RoundedTile = RoundedCornerShape(RoundedTileRadius)
const val DIMMED_ALPHA = 0.4f
private const val LIGHT_DIMMED_ALPHA = 0.7f
const val OFFLINE_ALPHA = 0.6f
const val BACKDROP_SCRIM_ALPHA = 0.55f
const val MUTED_ALPHA = 0.85f
val LabelIconSize = 14.dp
internal val LabelMaxSize = 12.sp
val BadgeSize = 32.dp
val BadgeIconSize = 18.dp
const val BADGE_ALPHA = 0.12f
const val RING_STROKE_FRACTION = 0.08f
val MinRingStroke = 3.dp
val MinRingCaptionBox = 52.dp
val MinRingLabelBox = 32.dp
const val WIDE_RING_RATIO = 1.5f
const val RING_ICON_FRACTION = 0.6f
const val OFFLINE_TILE_ALPHA = 0.5f

internal fun GraphicsLayerScope.fadeAsOne(alpha: Float) {
    this.alpha = alpha
    compositingStrategy = if (alpha < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}

private val OneLayer = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }

private const val FALLBACK_ELEMENT = "fallback"
private val DrawnKinds = setOf(
    WidgetKind.MEASURE, WidgetKind.MEDIA, WidgetKind.GAME, WidgetKind.WEATHER, WidgetKind.CHESS,
    WidgetKind.CLOCK, WidgetKind.PHOTOS, WidgetKind.CLIPS, WidgetKind.IMAGE, WidgetKind.BATTERY, WidgetKind.COMPUTER, WidgetKind.TEXT,
    WidgetKind.AIR, WidgetKind.FLIGHT, WidgetKind.SEASON, WidgetKind.SCENE,
)
private const val TEXT_ELEMENT = "text"

private fun textState(id: String, text: String, subtext: String = ""): WidgetState.Shown {
    val element = Element(id = id, value_ = Value(text = TextValue(text = text, subtext = subtext)))
    val resolved = ResolvedElement(DeviceId(ByteString.EMPTY), element, Instant.fromEpochSeconds(0), stale = false)
    return WidgetState.Shown(mapOf(id to resolved), null, offline = false)
}

private fun fallbackView(widget: FreshWidget): WidgetView {
    val fallback = widget.fallback ?: Fallback()
    val plain = FreshWidget(
        place = widget.place,
        label = fallback.label,
        forms = listOf(Form.FORM_TEXT),
        measure = MeasureTile(ref = ElementRef(element = FALLBACK_ELEMENT)),
    )
    return WidgetView(plain, textState(FALLBACK_ELEMENT, fallback.text), null)
}

private fun WidgetView.asMeasure(): WidgetView {
    val text = widget.text
    return when {
        text != null -> copy(
            widget = widget.copy(text = null, measure = MeasureTile(ref = ElementRef(element = TEXT_ELEMENT))),
            state = if (state is WidgetState.Unknown) state else textState(TEXT_ELEMENT, text.text, text.subtext),
        )
        else -> this
    }
}

private fun WidgetView.offeredScene(): Scene? =
    look ?: (state as? WidgetState.Shown)?.takeIf { shownKind == WidgetKind.SCENE }?.let { widget.sceneDrawing(it.elements.values) }

@Composable
private fun rememberCanvasArt(widget: FreshWidget): TileArt? {
    val tile = widget.sceneTile ?: return null
    val living = LocalLivingTiles.current ?: return null
    val size = TileSize(widget.gridPlace.cols, widget.gridPlace.rows)
    val art by remember(living, tile, size) { derivedStateOf { living.canvasArt(tile, size) } }
    return art
}

internal val ValueMaxSize = 40.sp
internal const val APP_SOURCE = "app"

internal const val NUMERAL_SCALE = 0.72f
private const val NUMERAL_WIDTH = 100f
private const val NUMERAL_WEIGHT = 700
private const val NUMERAL_ROUND = 100f

@Composable
internal fun numeralFamily(): FontFamily = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)

@Composable
internal fun valueStyle(base: TextStyle = LocalTextStyle.current): TextStyle = base.copy(
    fontFamily = numeralFamily(),
    fontWeight = FontWeight.Medium,
    letterSpacing = (-0.02).em,
    fontFeatureSettings = "tnum",
)

@Composable
internal fun TextStyle.numeralScale(): Float = if (fontFamily == numeralFamily()) NUMERAL_SCALE else 1f

internal const val TILE_MAX_FONT_SCALE = 1.3f

internal fun Density.cappedForTile(): Density = if (fontScale <= TILE_MAX_FONT_SCALE) this else Density(density, TILE_MAX_FONT_SCALE)

@Composable
@Suppress("ktlint:standard:max-line-length")
fun WidgetTile(
    view: WidgetView,
    photoFile: String?,
    clipFile: String?,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    sampleBackdrop: Boolean = false,
    showExpiry: Boolean = true,
    emptyMedia: Boolean = false,
    rim: TileRim? = null,
    knownSize: DpSize? = null,
    computers: ComputerGroups? = null,
    liveValues: LiveValues? = null,
) {
    val state = view.state
    if (state is WidgetState.Hidden) return
    val drawn = view.asMeasure()
    val widget = drawn.widget
    val scene = rememberScene(view.offeredScene(), rememberCanvasArt(view.widget))
    val kind = if (scene != null) WidgetKind.SCENE else drawn.shownKind
    val drawsFallback = state is WidgetState.Unknown || kind !in DrawnKinds
    if (drawsFallback && widget.fallback == null) return
    if (kind == WidgetKind.COMPUTER && !drawsFallback) {
        return CompositionLocalProvider(LocalDensity provides LocalDensity.current.cappedForTile()) { ComputerTile(drawn, dimmed, modifier, computers) }
    }
    MarkFrames(FrameCount.TILES)
    val shownView = if (emptyMedia) drawn.withoutMedia() else drawn
    val shownPhotoFile = photoFile.takeUnless { emptyMedia }
    val shownClipFile = clipFile.takeUnless { emptyMedia }
    val script = if (kind == WidgetKind.MEASURE && view.widget.text == null && !drawsFallback) drawnScript(shownView) else null
    val offline = state.dimsOffline(drawn.shownKind) && script == null
    val awaited = dimmed && kind == WidgetKind.WEATHER && LocalWeatherAwaited.current?.value == true
    val alpha by shownFloat(
        when {
            dimmed && !awaited -> MaterialTheme.colorScheme.dimmedAlpha
            offline -> OFFLINE_TILE_ALPHA
            else -> 1f
        },
        MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val faded by remember { derivedStateOf { alpha < 1f } }
    val background = widget.usedBackground.takeUnless { drawsFallback || scene != null }
    val backdrops = remember { BackdropStacks() }.orPlate(background)
    val overCover = !sampleBackdrop && background?.element?.element == MEDIA_ELEMENT
    val mediaFace = if (kind == WidgetKind.MEDIA && !drawsFallback) rememberMediaFace(shownView, backdrops.takeIf { overCover }) else null
    val backdropFront = when {
        backdrops == null -> null
        overCover && mediaFace != null -> key(backdrops) { backdrops.front(mediaFace.nextBackdrop, mediaFace.backdrop, mediaFace.strip) }
        else -> key(backdrops) { rememberBackdropFront(backdrops, shownView.rememberBackdropOffer(shownPhotoFile, shownClipFile, sampleBackdrop)) }
    }
    val clipSound = if (kind == WidgetKind.CLIPS && !drawsFallback) rememberClipSound() else null
    val backdropShown = backdropFront?.shown == true
    val looksFilled = !backdropShown || backdropFront.overPlate
    val flight = if (kind == WidgetKind.FLIGHT && !drawsFallback) shownView.flightView(liveValues) else null
    val role = widget.color.takeUnless { drawsFallback || kind == WidgetKind.AIR }
    val shownRole = role.takeIf { looksFilled }
    val plated = looksFilled && !drawsFallback && kind != WidgetKind.AIR
    val (fill, tileContent) = script?.plate ?: if (plated) MaterialTheme.colorScheme.plateColors(widget, shownView.reading() != null) else tileColors(null)
    val onPicture by shownFloat(if (backdropFront?.drawn == true) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val content = if (onPicture == 0f) tileContent else lerpColor(tileContent, Color.White, onPicture)
    val post = if (kind.showsSeries && !drawsFallback) shownView.newestPost() else null
    val shape = widget.shownShape
    val coveredByBackdrop = !looksFilled || kind == WidgetKind.CLIPS && post != null
    val lifetime = when (kind) {
        WidgetKind.PHOTOS -> post?.takeIf { shownPhotoFile != null }?.lifetime()
        WidgetKind.CLIPS -> post?.takeIf { shownClipFile != null }?.lifetime()
        else -> null
    }
    val opening = LocalTileOpening.current
    val mediaScreen = LocalMediaScreen.current
    val viewer = opening?.viewer
    val opened = opening?.opened == true
    if (opened) OpensFullScreen(opening)
    val pressable = opening?.let { Modifier.pressSpring(it.press, enabled = !it.opened) } ?: Modifier
    val shownLifetime = lifetime?.takeIf { showExpiry }
    val ending = shownLifetime?.takeIf { life -> looksFilled && derivedAtMinute(life) { life.endsSoon(it) } }
    val ringed = rim?.takeIf { looksFilled }
    val rimShown = ending != null || ringed?.fresh.orEmpty().isNotEmpty()
    val closedInset by animateDpAsState(if (rimShown) RimBand else 0.dp, Motion.panel(Dp.VisibilityThreshold))
    val site = remember(viewer, opening?.series?.id) { Snapshot.withoutReadObservation { viewer?.siteWith(opening.series?.id) } }
    if (site != null) SideEffect { site.inset = closedInset }
    TileBox(
        knownSize,
        modifier.then(
            if (faded) {
                Modifier.graphicsLayer {
                    fadeAsOne(alpha)
                    clip = true
                }
            } else {
                Modifier
            },
        ).then(pressable),
    ) {
        if (shownLifetime != null) SpokenTimeLeft(shownLifetime.expiresAt)
        val away = mediaScreen != null && viewer != null && viewer.media != null && mediaScreen.overlaid(viewer)
        val sourceFill = Modifier.drawBehind { if (!coveredByBackdrop && !away) drawPlate(script, fill) }
        TileBox(
            knownSize?.let { DpSize(it.width - closedInset * 2, it.height - closedInset * 2) },
            Modifier.fillMaxSize().rimFrame(shape, site?.slot) { closedInset }.then(if (kind == WidgetKind.GAME) OneLayer else Modifier).then(sourceFill),
        ) {
            val scrim = Color.Black.copy(alpha = BACKDROP_SCRIM_ALPHA).takeUnless { kind.showsSeries } ?: Color.Unspecified
            backdropFront?.Pictures(scrim, live)
            if (backdropShown && backdropFront.scrimApart && !kind.showsSeries) Box(Modifier.fillMaxSize().background(scrim))
            val reserve = cornerReserve(widget, maxWidth)
            CompositionLocalProvider(
                LocalContentColor provides content,
                LocalDensity provides LocalDensity.current.cappedForTile(),
                LocalTileShape provides shape,
                LocalTileFill provides if (shownRole != null) fill else Color.Unspecified,
            ) {
                val paged = opening?.takeIf { opened }?.series
                if (paged != null && viewer != null && viewer.phase == ViewerPhase.Closed) {
                    SeriesPager(opening, viewer.pager, cropped = true, shownId = { paged.id })
                }
                if (drawsFallback) {
                    ValueTile(remember(widget) { fallbackView(widget) }, fill, reserve)
                } else {
                    when (kind) {
                        WidgetKind.MEASURE -> if (script != null) ScriptTile(script.face, script.ink) else ValueTile(shownView, fill, reserve)
                        WidgetKind.BATTERY -> BatteryWidget(shownView, fill, reserve)
                        WidgetKind.MEDIA -> if (mediaFace != null) MediaTile(shownView, reserve, mediaFace)
                        WidgetKind.GAME -> GameTile(shownView)
                        WidgetKind.WEATHER -> WeatherTile(shownView, fill)
                        WidgetKind.CHESS -> ChessTile(shownView)
                        WidgetKind.PHOTOS -> if (looksFilled) PhotoTile(shownView, shownPhotoFile)
                        WidgetKind.CLIPS -> if (looksFilled && clipSound != null) ClipTile(shownView, shownClipFile, live && !dimmed, clipSound)
                        WidgetKind.IMAGE -> ImageTile(widget.image?.url)
                        WidgetKind.CLOCK -> ClockTile(shownView, fill)
                        WidgetKind.AIR -> AirTile(shownView, fill)
                        WidgetKind.FLIGHT -> if (flight != null) FlightTile(shownView, flight, fill)
                        WidgetKind.SEASON -> SeasonTile(shownView)
                        WidgetKind.SCENE -> if (scene != null) DrawnScene(widget, scene) else SceneAwaited(widget)
                        else -> Unit
                    }
                }
                if (sampleBackdrop && backdropShown && (widget.place?.rows ?: 1) >= 2 && (widget.place?.cols ?: 1) >= 2) SampleBadge()
                if (emptyMedia && backdropShown) NoMediaBadge(widget.kind)
            }
            opening?.landing?.let { landing ->
                val side = remember(landing.id) { maxOf(constraints.maxWidth, constraints.maxHeight) }
                SeriesLanding(landing, side, opening.landed)
            }
        }
        if (opening != null && !opened && kind == WidgetKind.CLIPS && !backdropShown && shownClipFile != null && post?.element?.clip != null) {
            Box(Modifier.matchParentSize().clip(shape.outline()).opensTile(stringResource(Res.string.lifetime_kind_clip)))
        }
        if (opened) TileStage(opening)
        val farewell = opening?.farewell
        if (farewell != null) {
            RimFarewell(shape, farewell, opening.rims, Modifier.matchParentSize())
        }
        if (kind.showsSeries && looksFilled) MediaRim(ringed, ending, widget.id, shape)
        if (clipSound != null && !opened && shownLifetime != null) SoundToggle(clipSound, shape, closedInset, Modifier.overLanding(viewer))
        if (widget.hasNewerForm) CompositionLocalProvider(LocalTileShape provides shape) { NewerFormBadge() }
    }
}

@Composable
fun tileColors(role: ColorRole?): Pair<Color, Color> = MaterialTheme.colorScheme.tileColors(role)

val ColorScheme.dimmedAlpha: Float get() = if (surface.luminance() < 0.5f) DIMMED_ALPHA else LIGHT_DIMMED_ALPHA

fun ColorScheme.tileColors(role: ColorRole?): Pair<Color, Color> {
    val c = this
    return when (role) {
        ColorRole.COLOR_PRIMARY -> c.primary to c.onPrimary
        ColorRole.COLOR_SECONDARY -> c.secondary to c.onSecondary
        ColorRole.COLOR_TERTIARY -> c.tertiary to c.onTertiary
        ColorRole.COLOR_ERROR -> c.error to c.onError
        ColorRole.COLOR_PRIMARY_CONTAINER -> c.primaryContainer to c.onPrimaryContainer
        ColorRole.COLOR_SECONDARY_CONTAINER -> c.secondaryContainer to c.onSecondaryContainer
        ColorRole.COLOR_TERTIARY_CONTAINER -> c.tertiaryContainer to c.onTertiaryContainer
        ColorRole.COLOR_ERROR_CONTAINER -> c.errorContainer to c.onErrorContainer
        else -> c.surfaceContainerHighest to c.onSurface
    }
}

@Composable
fun muted(): Color = LocalContentColor.current.copy(alpha = MUTED_ALPHA)

val LocalTileFill = staticCompositionLocalOf { Color.Unspecified }

class FlatInk(val solid: Color, val soft: Color, val light: Color)

private const val FLAT_SOFT = 0.5f
private const val FLAT_LIGHT = 0.2f

@Composable
internal fun flatInk(solid: Color = flatSolid()): FlatInk {
    val plate = LocalTileFill.current.takeIf { it.isSpecified } ?: MaterialTheme.colorScheme.surfaceContainerHighest
    return FlatInk(solid, lerpColor(plate, solid, FLAT_SOFT), lerpColor(plate, solid, FLAT_LIGHT))
}

@Composable
private fun flatSolid(): Color = if (LocalTileFill.current.isSpecified) LocalContentColor.current else MaterialTheme.colorScheme.primary

@Composable
internal fun EmptyName(name: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null, shorter: String? = null) = FitText(
    listOfNotNull(name, shorter).distinct(),
    modifier,
    style = MaterialTheme.typography.titleSmall,
    color = muted(),
    textAlign = textAlign,
    dropWhenNoneFits = true,
)

@Composable
fun CanvasTile(picture: CanvasPicture, name: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        when (picture) {
            is CanvasPicture.Drawn -> Image(picture.image, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            is CanvasPicture.Refused -> Placeholder(WidgetKind.SCENE.symbol, name, Modifier.padding(inset()))
        }
    }
}

@Composable
internal fun DrawnScene(widget: FreshWidget, scene: PlayedScene) {
    val type = stringResource(WidgetKind.SCENE.label)
    val name = widget.label.ifBlank { widget.programTile.orEmpty() }.ifBlank { type }
    SceneWidget(widget, scene) { CanvasTile(it, name, Modifier.fillMaxSize()) }
}

@Composable
private fun BoxWithConstraintsScope.SceneAwaited(widget: FreshWidget) {
    val type = stringResource(WidgetKind.SCENE.label)
    val icon = widget.icon.ifEmpty { WidgetKind.SCENE.symbol }
    Box(Modifier.fillMaxSize().padding(inset()), Alignment.BottomStart) {
        TileLabel(icon, widget.label.ifBlank { type }, shorter = type, iconWhenCut = icon)
    }
}

@Composable
fun TileLabel(
    icon: String?,
    label: String?,
    modifier: Modifier = Modifier,
    center: Boolean = false,
    shorter: String? = null,
    iconWhenCut: String? = null,
    dropWhenCut: Boolean = false,
    ellipsisWhenCut: Boolean = false,
    maxLines: Int = 1,
    color: Color = muted(),
) {
    if (icon == null && label.isNullOrEmpty()) return
    val texts = listOfNotNull(label, shorter)
    var shown by remember(label, shorter) { mutableIntStateOf(0) }
    var cut by remember(label, shorter) { mutableStateOf(false) }
    val keep = cut && ellipsisWhenCut
    if (cut && !keep && iconWhenCut == null && dropWhenCut) return
    val iconOnly = cut && !keep && iconWhenCut != null
    val shownIcon = if (iconOnly) iconWhenCut else icon
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp, if (center) Alignment.CenterHorizontally else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (shownIcon != null) Symbol(shownIcon, size = LabelIconSize, tint = color)
        if (!label.isNullOrEmpty() && !iconOnly) {
            FitText(
                texts[shown],
                color = color,
                style = MaterialTheme.typography.labelMedium,
                maxSize = LabelMaxSize,
                maxLines = maxLines,
                onFit = { if (!it) if (shown < texts.lastIndex) shown += 1 else cut = true },
            )
        }
    }
}

const val MEDIA_ELEMENT = "media"
const val GAME_ELEMENT = "game"
const val WEATHER_ELEMENT = "weather"
const val CHESS_ELEMENT = "chess"
const val TIME_ZONE_ELEMENT = "time_zone"
const val AIR_ELEMENT = "air"
const val FLIGHT_ELEMENT = "flight"
