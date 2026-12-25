package app.fresence.desktop.explore

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.RoomId
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.room.RoomToggles
import app.fresence.uikit.Button
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import org.jetbrains.skia.Image as SkiaImage

private const val GP_WIDTH_DP = 390
private const val GP_HEIGHT_DP = 844
private const val GP_SCALE = 2f
private const val GP_COLUMNS = 3
private const val GP_CELLS = 24
private const val GP_PICK = 4
private const val GP_DIR = "gallery-embedded"
private const val GP_PREVIEW_ASPECT = 4f / 4.4f
private const val GP_SCRIM = 0.94f
private const val GP_SHEET_SHARE = 0.58f
private const val GP_GROW_SHARE = 0.62f
private const val GP_GROW_TALL_SHARE = 0.8f
private const val GP_SPLIT_PICKER_SHARE = 0.5f
private const val GP_ENTER_SCALE = 0.92f
private const val GP_FLOW_MS = 3400
private const val GP_OPEN_AT_MS = 400
private const val GP_PICK_AT_MS = 1600
private val GpVideos = setOf(2, 7, 11, 16)
private val GpPreviewCorner = 28.dp
private val GpPreviewMax = 360.dp
private val GpPanelShape = RoundedCornerShape(28.dp)
private val GpTileShape = RoundedCornerShape(20.dp)
private val GpTileHeight = 92.dp
private val GpGridShape = RoundedCornerShape(16.dp)
private val GpSheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val GpUnsynced = File(System.getProperty("render.unsynced") ?: "../../../unsynced")

private enum class GpLook(val file: String, val round: Int = 1) {
    Current("0-current"),
    Sheet("a-sheet"),
    Split("b-split"),
    Grow("c-grow"),
    Full("d-full"),
    GrowRefined("c1-refined", 2),
    GrowTall("c3-tall", 2),
    GrowTallSmooth("c3-tall-smooth", 3),
    GrowAbove("c4-grid-above", 3),
}

private const val GP_ROUND = 3

private class GpGrowStyle(val refined: Boolean, val share: Float = GP_GROW_SHARE, val gridAbove: Boolean = false)

private enum class GpStep { Menu, Picker, Send }

private val GpPhotos: List<ImageBitmap> by lazy {
    listOf(
        "../../ui/screens/src/commonMain/composeResources/files/demo_ferris_wheel.jpg",
        "../../ui/screens/src/commonMain/composeResources/files/demo_mountains.jpg",
        "../../ui/screens/src/commonMain/composeResources/files/demo_cat.jpg",
        "../../ui/screens/src/commonMain/composeResources/files/onboarding_last_tram_aquarium.jpg",
        "../../ui/screens/src/commonMain/composeResources/files/onboarding_thirteen_umbrellas.jpg",
        "../../ui/screens/src/commonMain/composeResources/files/demo_mothwick_hero.jpg",
    ).map(::File).map { SkiaImage.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }
}

private fun gpPhoto(index: Int) = GpPhotos[index % GpPhotos.size]

private fun gpRoom(dark: Boolean): ImageBitmap {
    val name = if (dark) "roomWithMembers.png" else "look1Light.png"
    return SkiaImage.makeFromEncoded(File(GpUnsynced, "app/snapshots/RoomsHomeSnapshotTest/$name").readBytes()).toComposeImageBitmap()
}

private val GpRooms = listOf(
    RoomChoice(RoomId("friends".encodeUtf8()), "Friends", true),
    RoomChoice(RoomId("weekend".encodeUtf8()), "Saturday football and beers", true),
    RoomChoice(RoomId("office".encodeUtf8()), "Office", true),
    RoomChoice(RoomId("book".encodeUtf8()), "Book club", true),
)

