package app.fresence.desktop.journey

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.IntSize
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.client.CoreGraph
import app.fresence.client.RecordingLog
import app.fresence.client.memoryDir
import app.fresence.demo.DemoClock
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.DesktopSources
import app.fresence.desktop.MainContent
import app.fresence.desktop.MediaSource
import app.fresence.desktop.SystemSource
import app.fresence.desktop.WindowMediaIntake
import app.fresence.desktop.accessories.DesktopAccessories
import app.fresence.desktop.droppedFiles
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.hostDevice
import app.fresence.desktop.linux.PoweredMice
import app.fresence.desktop.start.StartReveal
import app.fresence.desktop.testDesktopCore
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Connection
import app.fresence.model.shell.ShellHost
import app.fresence.ui.app.AppState
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.Shell
import app.fresence.ui.app.incomingLinkOf
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.SentReportsFile
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.report.SentReports
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.captureWindow
import app.fresence.uikit.clipEntryOf
import app.fresence.uikit.isClipped
import app.fresence.uikit.plainText
import app.fresence.uikit.textLayout
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.Battery
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal val ComputerWindow = IntSize(1280, 800)
internal val PhoneWindow = IntSize(411, 891)
private val ENGINE_TIMEOUT = 30.seconds
private const val SETTLED_FRAMES = 20
private val MAIN_ANSWER = 2.seconds

internal class SavedFile(val name: String, val text: String)

@OptIn(ExperimentalTestApi::class)
internal class Device(private val spec: DeviceSpec, private val journey: Journey, private val window: SkikoComposeUiTest, val origin: String) {
    val log = RecordingLog(spec.name)
    private val network = DeviceNetwork()
    private val days = PassingDays()
    val lens = JourneyLens()
    private val storage = memoryDir("fresence-journey").toPath()
    private val buildBroken = AtomicBoolean()
    private var everBroken = false
    private val built = AtomicInteger()
    val builds get() = built.get()
    val unexpectedErrors get() = log.errors.filterNot { everBroken && it == "desktop_start_failed" }
    private var scope = CheckedScope()
    private var mouse = opensTheMouse()
    private var core = newCore()
    private var running by mutableStateOf<DesktopCore?>(null)
    private var composedClient: Int? = null
    private var mustStayQuiet = false
    private val camera = Camera()
    private val clipboard = OwnClipboard()
    private val links = Channel<IncomingLink>(Channel.UNLIMITED)
    private val openedLinks = links.receiveAsFlow()
    val clock: Clock = object : Clock {
        private val beforeTheFirstSync = DemoClock()

        override fun now() = core.client.value?.core?.model?.value?.syncedAt ?: beforeTheFirstSync.now()
    }
    private var chosenFile: String? = null
    val saved = mutableListOf<SavedFile>()
    var savesFiles = true
    var saveChooser: CompletableDeferred<Unit>? = null
    var shell: ShellHost? = null
    private var desktop = DesktopPlatform(accessories = mouse)
    private var platform = platformOver(desktop)

    private fun opensTheMouse() = spec.powerSupply?.let { DesktopAccessories.of(storage, log, nearby = PoweredMice(it)::read) }

    private fun platformOver(desktop: DesktopPlatform): Platform {
        val chooser = ChooserPlatform(desktop, { shell }, { chosenFile }) { name, bytes ->
            saveChooser?.await()
            if (savesFiles) saved += SavedFile(name, bytes.decodeToString())
            savesFiles
        }
        val computer = spec.reportsFailedStartsTo?.let { ReportingPlatform(chooser, it, storage.resolve("sent-reports.json")) } ?: chooser
        spec.camera?.elapsed = { window.mainClock.currentTime.milliseconds }
        return if (spec.phone) PhonePlatform(computer, camera, spec.headphones, spec.camera, lens) else computer
    }

    fun putsAFingerOn(target: SemanticsMatcher, unmerged: Boolean, finger: Int = 0) {
        awaitSettled(target.description, target, unmerged)
        val at = window.onNode(target, unmerged).fetchSemanticsNode().boundsInRoot.center
        window.onNode(isRoot()).performTouchInput { down(finger, at) }
    }

    fun liftsTheFinger(finger: Int = 0) {
        window.onNode(isRoot()).performTouchInput { up(finger) }
    }

    fun passes(time: Duration) = window.mainClock.advanceTimeBy(time.inWholeMilliseconds)

