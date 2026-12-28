package app.fresence.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.steam.stale
import app.fresence.model.AppModel
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.Shell
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Energy
import app.fresence.ui.platform.EnergyUsage
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.ui.report.MemorySentReports
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.withEventThreadHeld
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Instant

private const val MAX_SIDE_PX = 900f
private const val FRAME_NS = 50_000_000L
private const val SETTLE_FRAMES = 24
private const val EDGE_TOLERANCE_DP = 1f
private const val OVERLAP_TOLERANCE_DP = 2f
private const val MAX_EMPTY_BAND_DP = 160f
private const val COMPACT_WIDTH_DP = 600
private const val BACKGROUND_TOLERANCE = 8
private const val TOP_BAR_DP = 64
private const val BOTTOM_STRIP_DP = 96
private const val MIN_BLOCK_WIDTH_DP = 96
private const val DESKTOP_WIDTH_DP = 840
private const val MAX_CONTROL_WIDTH_DP = 560f

// An entry that no longer breaks fails the run.
private val KnownWideControls = mapOf(
    "hidden" to "Word or app",
)

private val Now = Instant.parse("2026-09-30T14:00:00Z")
private val Renders = File("../../../unsynced/app/screen-sizes")
private const val CHECKS_FILE = "checks.json"
private const val CHECKS_LOCK = "checks.lock"
private val RenderAll = System.getenv("SCREEN_SIZES_ALL") != null

internal class WindowSize(val name: String, val width: Int, val height: Int, val phone: Boolean = false)

private val PhonePortraits = listOf(WindowSize("phone-320x568", 320, 568, phone = true), WindowSize("phone-412x915", 412, 915, phone = true))

@Suppress("ktlint:standard:max-line-length")
private val PhoneLandscapeAndFoldable =
    listOf(WindowSize("phone-landscape-915x412", 915, 412, phone = true), WindowSize("foldable-673x841", 673, 841, phone = true))
private val Tablets = listOf(WindowSize("tablet-800x1280", 800, 1280, phone = true), WindowSize("tablet-1280x800", 1280, 800, phone = true))
private val SmallWindows = listOf(WindowSize("window-400x500", 400, 500), WindowSize("window-800x600", 800, 600))
private val Laptops = listOf(WindowSize("laptop-1366x768", 1366, 768), WindowSize("desktop-1920x1080", 1920, 1080))
private val WideDesktops = listOf(WindowSize("desktop-2560x1440", 2560, 1440), WindowSize("ultrawide-3440x1440", 3440, 1440))
private val Sizes = PhonePortraits + PhoneLandscapeAndFoldable + Tablets + SmallWindows + Laptops + WideDesktops

private val PinnedToTheWindowBottom = mapOf("editor" to "Choose a pack")

private sealed interface Tap {
    class Text(val text: String) : Tap
    class Described(val description: String) : Tap
    class Input(val text: String) : Tap
}

private class Route(val name: String, val model: AppModel, val steps: List<Tap> = emptyList(), val incoming: IncomingLink? = null, val phone: Boolean? = null)

private fun texts(vararg texts: String) = texts.map { Tap.Text(it) }

private val Linked = sampleModel(Now)
private val Unlinked = AppModel.initial(Config())
private val Invite = IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 2, "Lisbon trip", "Maya"))
private val Settings = Tap.Described("Settings")

private val Routes = listOf(
    Route("first-launch", Unlinked),
    Route("rename", Unlinked, listOf(Tap.Described("Change name"))),
    Route("invite", Linked, incoming = Invite),
    Route("linking", AppModel.initial(Config(linking = true))),
    Route("room", Linked),
    Route("settings", Linked, listOf(Settings)),
    Route("editor", Linked),
    Route("packs", Linked),
    Route("devices", Linked, listOf(Settings) + texts("Devices")),
    Route("room-page", Linked, texts("Friends", "Members")),
    Route("profile", Linked, listOf(Settings) + texts("Nika")),
    Route("advanced", Linked, listOf(Settings) + texts("Advanced")),
    Route("hidden", Linked, listOf(Settings) + texts("Advanced", "Hidden"), phone = false),
    Route("friends-see", Linked, listOf(Settings) + texts("Advanced", "What friends see"), phone = true),
    Route("lifetimes", Linked, listOf(Settings) + texts("Photos and clips")),
    Route("view", Linked, listOf(Settings) + texts("Advanced", "View and gestures"), phone = true),
    Route("about", Linked, listOf(Settings) + texts("About Fresence")),
    Route("security", Linked, listOf(Settings) + texts("About Fresence", "Security and encryption")),
    Route("energy", Linked, listOf(Settings) + texts("About Fresence", "Battery and network"), phone = true),
    Route("reports", Linked, listOf(Settings) + texts("About Fresence", "My reports")),
    Route("licenses", Linked, listOf(Settings) + texts("About Fresence", "Open source licenses")),
)