private class GpFlow(initial: GpStep) {
    var step by mutableStateOf(initial)
    var picked by mutableIntStateOf(GP_PICK)
    var picks by mutableIntStateOf(0)
    var from by mutableStateOf<Rect?>(null)
    var slot by mutableStateOf<Rect?>(null)
    var chosen by mutableStateOf(setOf(GpRooms.first().id))
    val flight = Animatable(if (initial == GpStep.Send) 1f else 0f)

    fun pick(index: Int, bounds: Rect) {
        picked = index
        from = bounds
        picks++
        step = GpStep.Send
    }
}

// The embedded picker as the system draws it: Photos and Albums tabs when expanded, a three-column grid of square cells, a length badge on videos.
// The app owns only the frame around it, so everything inside stands for system UI.
@Composable
private fun SystemPicker(flow: GpFlow, expanded: Boolean, modifier: Modifier = Modifier, top: Int = 0) {
    val scheme = MaterialTheme.colorScheme
    val rects = remember { mutableMapOf<Int, Rect>() }
    Column(modifier.background(scheme.surfaceContainerLow)) {
        if (expanded) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Photos", "Albums").forEachIndexed { i, tab ->
                    val on = i == 0
                    Box(
                        Modifier.weight(1f).height(40.dp).clip(CircleShape).background(if (on) scheme.secondaryContainer else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tab, style = MaterialTheme.typography.labelLarge, color = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant)
                    }
                }
            }
        }
        Text("Today", Modifier.padding(start = 16.dp, top = if (expanded) 4.dp else 16.dp, bottom = 10.dp), style = MaterialTheme.typography.titleSmall)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            (top until GP_CELLS).chunked(GP_COLUMNS).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.forEach { i ->
                        Box(
                            Modifier.weight(1f).aspectRatio(1f)
                                .onGloballyPositioned { rects[i] = it.boundsInRoot() }
                                .testTag("cell-$i")
                                .clickable { rects[i]?.let { flow.pick(i, it) } },
                        ) {
                            Image(gpPhoto(i), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
                            if (i in GpVideos) {
                                Row(Modifier.align(Alignment.TopEnd).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("0:${12 + i}", style = MaterialTheme.typography.labelSmall, color = Color.White)
                                    Symbol("play_circle", Modifier.padding(start = 2.dp), size = 14.dp, tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuPanel(flow: GpFlow, modifier: Modifier = Modifier, galleryOn: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(modifier).height(GpTileHeight),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PressSurface(onClick = {}, shape = GpTileShape, color = scheme.surfaceContainerHighest, modifier = Modifier.weight(1f).fillMaxHeight()) {
            TileFace {
                Image(
                    gpPhoto(6),
                    null,
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                )
                Text("1 of 10", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
        }
        PressSurface(
            onClick = { flow.step = if (flow.step == GpStep.Menu) GpStep.Picker else GpStep.Menu },
            shape = GpTileShape,
            color = if (galleryOn) scheme.primary else scheme.secondaryContainer,
            contentColor = if (galleryOn) scheme.onPrimary else scheme.onSecondaryContainer,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            TileFace {
                Symbol(if (galleryOn) "close" else "photo_library", size = 28.dp)
                Text("Gallery", style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun TileFace(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) { content() }
}

@Composable
private fun SendBarCopy(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = {}, modifier = Modifier.weight(1f).height(56.dp), shapes = ButtonDefaults.shapes()) {
            Symbol("send", size = 20.dp)
            Text("Send", Modifier.padding(start = 8.dp))
        }
        ToggleButton(
            checked = false,
            onCheckedChange = {},
            colors = ToggleButtonDefaults.tonalToggleButtonColors(),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(56.dp),
        ) { Symbol("notifications") }
    }
}

@Composable
private fun SendControls(flow: GpFlow, modifier: Modifier = Modifier, stretch: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RoomToggles(GpRooms, flow.chosen, { id -> flow.chosen = if (id in flow.chosen) flow.chosen - id else flow.chosen + id }, stretch = stretch)
        SendBarCopy(Modifier.fillMaxWidth())
    }
}

// Where the preview rests; the picture itself is drawn by PreviewFlight on top of everything.
@Composable
private fun PreviewSlot(flow: GpFlow, modifier: Modifier = Modifier) {
    Spacer(
        modifier.heightIn(max = GpPreviewMax).aspectRatio(GP_PREVIEW_ASPECT, matchHeightConstraintsFirst = true)
            .onGloballyPositioned { flow.slot = it.boundsInRoot() },
    )
}

// The picked cell flies from where it was tapped into the preview slot: bounds on a spatial spring, the corner from the square cell's 0 to the preview's.
@Composable
private fun BoxScope.PreviewFlight(flow: GpFlow, appear: () -> Float = { 1f }) {
    val slot = flow.slot ?: return
    if (flow.step != GpStep.Send) return
    val corner = with(androidx.compose.ui.platform.LocalDensity.current) { GpPreviewCorner.toPx() }
    Image(
        gpPhoto(flow.picked),
        null,
        Modifier.matchParentSize().layout { measurable, constraints ->
            val t = flow.flight.value
            val from = flow.from ?: slot
            val rect = Rect(
                androidx.compose.ui.util.lerp(from.left, slot.left, t),
                androidx.compose.ui.util.lerp(from.top, slot.top, t),
                androidx.compose.ui.util.lerp(from.right, slot.right, t),
                androidx.compose.ui.util.lerp(from.bottom, slot.bottom, t),
            )
            val w = rect.width.roundToInt().coerceAtLeast(1)
            val h = rect.height.roundToInt().coerceAtLeast(1)
            val placeable = measurable.measure(Constraints.fixed(w, h))
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(rect.left.roundToInt(), rect.top.roundToInt()) }
        }.graphicsLayer {
            val t = flow.flight.value.coerceIn(0f, 1f)
            val a = appear()
            alpha = a
            val scale = GP_ENTER_SCALE + (1f - GP_ENTER_SCALE) * a
            scaleX = scale
            scaleY = scale
            shape = RoundedCornerShape(corner * t)
            clip = true
        },
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.Medium,
    )
}

@Composable
private fun FlightDriver(flow: GpFlow, settles: Boolean) {
    val bouncy = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val spec = if (settles) spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow) else bouncy
    LaunchedEffect(flow.picks) {
        if (flow.picks == 0) return@LaunchedEffect
        flow.flight.snapTo(0f)
        flow.flight.animateTo(1f, spec)
    }
}

@Composable
private fun shown(on: Boolean, spatial: Boolean = true): () -> Float {
    val motion = MaterialTheme.motionScheme
    val value by animateFloatAsState(if (on) 1f else 0f, if (spatial) motion.defaultSpatialSpec() else motion.defaultEffectsSpec())
    return { value }
}

@Composable
private fun Phone(look: GpLook, flow: GpFlow, room: ImageBitmap) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(scheme.surface)) {
        Image(room, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, filterQuality = FilterQuality.Medium)
        when (look) {
            GpLook.Current -> CurrentLook(flow)
            GpLook.Sheet -> SheetLook(flow)
            GpLook.Split -> SplitLook(flow)
            GpLook.Grow -> GrowLook(flow, GpGrowStyle(refined = false))
            GpLook.Full -> FullLook(flow)
            GpLook.GrowRefined -> GrowLook(flow, GpGrowStyle(refined = true))
            GpLook.GrowTall, GpLook.GrowTallSmooth -> GrowLook(flow, GpGrowStyle(refined = true, share = GP_GROW_TALL_SHARE))
            GpLook.GrowAbove -> GrowLook(flow, GpGrowStyle(refined = true, share = GP_GROW_TALL_SHARE, gridAbove = true))
        }
        FlightDriver(flow, settles = look.round >= 3)
    }
}

@Composable
private fun BoxScope.Scrim(level: () -> Float, max: Float = GP_SCRIM) {
    val color = MaterialTheme.colorScheme.surfaceContainerLowest
    Box(Modifier.matchParentSize().graphicsLayer { alpha = level() * max }.background(color))
}

@Composable
private fun BoxScope.MenuAtBottom(flow: GpFlow, visible: () -> Float) {
    Box(
        Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 40.dp)
            .graphicsLayer {
                alpha = visible()
                translationY = (1f - visible()) * 24.dp.toPx()
            }
            .shadow(6.dp, GpPanelShape).background(MaterialTheme.colorScheme.surfaceContainerHigh, GpPanelShape).padding(12.dp),
    ) { MenuPanel(flow) }
}

// The send step as shipped: preview in the free space, rooms and Send at the bottom, rising in.
@Composable
private fun BoxScope.FullSend(flow: GpFlow, controls: () -> Float) {
    Column(Modifier.matchParentSize().padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 32.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { PreviewSlot(flow) }
        SendControls(
            flow,
            Modifier.padding(top = 24.dp).graphicsLayer {
                alpha = controls()
                translationY = (1f - controls()) * 32.dp.toPx()
            },
        )
    }
}

// 0: the system picker is its own activity; it slides away, then the send step fades and scales in, the picture shows up in place.
@Composable
private fun BoxScope.CurrentLook(flow: GpFlow) {
    val step = flow.step
    val menu = shown(step == GpStep.Menu)
    val sheetOn by animateFloatAsState(if (step == GpStep.Picker) 1f else 0f, tween(350))
    val send by animateFloatAsState(if (step == GpStep.Send) 1f else 0f, tween(300, delayMillis = if (step == GpStep.Send) 320 else 0))
    Scrim({ maxOf(sheetOn * 0.5f, send) }, max = if (step == GpStep.Send) GP_SCRIM else 1f)
    MenuAtBottom(flow, menu)
    if (send > 0f) FullSend(flow) { send }
    LaunchedEffect(step) { if (step == GpStep.Send) flow.flight.snapTo(1f) }
    if (step == GpStep.Send) PreviewFlight(flow) { send }
    if (sheetOn > 0f) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.66f)
                .graphicsLayer { translationY = (1f - sheetOn) * size.height }
                .clip(GpSheetShape).background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Handle()
            SystemPicker(flow, expanded = true)
        }
    }
}