    fun drops(vararg files: String) = step("drops ${files.size} files on the window") {
        val contents = droppedFiles(files.map(::File))
        window.runOnUiThread { WindowMediaIntake(desktop, LogReports { clock.now() }, scope).drop(contents) }
    }
    private val back = DirectNavigationEventInput()
    var isOpen = false
        private set

    private val agent: Agent get() = checkNotNull(core.client.value) { "$this is not started" }.core
    val model: AppModel get() = agent.model.value

    fun opensTheApp() = step("opens the app") {
        showsTheWindow()
        startsTheCore()
    }

    fun breaksItsBuild() {
        everBroken = true
        buildBroken.set(true)
    }

    fun mendsItsBuild() = buildBroken.set(false)

    fun launchesTheApp() = step("launches the app") {
        if (!isOpen) showsTheWindow()
        runsTheCore()
    }

    fun reachesHome() = step("reaches home") { awaitsHome() }

    private fun showsTheWindow() {
        window.setContent { running?.let { key(it) { Content(it) } } }
        isOpen = true
    }

    fun restartsTheApp() = step("restarts the app") {
        quits()
        startsTheCore()
    }

    fun closesTheApp() = step("closes the app") { quits() }

    fun opensTheAppAgain() = step("opens the app again") { startsTheCore() }

    private fun quits() {
        window.runOnUiThread { running = null }
        composedClient = null
        await("closed app") { texts().isEmpty() }
        core.close()
        scope.finish()
        scope = CheckedScope()
        mouse = opensTheMouse()
        desktop = DesktopPlatform(accessories = mouse)
        platform = platformOver(desktop)
        core = newCore()
    }

    val agentFolder get() = storage.resolve("agent")

    private fun newCore() = testDesktopCore(
        storage,
        scope,
        log,
        origin = origin,
        networkSignal = network.signal,
        sources = spec.sensors?.let { DesktopSources(media = it, system = it, accessories = spec.headphones ?: mouse) } ?: sources(),
        agentSearch = journeyAgentSearch(agentFolder),
        graph = CoreGraph(
            wrapStream = days::wrap,
            wrapRoomService = { rooms ->
                check(!buildBroken.get()) { "the journey broke this build" }
                built.incrementAndGet()
                rooms
            },
            tileDrawingGap = { Duration.ZERO },
        ),
        thisDevice = thisDevice(),
    ).also { it.coverLookup.set(false) }

    private fun thisDevice() = when {
        spec.sensors != null -> spec.asItself()

        // A computer with a fake power supply has no battery of its own, whatever the host is.
        spec.powerSupply != null -> hostDevice().copy(kind = DeviceKind.DEVICE_KIND_DESKTOP)

        else -> hostDevice()
    }

