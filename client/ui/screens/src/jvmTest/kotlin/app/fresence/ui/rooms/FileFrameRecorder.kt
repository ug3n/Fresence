package app.fresence.ui.rooms

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntRect
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.seriesItem
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Start = Instant.parse("2026-11-08T12:00:00Z")
private const val FETCH_TIMEOUT_MS = 20_000L
private const val BLUE = 204
private const val HIGH_STEP = 16
private const val HIGH_FROM = 8
private const val SLACK = 1
private const val SAMPLE_STEP = 3
private const val MIN_SAMPLES = 30
private const val WARM_FRAMES = 10
private const val OPEN_FRAMES = 45
private const val PAGE_FRAMES = 40
private const val CLOSE_FRAMES = 90
private const val DECODE_LAG = 6
private const val TWITCH_FRAMES = 360
private val TICK = 16.milliseconds

@OptIn(ExperimentalTestApi::class)
internal class FileFrameRecorder {
    private val back = TestBack()
    private val ticks = MutableStateFlow(0L)
    private var screen: MediaScreen? = null
    private var ambient = CardAmbient()
    private var playedFile: String? = null

    fun ComposeUiTest.scriptedTrace(): Trace = recorded ?: record(Random(0)) { run ->
        repeat(WARM_FRAMES) { run.step() }
        run.clipThumbTap()
        repeat(OPEN_FRAMES) { run.step() }
        run.markClipPage()
        run.swipe(toLeft = false)
        run.swipe(toLeft = true)
        back.back()
        repeat(CLOSE_FRAMES) { run.step() }
    }.also { recorded = it }

    fun ComposeUiTest.twitchedTrace(seed: Int): Trace = record(Random(seed)) { run ->
        val random = Random(seed)
        repeat(WARM_FRAMES) { run.step() }
        repeat(TWITCH_FRAMES) {
            when (random.nextInt(TWITCH_ODDS)) {
                0 -> if (run.last.up) back.back() else run.clipThumbTap()
                1 -> run.swipeStart(toLeft = random.nextBoolean())
                2 -> if (run.last.flying) back.back()
            }
            run.step()
        }
    }

    private fun ComposeUiTest.record(random: Random, script: (Run) -> Unit): Trace {
        val decoder = FakeClipDecoder(
            still = { counter(0) },
            soundIn = { true },
            mutedShows = true,
            playsOn = Dispatchers.Unconfined,
            playing = { file, from, show ->
                playedFile = file
                val base = ticks.value
                val skipped = ((from ?: kotlin.time.Duration.ZERO) / TICK).toLong()
                ticks.first { t ->
                    val n = (t - base + skipped).toInt()
                    show(counter(n), TICK * n, LENGTH)
                    false
                }
            },
        )
        ambient = CardAmbient(decoder, ClipStills())
        playedFile = null
        cards(this, seenMaya(), ambient)
        val areas = thumbAreas()
        var clipThumb = -1
        waitUntil("a pill thumbnail shows the clip", FETCH_TIMEOUT_MS) {
            val rest = onRoot().captureToImage().toPixelMap()
            clipThumb = areas.indexOfFirst { rest.counterIn(it) != null }
            clipThumb >= 0
        }
        mainClock.autoAdvance = false
        val run = Run(this, areas, clipThumb, random)
        try {
            script(run)
        } finally {
            mainClock.autoAdvance = true
        }
        return run.trace
    }

    private inner class Run(val test: ComposeUiTest, val areas: List<IntRect>, val clipThumb: Int, val random: Random) {
        val trace = Trace()
        val last get() = trace.frames.lastOrNull() ?: Shot(null, null, flying = false, up = false)

        fun step() {
            with(test) {
                mainClock.advanceTimeByFrame()
                ticks.value += 1
                val image = onRoot().captureToImage().toPixelMap()
                val screen = screen
                val flying = screen?.flying == true
                val up = screen?.let { it.flying || it.opened.any { viewer -> viewer.phase.fullScreen } } == true
                val underThumb = areas.firstNotNullOfOrNull { image.counterIn(it) }
                trace.frames += Shot(
                    pill = underThumb.takeUnless { up },
                    big = image.bigCounter(areas) ?: underThumb.takeIf { flying },
                    flying = flying,
                    page = screen?.opened?.singleOrNull()?.screenPager?.settledPage,
                    up = up,
                    source = playedFile?.let { ambient.media.store.players[it] }?.frame?.toPixelMap()?.get(0, 0)?.let(::counterAt),
                )
            }
        }

        fun clipThumbTap() {
            with(test) { onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true)[clipThumb].performSemanticsAction(SemanticsActions.OnClick) }
        }

        fun swipeStart(toLeft: Boolean) {
            with(test) {
                onRoot().performTouchInput {
                    val reach = Offset(width / SWIPE_SHARE, 0f)
                    if (toLeft) swipe(center + reach, center - reach) else swipe(center - reach, center + reach)
                }
            }
        }