@Composable
private fun Handle(modifier: Modifier = Modifier) {
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp).then(modifier), contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)))
    }
}

// A: our half sheet over the room, the picker collapsed inside it; a tap sends the sheet down while the picture flies into the send step.
@Composable
private fun BoxScope.SheetLook(flow: GpFlow) {
    val step = flow.step
    val menu = shown(step == GpStep.Menu)
    val sheet = shown(step == GpStep.Picker)
    val dim = shown(step != GpStep.Menu, spatial = false)
    val send = shown(step == GpStep.Send)
    Scrim({ dim() * (0.45f + 0.55f * (1f - sheet()).coerceIn(0f, 1f) * if (step == GpStep.Send) 1f else 0f) })
    MenuAtBottom(flow, menu)
    if (step == GpStep.Send) FullSend(flow, send)
    Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(GP_SHEET_SHARE)
            .graphicsLayer {
                translationY = (1f - sheet()) * size.height
                alpha = if (sheet() <= 0.001f) 0f else 1f
            }
            .shadow(6.dp, GpSheetShape).clip(GpSheetShape).background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Handle()
        SystemPicker(flow, expanded = false)
    }
    PreviewFlight(flow)
}

// B: one screen. The preview sits on top and waits for a pick; the picker fills the lower half; the rooms and Send rise over the picker,
// which stays live above them, so another tap swaps the picture.
@Composable
private fun BoxScope.SplitLook(flow: GpFlow) {
    val step = flow.step
    val scheme = MaterialTheme.colorScheme
    val menu = shown(step == GpStep.Menu)
    val page = shown(step != GpStep.Menu)
    val send = shown(step == GpStep.Send)
    MenuAtBottom(flow, menu)
    Box(
        Modifier.matchParentSize().graphicsLayer {
            alpha = page().coerceIn(0f, 1f)
            translationY = (1f - page()) * 48.dp.toPx()
        }.background(scheme.surface),
    ) {
        Column(Modifier.matchParentSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 16.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Symbol("close") }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.heightIn(max = GpPreviewMax).aspectRatio(GP_PREVIEW_ASPECT, matchHeightConstraintsFirst = true)
                            .graphicsLayer { alpha = 1f - send().coerceIn(0f, 1f) }
                            .clip(RoundedCornerShape(GpPreviewCorner)).background(scheme.surfaceContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Symbol("add_photo_alternate", size = 32.dp, tint = scheme.onSurfaceVariant)
                            Text("Pick a photo or a video", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                    PreviewSlot(flow)
                }
            }
            SystemPicker(flow, expanded = false, modifier = Modifier.fillMaxWidth().fillMaxHeight(GP_SPLIT_PICKER_SHARE).clip(GpSheetShape))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - send()) * size.height
                    alpha = if (send() <= 0.001f) 0f else 1f
                }
                .shadow(8.dp, GpSheetShape).background(scheme.surfaceContainerHigh, GpSheetShape)
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 32.dp),
        ) { SendControls(flow) }
    }
    PreviewFlight(flow)
}