    private fun sources() = DesktopSources(
        media = spec.song?.let { song -> MediaSource { _, _, _ -> Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = song) } },
        system = spec.headphones?.let { SystemSource { id -> Element(id = id, battery = Battery(level = 0.8f)).takeIf { id == "battery" } } },
        accessories = spec.headphones ?: mouse,
    )

    private fun startsTheCore() = network.carries {
        runsTheCore()
        awaitsHome()
    }

    private fun runsTheCore() {
        core.start()
        window.runOnUiThread { running = core }
    }

    private fun awaitsHome() {
        await("engine") { core.client.value != null }
        await("account") { model.me?.content?.main_card != null }
        await("first room") { model.rooms.isNotEmpty() }
    }

    @Composable
    private fun Content(running: DesktopCore) {
        val client by running.client.collectAsState()
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(back)
            onDispose { dispatcher.removeInput(back) }
        }
        SideEffect { composedClient = client?.id }
        val app: @Composable () -> Unit = {
            client?.let {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    if (spec.phone) PhoneContent(it.state) else MainContent(it.state, platform, scope, shown = true, links = openedLinks, clock = clock)
                }
            }
        }
        if (spec.reportsFailedStartsTo == null) {
            app()
        } else {
            StartReveal(running, platform, scope, { true }, fallbackColorScheme(false).surface, zoom = 1f, app)
        }
    }

    fun losesTheNetwork() = step("loses the network") {
        network.cut()
        await("lost connection") { model.connection != Connection.Connected }
    }

    fun itsNetworkStallsAfter(bytes: Int) = network.stallsAfter(bytes)

    fun itsStalledNetworkFlowsAgain() = step("gets its stalled network moving again") {
        await("a send stuck half way") { network.stalled }
        network.flows()
    }

    fun getsTheNetworkBack() = step("gets the network back") {
        network.restore()
        await("connection") { model.connection == Connection.Connected }
    }

    fun hasASlowNetwork() = step("has a slow network") { network.slow() }

    fun livesFor(time: Duration) = step("lives for $time") {
        val until = checkNotNull(model.syncedAt) + time
        days.pass(time)
        await("the time $until") { model.syncedAt?.let { it >= until } == true }
    }

    fun losesTheNetworkForAMomentAsItSends(path: String, action: () -> Unit) = step("loses the network as it sends $path") {
        network.cutWhenItSends(path)
        action()
        await("lost request") { !network.waitsToCut && model.connection != Connection.Connected }
        network.restore()
    }

    fun showsNoNoticeWhile(action: () -> Unit) = onFrames {
        mustStayQuiet = true
        try {
            action()
        } finally {
            mustStayQuiet = false
        }
    }

    fun sees(text: String) = step("sees \"$text\"") { await("\"$text\"") { count(showing(text)) > 0 } }

    fun seesPassing(text: String) = step("sees \"$text\" pass") { onFrames { await("\"$text\"") { count(showing(text)) > 0 } } }

    // A query with auto-advance runs the clock until idle, which outlasts anything on a timer.
    fun onFrames(action: () -> Unit) {
        val before = window.mainClock.autoAdvance
        window.mainClock.autoAdvance = false
        try {
            action()
        } finally {
            window.mainClock.autoAdvance = before
        }
    }

    fun stopsSeeing(text: String) = step("stops seeing \"$text\"") { await("screen without \"$text\"") { count(showing(text)) == 0 } }

    fun <T> step(name: String, action: () -> T): T = journey.step("$this $name", action)

    fun await(what: String, check: () -> Boolean) = journey.await("$what on $this", window, check)

    fun press(button: SemanticsMatcher) {
        val target = button and isEnabled()
        awaitSettled(button.description, target)
        window.onNode(target).performClick()
    }

    fun runsAction(node: SemanticsMatcher, labelled: String) {
        val action = window.onNode(node).fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label.startsWith(labelled) }
        window.runOnUiThread { action.action() }
    }

    fun pressTheFirstOf(buttons: SemanticsMatcher) {
        val target = buttons and isEnabled()
        await(buttons.description) { count(target) > 0 }
        window.onAllNodes(target).onFirst().performClick()
    }

    fun pressTheLastOf(buttons: SemanticsMatcher) {
        val target = buttons and isEnabled()
        await(buttons.description) { count(target) > 0 }
        window.onAllNodes(target).onLast().performClick()
    }

    fun touches(target: SemanticsMatcher, gesture: TouchInjectionScope.() -> Unit) {
        awaitSettled(target.description, target)
        touchesInMotion(target, gesture)
    }

    fun touchesInMotion(target: SemanticsMatcher, gesture: TouchInjectionScope.() -> Unit) {
        window.onNode(target).performTouchInput(gesture)
    }

    fun goesBack() = step("goes back") { window.runOnUiThread { back.backCompleted() } }
    fun hides(target: SemanticsMatcher) = window.onAllNodes(target).fetchSemanticsNodes().none { it.layoutInfo.isPlaced }

    fun centerOf(button: SemanticsMatcher) = boundsOf(button).center

    fun widthOf(button: SemanticsMatcher, unmerged: Boolean = false) = boundsOf(button, unmerged).width

    fun showsWhole(text: SemanticsMatcher): Boolean {
        awaitSettled(text.description, text, true)
        val layout = window.onNode(text, useUnmergedTree = true).fetchSemanticsNode().textLayout() ?: return false
        return layout.lineCount == 1 && !layout.isClipped()
    }

    private fun boundsOf(button: SemanticsMatcher, unmerged: Boolean = false): Rect {
        awaitSettled(button.description, button, unmerged)
        return window.onNode(button, unmerged).fetchSemanticsNode().boundsInRoot
    }

    fun clicksTwice(button: SemanticsMatcher) {
        val target = button and isEnabled()
        awaitSettled(button.description, target)
        onFrames {
            window.onNode(target).performClick()
            if (count(target) == 1) window.onNode(target).performClick()
        }
    }

    fun rightClicks(target: SemanticsMatcher) {
        awaitSettled(target.description, target)
        window.onNode(target).performMouseInput { rightClick() }
    }

    fun rightClicksWithin(part: SemanticsMatcher) {
        awaitSettled(part.description, part)
        window.onNode(part, useUnmergedTree = true).performMouseInput { rightClick() }
    }

    fun scrollsTo(target: SemanticsMatcher) {
        awaitSettled(target.description, target)
        window.onNode(target).performScrollTo()
    }

    fun scrollsToAndPresses(button: SemanticsMatcher) {
        scrollsTo(button)
        press(button)
    }

    fun replacesText(field: SemanticsMatcher, text: String) {
        awaitSettled(field.description, field)
        window.onNode(field).performTextReplacement(text)
    }

    fun submitsText(field: SemanticsMatcher, text: String) {
        replacesText(field, text)
        window.onNode(field).performImeAction()
    }

    fun type(text: String) {
        awaitSettled("text field", hasSetTextAction())
        window.onNode(hasSetTextAction()).performTextReplacement(text)
        awaitSettled("typed text field", hasSetTextAction())
        window.onNode(hasSetTextAction()).performImeAction()
    }

    // With the clock frozen a node may still be on its way, where a click is lost and an action sees the frame before.
    private fun awaitSettled(what: String, target: SemanticsMatcher, unmerged: Boolean = false) {
        var last: Rect? = null
        var still = 0
        await(what) {
            val at = window.onAllNodes(target, unmerged).fetchSemanticsNodes().singleOrNull()?.boundsInWindow
            still = if (at != null && at == last) still + 1 else 0
            last = at
            still >= SETTLED_FRAMES
        }
    }

    fun tags(prefix: String): List<String> = window.onAllNodes(SemanticsMatcher("tag $prefix*") { it.tag().startsWith(prefix) }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.tag().removePrefix(prefix) }

    fun readsTheCodeOf(other: Device): String {
        val held = HeldCamera()
        var code: String? = null
        await("code to read from $other") {
            code = held.look(other.picture())
            code != null
        }
        return checkNotNull(code)
    }

    fun pointsTheCameraAt(other: Device) {
        await("camera") { camera.reader != null }
        val code = readsTheCodeOf(other)
        window.runOnUiThread { camera.reader?.invoke(code) }
    }

    fun opensALinkWithTheCode(code: String) {
        check(!spec.phone) { "$this takes no links: only the desktop content collects them" }
        links.trySend(checkNotNull(incomingLinkOf("$origin/link#$code")) { "$code makes no link of the app" })
    }

    val copied get() = clipboard.text

    fun putsOnTheClipboard(text: String) {
        clipboard.text = text
    }

    fun pastesIntoTheField(tag: String) {
        await("field $tag") { count(hasTestTag(tag)) == 1 }
        window.onNode(hasTestTag(tag)).performTextInput(clipboard.text)
    }

    fun choosesNext(file: String) {
        chosenFile = file
    }

    fun shows(matcher: SemanticsMatcher) = count(matcher) > 0

    fun pressesEnterIn(field: SemanticsMatcher) {
        await(field.description) { count(field) == 1 }
        window.onNode(field).performKeyInput { pressKey(Key.Enter) }
    }

    fun pressesEscapeInTheDialog() = pressesEscapeIn(isDialog())

    fun pressesEscapeIn(layer: SemanticsMatcher) {
        await(layer.description) { count(layer) == 1 }
        window.onNode(layer).performKeyInput { pressKey(Key.Escape) }
    }

    fun <T> engine(action: suspend Agent.() -> T): T = runBlocking { withTimeout(ENGINE_TIMEOUT) { agent.action() } }

    fun drawsNextTo(waiting: ComposeUiTest) {
        if (window === waiting && window.mainClock.autoAdvance) return
        window.mainClock.advanceTimeByFrame()
        if (mustStayQuiet && count(hasTestTag(NOTICE_TAG)) > 0) throw AssertionError("$this shows a notice: ${texts()}")
    }

    fun picture(): BufferedImage = window.captureWindow().toAwtImage()

    fun texts(): List<String> = window.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.filter(String::isNotBlank)

    fun engineState(): String = core.client.value?.core?.model?.value?.let {
        "session=${it.session}, account=${it.me != null}, asked for an account=${it.config.generated_name.isNotEmpty()}, rooms loaded=${it.roomsLoaded}, " +
            "linking=${it.config.linking}, erasing=${it.erasing}, connection=${it.connection}"
    } ?: "no engine"

    fun screenState(): String = window.runWithoutImplicitWait {
        val client = core.client.value
        val nodes = window.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        listOf(
            "core given to the window" to (running === core),
            "client" to client?.id,
            "composed client" to composedClient,
            "stage" to client?.state?.ui?.let { it::class.simpleName },
            "link shown" to client?.state?.linkShown,
            "nodes" to nodes.size,
            "tags" to nodes.map { it.tag() }.filter(String::isNotEmpty),
            "clock" to window.mainClock.currentTime,
            "clock runs" to window.mainClock.autoAdvance,
            "work pending" to window.hasPendingWork(),
            "writes not applied" to Snapshot.current.hasPendingChanges(),
            "apply pending" to Snapshot.isApplyObserverNotificationPending,
            "main answers" to mainAnswers(),
        ).joinToString { (name, value) -> "$name=$value" }
    }

    private fun mainAnswers() = runBlocking { withTimeoutOrNull(MAIN_ANSWER) { withContext(Dispatchers.Main) { true } } } ?: false

    fun close() {
        core.close()
        scope.finish()
        network.close()
    }

    override fun toString() = spec.name

    fun count(matcher: SemanticsMatcher, unmerged: Boolean = false) = window.onAllNodes(matcher, unmerged).fetchSemanticsNodes().size

    fun tops(matcher: SemanticsMatcher) = window.onAllNodes(matcher).fetchSemanticsNodes().map { it.positionInRoot.y }

    @Composable
    private fun PhoneContent(state: AppState) {
        val cards = remember { CardAmbient(FfmpegClipDecoder) }
        CompositionLocalProvider(*LocalCardAmbient providesWithMedia cards) { Shell(state, platform, scope, computer = false, clock = clock) }
    }
}