private class SizedPlatform(phone: Boolean) : Platform by DesktopPlatform() {
    override val sentReports = MemorySentReports()
    override val qrScanner: QrScanner? = if (phone) NoScanner else null
    override val energy: Energy? = if (phone) RestrictedBattery else null
    override val dynamicColors = object : DynamicColors {
        @Composable
        override fun scheme(dark: Boolean): ColorScheme = fallbackColorScheme(dark = true)
    }
}

private object RestrictedBattery : Energy {
    override fun usage() = EnergyUsage(batteryUnrestricted = false, traffic = null, vendorAutostart = true)

    override fun requestUnrestrictedBattery() = Unit

    override fun openVendorAutostart() = Unit

    override fun openBatteryUsage() = Unit
}

private object NoScanner : QrScanner {
    override suspend fun scan(): String? = null

    @Composable
    override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) {
        LaunchedEffect(onUnavailable) { onUnavailable() }
    }
}

private enum class Check { OUTSIDE_WINDOW, OVERLAP, EMPTY_BAND, NO_TEXT, UNREACHABLE, WIDE_CONTROL }

private class Problem(val check: Check, val message: String)

private class Failure(val screen: String, val size: String, val problem: Problem) {
    override fun toString() = "$screen at $size: ${problem.message}"
}

private fun headCommit(): String? = runCatching {
    ProcessBuilder("git", "rev-parse", "HEAD").start().inputStream.bufferedReader().readText().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() }

private fun writeChecks(sizes: List<WindowSize>, failures: List<Failure>) {
    Renders.mkdirs()
    val file = File(Renders, CHECKS_FILE)
    FileChannel.open(File(Renders, CHECKS_LOCK).toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
        channel.lock().use {
            val othersChecked = Sizes.map { it.name } - sizes.map { it.name }.toSet()
            val kept = runCatching { Json.parseToJsonElement(file.readText()).jsonObject.getValue("failures").jsonArray }.getOrDefault(JsonArray(emptyList()))
                .filter { it.jsonObject["size"]?.jsonPrimitive?.content in othersChecked }
            val summary = buildJsonObject {
                put("time", JsonPrimitive(Clock.System.now().toString()))
                headCommit()?.let { put("head", JsonPrimitive(it)) }
                put(
                    "failures",
                    JsonArray(
                        kept + failures.map { failure ->
                            buildJsonObject {
                                put("screen", JsonPrimitive(failure.screen))
                                put("size", JsonPrimitive(failure.size))
                                put("check", JsonPrimitive(failure.problem.check.name.lowercase()))
                                put("message", JsonPrimitive(failure.problem.message))
                            }
                        },
                    ),
                )
            }
            file.writeText(summary.toString())
        }
    }
}

private class Placed(val text: String, val bounds: Rect, val scrollsSideways: Boolean, val layer: Int, val scrolls: Boolean)

// ImageComposeScene runs effects on Dispatchers.Unconfined by default, so a delay or an image load resumes them on a
// background thread while the test thread renders or closes the scene; queued here, they run on the test thread.
private class TestThreadDispatcher : CoroutineDispatcher() {
    private val queue = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.add(block)
    }

    fun runQueued() {
        while (true) (queue.poll() ?: return).run()
    }
}