        fun swipe(toLeft: Boolean) {
            swipeStart(toLeft)
            repeat(PAGE_FRAMES) { step() }
        }

        fun markClipPage() {
            trace.clipPageAt = trace.frames.indexOfFirst { it.big != null }
        }
    }

    private fun seenMaya(): MemorySeenMedia {
        val model = SampleAgent(DemoClock()).model.value
        val posts = checkNotNull(roomUi(model, Sample.friends, Start)).cards.filterIsInstance<PersonUi>()
            .single { it.account == Sample.maya }.card.posts.mapNotNull { it.seriesItem(null) }
        return MemorySeenMedia(posts.associate { it.id to it.expiresAt })
    }

    private fun ComposeUiTest.thumbAreas(): List<IntRect> =
        onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }.map { node ->
            val inner = node.boundsInRoot.deflate(node.boundsInRoot.width / THUMB_INSET)
            IntRect(inner.left.roundToInt(), inner.top.roundToInt(), inner.right.roundToInt(), inner.bottom.roundToInt())
        }

    private fun cards(test: ComposeUiTest, seen: MemorySeenMedia, ambient: CardAmbient) = with(test) {
        val agent = SampleAgent(DemoClock())
        val room = checkNotNull(roomUi(agent.model.value, Sample.friends, Start)).let { shown ->
            shown.copy(cards = shown.cards.filter { it.account == Sample.maya })
        }
        val confined = Dispatchers.Default.limitedParallelism(1)
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + confined))
        val ids = agent.model.value.media.items.values.flatten().map { it.ref.id }
        runBlocking(confined) { files.show("card", ids.toSet()) }
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { ids.all { files.file(it.bytes.hex()) != null } }
        val ticker = mutableStateOf(Start)
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(
                    ticker,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(ticker),
                    LocalSeenMedia provides seen,
                    *LocalCardAmbient providesWithMedia ambient,
                ) {
                    MediaScreenLayout(Modifier.fillMaxSize()) {
                        screen = LocalMediaScreen.current
                        RoomCards(room, onUpdate = {}, onLeave = {}, media = files)
                    }
                }
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    class Shot(val pill: Int?, val big: Int?, val flying: Boolean, val up: Boolean, val page: Int? = null, val source: Int? = null) {
        fun places() = listOfNotNull(pill, big)
    }

    class Trace {
        val frames = mutableListOf<Shot>()
        var clipPageAt = -1

        fun handOffs(): List<Triple<Int, Int, Int>> = buildList {
            for (i in 1 until frames.size) {
                val before = frames[i - 1]
                val after = frames[i]
                fun place(shot: Shot) = listOf("pill" to shot.pill, "page" to shot.big.takeUnless { shot.flying }, "flight" to shot.big.takeIf { shot.flying })
                    .filter { it.second != null }.associate { it.first to it.second!! }
                val was = place(before)
                val now = place(after)
                val fresh = now.keys - was.keys
                val gone = was.keys - now.keys
                if (fresh.isNotEmpty() && gone.isNotEmpty()) add(Triple(i, gone.maxOf { was.getValue(it) }, fresh.minOf { now.getValue(it) }))
            }
        }
    }

    private companion object {
        val LENGTH = 60.seconds
        const val THUMB_INSET = 4f
        const val SETTLE_MS = 1_000L
        const val SWIPE_SHARE = 8f
        const val TWITCH_ODDS = 12
        var recorded: Trace? = null

        fun counter(n: Int): ImageBitmap = ImageBitmap(8, 8).apply {
            Canvas(this).drawRect(
                0f,
                0f,
                8f,
                8f,
                Paint().apply { color = Color(red = n % 256, green = n / 256 * HIGH_STEP + HIGH_FROM, blue = BLUE) },
            )
        }

        fun counterAt(c: Color): Int? {
            if (abs((c.blue * 255).roundToInt() - BLUE) > SLACK) return null
            val green = (c.green * 255).roundToInt() - HIGH_FROM
            val high = (green + HIGH_STEP / 2).floorDiv(HIGH_STEP)
            if (high < 0 || abs(green - high * HIGH_STEP) > SLACK) return null
            return high * 256 + (c.red * 255).roundToInt()
        }

        fun PixelMap.counterIn(area: IntRect): Int? = (area.top until area.bottom).firstNotNullOfOrNull { y ->
            (area.left until area.right).firstNotNullOfOrNull { x -> counterAt(this[x, y]) }
        }

        fun PixelMap.bigCounter(except: List<IntRect>): Int? {
            val seen = HashMap<Int, Int>()
            for (x in 0 until width step SAMPLE_STEP) {
                for (y in 0 until height step SAMPLE_STEP) {
                    if (except.any { x in it.left until it.right && y in it.top until it.bottom }) continue
                    val n = counterAt(this[x, y]) ?: continue
                    seen[n] = (seen[n] ?: 0) + 1
                }
            }
            return seen.filterValues { it >= MIN_SAMPLES }.keys.minOrNull()
        }
    }
}