private fun showing(text: String) = hasText(text, substring = true) or hasContentDescription(text, substring = true)

private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag).orEmpty()

private class PhonePlatform(
    desktop: Platform,
    override val qrScanner: QrScanner,
    override val accessories: Accessories?,
    recorder: ClipRecorder?,
    override val stillCamera: StillCamera,
) : Platform by desktop {
    override val clipRecorder = recorder ?: desktop.clipRecorder
    override val deviceKind = DeviceKind.DEVICE_KIND_PHONE
    override val hasHover = false
    override val hasShortcuts = false
}

private class ReportingPlatform(desktop: Platform, override val feedback: FeedbackChannel, reports: Path) : Platform by desktop {
    override val sentReports: SentReports = SentReportsFile(reports) { throw it }
}

private class ChooserPlatform(
    desktop: Platform,
    private val shell: () -> ShellHost?,
    private val chosen: () -> String?,
    saves: suspend (name: String, bytes: ByteArray) -> Boolean,
) : Platform by desktop {
    override val shellHost: ShellHost? get() = shell()
    override val fileSaver: FileSaver = object : FileSaver {
        override suspend fun save(name: String, mime: String, bytes: ByteArray) = saves(name, bytes)
    }
    override val mediaPicker: MediaPicker = object : MediaPicker by checkNotNull(desktop.mediaPicker) {
        override suspend fun pick(): TakenMedia? = chosen()?.let(TakenMedia::Photo)
    }
    override val photoSources: PhotoSources = object : PhotoSources by checkNotNull(desktop.photoSources) {
        override suspend fun pick(source: PhotoSource): String? = chosen()
    }
}

private class OwnClipboard : Clipboard {
    var text = ""
    override val nativeClipboard: NativeClipboard get() = error("only the shared entry is read")

    override suspend fun getClipEntry(): ClipEntry = clipEntryOf(text)

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        text = clipEntry?.plainText().orEmpty()
    }
}

private class Camera : QrScanner {
    var reader: ((String) -> Unit)? = null
        private set

    override suspend fun scan(): String? = null

    @Composable
    override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) {
        val read by rememberUpdatedState(onText)
        DisposableEffect(Unit) {
            val mine = { text: String -> read(text) }
            reader = mine
            onDispose { if (reader === mine) reader = null }
        }
        Box(modifier)
    }
}