private class Screen(route: Route, val size: WindowSize, private val effects: TestThreadDispatcher) {
    val scale = minOf(1f, MAX_SIDE_PX / maxOf(size.width, size.height))
    val scene = run {
        val platform = SizedPlatform(size.phone)
        val clock = DemoClock(Now)
        val agent = SampleAgent(clock, route.model)
        val incoming = route.incoming?.let { flowOf(it) } ?: flowOf<IncomingLink>()
        ImageComposeScene((size.width * scale).toInt(), (size.height * scale).toInt(), Density(scale), coroutineContext = effects) {
            val actions = rememberCoroutineScope()
            if (route.name == "editor" || route.name == "packs") {
                val editor = remember { EditorState(agent, platform.builtinSources, null) }
                app.fresence.uikit.theme.FresenceTheme(platform.dynamicColors) {
                    CompositionLocalProvider(
                        LocalRunner provides rememberRunner(actions),
                        LocalNow provides remember { mutableStateOf(Now) },
                        LocalZone provides TimeZone.UTC,
                    ) {
                        CardEditor(editor, platform, onBack = {}, startBrowsing = route.name == "packs")
                    }
                }
            } else {
                val state = remember { AppState(agent, "test", actions) {} }
                Shell(state, platform, actions, computer = !size.phone, clock = clock, links = incoming)
            }
        }
    }
    var frame = 0
        private set
    var unreachable: Tap? = null

    fun close() {
        scene.close()
        effects.runQueued()
    }

    fun renderFrames() = withoutPixels(scene) {
        repeat(SETTLE_FRAMES) {
            effects.runQueued()
            scene.render((frame++) * FRAME_NS).close()
        }
    }
}

private val sceneSurface = ImageComposeScene::class.java.getDeclaredField("surface").apply { isAccessible = true }
private val blankSurface by lazy { Surface.makeRasterN32Premul(1, 1) }

private fun withoutPixels(scene: ImageComposeScene, frames: () -> Unit) {
    val real = sceneSurface.get(scene)
    sceneSurface.set(scene, blankSurface)
    try {
        frames()
    } finally {
        sceneSurface.set(scene, real)
    }
}

abstract class ScreenSizesTest internal constructor(private val sizes: List<WindowSize>) {
    private val effects = TestThreadDispatcher()

    @BeforeTest
    fun keepMainOnTheTestThread() = Dispatchers.setMain(effects)

    @AfterTest
    fun giveMainBack() = Dispatchers.resetMain()

    class PhonePortrait : ScreenSizesTest(PhonePortraits)

    class PhoneLandscapeOrFoldable : ScreenSizesTest(PhoneLandscapeAndFoldable)

    class Tablet : ScreenSizesTest(Tablets)

    class SmallWindow : ScreenSizesTest(SmallWindows)

    class Laptop : ScreenSizesTest(Laptops)

    class WideDesktop : ScreenSizesTest(WideDesktops)

    @Test
    fun everyScreenFitsEveryWindow() {
        val problems = withEventThreadHeld { Routes.flatMap(::check) }
        writeChecks(sizes, problems)
        if (problems.isNotEmpty()) fail("Layout breaks, renders in ${Renders.canonicalPath}:\n" + problems.joinToString("\n"))
    }

    private fun check(route: Route): List<Failure> {
        val screens = sizes.filter { route.phone == null || it.phone == route.phone }.map { Screen(route, it, effects) }
        try {
            settle(screens)
            route.steps.forEach { tap ->
                val opened = screens.filter { screen -> screen.unreachable == null && screen.scene.click(tap).also { if (!it) screen.unreachable = tap } }
                if (opened.isNotEmpty()) settle(opened)
            }
            return screens.flatMap { screen -> problemsOf(route, screen) }
        } finally {
            screens.forEach { it.close() }
        }
    }

    private fun settle(screens: List<Screen>) {
        screens.forEach { it.renderFrames() }
        screens.forEach { it.renderFrames() }
    }