// C: the post menu grows upward with the picker under its tiles; a tap turns the same panel into the send sheet.
@Composable
private fun BoxScope.GrowLook(flow: GpFlow, style: GpGrowStyle) {
    val step = flow.step
    val scheme = MaterialTheme.colorScheme
    val dim = shown(step != GpStep.Menu, spatial = false)
    val grid = shown(step == GpStep.Picker || style.refined && step == GpStep.Menu, spatial = false)
    val send = shown(step == GpStep.Send)
    val menuHeight = GpTileHeight + 24.dp
    val target = when (step) {
        GpStep.Menu -> 0f
        GpStep.Picker -> 1f
        GpStep.Send -> 2f
    }
    val growSpec = if (style.refined) MotionScheme.standard().defaultSpatialSpec<Float>() else MaterialTheme.motionScheme.defaultSpatialSpec()
    val grow by animateFloatAsState(target, growSpec)
    Scrim({ dim() * 0.6f })
    Box(Modifier.matchParentSize().padding(start = 12.dp, end = 12.dp, bottom = 28.dp)) {
        val fullDp = (GP_HEIGHT_DP - 28 - 48).dp
        val pickerDp = fullDp * style.share
        val sendDp = fullDp * 0.86f
        val height = if (grow <= 1f) lerp(menuHeight, pickerDp, grow) else lerp(pickerDp, sendDp, grow - 1f)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height)
                .shadow(6.dp, GpPanelShape).clip(GpPanelShape).background(scheme.surfaceContainerHigh),
        ) {
            Column(Modifier.matchParentSize().graphicsLayer { alpha = 1f - send().coerceIn(0f, 1f) }) {
                val tiles = @Composable { MenuPanel(flow, Modifier.padding(12.dp), galleryOn = step != GpStep.Menu) }
                val gridShape = if (style.refined) GpGridShape else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                val sinkDp = if (style.gridAbove) (-48).dp else 48.dp
                if (!style.gridAbove) tiles()
                SystemPicker(
                    flow,
                    expanded = false,
                    modifier = Modifier.padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = if (style.gridAbove) 12.dp else 0.dp,
                        bottom = if (style.refined && !style.gridAbove) 12.dp else 0.dp,
                    ).weight(1f).fillMaxWidth()
                        .graphicsLayer {
                            alpha = grid()
                            if (style.refined) translationY = send().coerceIn(0f, 1f) * sinkDp.toPx()
                        }.clip(gridShape),
                )
                if (style.gridAbove) tiles()
            }
            if (step == GpStep.Send) {
                Column(
                    Modifier.matchParentSize().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val previewAt = if (style.refined) Alignment.Center else Alignment.TopCenter
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = previewAt) { PreviewSlot(flow) }
                    SendControls(
                        flow,
                        Modifier.graphicsLayer {
                            alpha = send().coerceIn(0f, 1f)
                            translationY = (1f - send()) * 32.dp.toPx()
                        },
                    )
                }
            }
        }
    }
    PreviewFlight(flow)
}