    private fun problemsOf(route: Route, screen: Screen): List<Failure> = screen.scene.render(screen.frame * FRAME_NS).use { image ->
        val unreachable = screen.unreachable
        val problems = if (unreachable != null) {
            listOf(Problem(Check.UNREACHABLE, "nothing to open by ${unreachable.label}"))
        } else {
            problemsIn(route, screen.scene.placedTexts(screen.scale), image, screen.scale, screen.size) + wideControls(route, screen)
        }
        if (problems.isNotEmpty() || RenderAll) {
            Renders.mkdirs()
            image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                File(Renders, "${route.name}-${screen.size.name}.png").writeBytes(data.bytes)
            }
        }
        problems.map { Failure(route.name, screen.size.name, it) }
    }

    private fun wideControls(route: Route, screen: Screen): List<Problem> {
        if (screen.size.phone || screen.size.width < DESKTOP_WIDTH_DP) return emptyList()
        val wide = screen.scene.layers().flatten().filter { it.isControl() }.mapNotNull { node ->
            val width = node.boundsInRoot.width / screen.scale
            if (width <= MAX_CONTROL_WIDTH_DP) null else (node.label() ?: "a control") to width
        }
        val known = KnownWideControls[route.name]
        val stale = known != null && wide.none { it.first == known }
        return wide.filter { it.first != known }.map { (name, width) -> Problem(Check.WIDE_CONTROL, "\"$name\" is ${width.toInt()} dp wide") } +
            listOfNotNull(Problem(Check.WIDE_CONTROL, "\"$known\" fits now, drop it from KnownWideControls").takeIf { stale })
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun problemsIn(route: Route, texts: List<Placed>, image: Image, scale: Float, size: WindowSize): List<Problem> {
        val problems = mutableListOf<Problem>()
        if (texts.isEmpty()) return listOf(Problem(Check.NO_TEXT, "no text on screen"))
        for (text in texts) {
            val b = text.bounds
            val outside = b.left < -EDGE_TOLERANCE_DP || b.right > size.width + EDGE_TOLERANCE_DP || b.top < -EDGE_TOLERANCE_DP
            if (outside && !text.scrollsSideways) problems += Problem(Check.OUTSIDE_WINDOW, "\"${text.text}\" leaves the window at $b")
        }
        texts.forEachIndexed { i, a ->
            texts.drop(i + 1).filter { it.layer == a.layer && it.scrolls == a.scrolls }.forEach { b ->
                val overlap = a.bounds.intersect(b.bounds)
                if (overlap.width > OVERLAP_TOLERANCE_DP &&
                    overlap.height > OVERLAP_TOLERANCE_DP
                ) {
                    problems += Problem(Check.OVERLAP, "\"${a.text}\" overlaps \"${b.text}\"")
                }
            }
        }
        if (size.width >= COMPACT_WIDTH_DP) {
            val (from, to) = largestEmptyBand(image, scale, texts.aboveThePinnedStrip(route, size)) ?: (0 to 0)
            if ((to - from) / scale >
                MAX_EMPTY_BAND_DP
            ) {
                problems +=
                    Problem(Check.EMPTY_BAND, "content splits with an empty band from ${(from / scale).toInt()} to ${(to / scale).toInt()} dp")
            }
        }
        return problems
    }
}

private fun List<Placed>.aboveThePinnedStrip(route: Route, size: WindowSize): List<Placed> {
    val pinned = PinnedToTheWindowBottom[route.name] ?: return this
    val strip = firstOrNull { it.text == pinned && it.bounds.bottom > size.height - BOTTOM_STRIP_DP } ?: return this
    return filter { it.bounds.bottom <= strip.bounds.top }
}

private fun largestEmptyBand(image: Image, scale: Float, texts: List<Placed>): Pair<Int, Int>? = Bitmap.makeFromImage(image).use { bitmap ->
    val background = bitmap.getColor(0, bitmap.height / 2)
    val barPx = (TOP_BAR_DP * scale).toInt()
    val contentTop = (texts.minOf { it.bounds.top } * scale).toInt()
    val contentBottom = (texts.maxOf { it.bounds.bottom } * scale).toInt()
    val minExtentPx = MIN_BLOCK_WIDTH_DP * scale
    val filled = BooleanArray(bitmap.height)
    for (y in maxOf(barPx, contentTop)..minOf(contentBottom, bitmap.height - 1)) {
        var first = -1
        for (x in 0 until bitmap.width) {
            if (near(bitmap.getColor(x, y), background)) continue
            if (first < 0) first = x
            if (x - first >= minExtentPx) {
                filled[y] = true
                break
            }
        }
    }
    val first = filled.indexOfFirst { it }.takeIf { it >= 0 } ?: return null
    val last = filled.indexOfLast { it }
    var largest: Pair<Int, Int>? = null
    var start = -1
    for (y in first..last) {
        if (!filled[y] && start < 0) start = y
        if (filled[y] && start >= 0) {
            if (largest == null || y - start > largest.second - largest.first) largest = start to y
            start = -1
        }
    }
    largest
}