// D: a full page, our close and title over the expanded picker; on a tap the grid sinks and fades, the page stays as the send step's ground.
@Composable
private fun BoxScope.FullLook(flow: GpFlow) {
    val step = flow.step
    val scheme = MaterialTheme.colorScheme
    val menu = shown(step == GpStep.Menu)
    val page = shown(step != GpStep.Menu)
    val grid = shown(step == GpStep.Picker)
    val send = shown(step == GpStep.Send)
    MenuAtBottom(flow, menu)
    Box(
        Modifier.matchParentSize().graphicsLayer {
            alpha = page().coerceIn(0f, 1f)
            translationY = (1f - page()) * 48.dp.toPx()
        }.background(scheme.surfaceContainerLow),
    ) {
        Column(
            Modifier.matchParentSize().graphicsLayer {
                alpha = grid().coerceIn(0f, 1f)
                translationY = (1f - grid()) * 64.dp.toPx()
            },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 16.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Symbol("close") }
                Text("Gallery", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
            }
            SystemPicker(flow, expanded = true, modifier = Modifier.weight(1f))
        }
        if (step == GpStep.Send) FullSend(flow, send)
    }
    PreviewFlight(flow)
}

class GalleryPickerMockups {
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    private fun scene(look: GpLook, flow: GpFlow, dark: Boolean): ImageComposeScene {
        val room = gpRoom(dark)
        return ImageComposeScene((GP_WIDTH_DP * GP_SCALE).toInt(), (GP_HEIGHT_DP * GP_SCALE).toInt(), Density(GP_SCALE)) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = dark)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        Phone(look, flow, room)
                    }
                }
            }
        }
    }

    @Test
    fun stills() {
        GpLook.entries.filter { it.round == GP_ROUND }.forEach { look ->
            listOf(GpStep.Picker, GpStep.Send).forEach { step ->
                listOf(true, false).forEach { dark ->
                    val flow = GpFlow(step)
                    scene(look, flow, dark).use { scene ->
                        saveMockup("$GP_DIR/${look.file}-${step.name.lowercase()}-${if (dark) "dark" else "light"}", scene.settle())
                    }
                }
            }
        }
    }

    // Room with the menu, the picker opens at 0.4 s, the fifth cell at 1.6 s; `<look>.mp4` and `<look>-slow.mp4` (3x).
    @Test
    fun flows() {
        GpLook.entries.filter { it.round == GP_ROUND }.forEach { look ->
            listOf(1, 3).forEach { slowdown ->
                val flow = GpFlow(GpStep.Menu)
                scene(look, flow, dark = true).use { scene ->
                    scene.settle()
                    var opened = false
                    var picked = false
                    val name = "$GP_DIR/${look.file}${if (slowdown > 1) "-slow" else ""}"
                    saveVideo(name, scene, GP_FLOW_MS, slowdown) { ms ->
                        if (!opened && ms >= GP_OPEN_AT_MS) {
                            opened = true
                            flow.step = GpStep.Picker
                        }
                        if (!picked && ms >= GP_PICK_AT_MS) {
                            picked = true
                            val cell = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "cell-$GP_PICK" } ?: error("no cell $GP_PICK")
                            scene.sendPointerEvent(PointerEventType.Press, cell.center, type = PointerType.Touch)
                            scene.sendPointerEvent(PointerEventType.Release, cell.center, type = PointerType.Touch)
                        }
                    }
                }
            }
        }
    }
}