private fun near(a: Int, b: Int): Boolean =
    listOf(0, 8, 16).all { shift -> kotlin.math.abs((a shr shift and 0xFF) - (b shr shift and 0xFF)) <= BACKGROUND_TOLERANCE }

private fun ImageComposeScene.layers(shownOnly: Boolean = true): List<List<SemanticsNode>> {
    val owners = semanticsOwners.map { it.unmergedRootSemanticsNode.withDescendants(shownOnly) }
    val dialog = owners.flatten().lastOrNull { SemanticsProperties.IsDialog in it.config }
    if (dialog != null) return listOf(dialog.withDescendants(shownOnly))
    val pane = owners.flatten().lastOrNull { SemanticsProperties.PaneTitle in it.config } ?: return owners
    val inPane = pane.withDescendants(shownOnly)
    val ids = inPane.mapTo(HashSet()) { it.id }
    val uncovered = owners.flatten().filter { it.id !in ids && !it.boundsInRoot.overlaps(pane.boundsInRoot) }
    return listOf(uncovered, inPane)
}

// Taps reach hidden actions too: some routes open through a button of a closed menu.
private fun ImageComposeScene.nodes(): List<SemanticsNode> = layers(shownOnly = false).flatten()

// The unmerged tree keeps what a node clears; a covered page clears its whole subtree and names nothing in its place.
private fun SemanticsNode.withDescendants(shownOnly: Boolean): List<SemanticsNode> = when {
    !layoutInfo.isPlaced -> emptyList()
    shownOnly && hidesItsPage() -> listOf(this)
    else -> listOf(this) + children.flatMap { it.withDescendants(shownOnly) }
}

private fun SemanticsNode.hidesItsPage() = config.isClearingSemantics &&
    listOf(SemanticsProperties.Text, SemanticsProperties.ContentDescription, SemanticsActions.OnClick).none { it in config }

private fun SemanticsNode.isControl() =
    config.getOrNull(SemanticsProperties.Role) in setOf(Role.Button, Role.Checkbox, Role.Switch, Role.RadioButton, Role.DropdownList) ||
        SemanticsActions.SetText in config

private fun SemanticsNode.label(): String? = (listOf(this) + children).firstNotNullOfOrNull { node ->
    node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")?.takeIf { it.isNotBlank() }
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
}

private fun ImageComposeScene.placedTexts(scale: Float): List<Placed> =
    layers().flatMapIndexed { layer, nodes -> nodes.mapNotNull { placed(it, scale, layer) } }

private fun placed(node: SemanticsNode, scale: Float, layer: Int): Placed? {
    val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")?.takeIf { it.isNotBlank() } ?: return null
    val px = node.boundsInRoot
    if (px.isEmpty) return null
    val ancestors = generateSequence(node.parent) { it.parent }
    val scrollsSideways = ancestors.any { SemanticsProperties.HorizontalScrollAxisRange in it.config }
    val scrolls = ancestors.any { SemanticsProperties.VerticalScrollAxisRange in it.config }
    return Placed(text, Rect(px.left / scale, px.top / scale, px.right / scale, px.bottom / scale), scrollsSideways, layer, scrolls)
}

private fun ImageComposeScene.click(tap: Tap): Boolean {
    val target = nodes().firstOrNull { node ->
        when (tap) {
            is Tap.Text -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == tap.text } == true
            is Tap.Described -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(tap.description) == true
            is Tap.Input -> SemanticsActions.SetText in node.config
        }
    } ?: return false
    if (tap is Tap.Input) return target.config[SemanticsActions.SetText].action?.invoke(androidx.compose.ui.text.AnnotatedString(tap.text)) == true
    val clickable = generateSequence(target) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config } ?: return false
    return clickable.config[SemanticsActions.OnClick].action?.invoke() == true
}

private val Tap.label get() = when (this) {
    is Tap.Text -> "\"$text\""
    is Tap.Described -> "[$description]"
    is Tap.Input -> "input \"$text\""
}
