package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.Chaos
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Runner
import app.fresence.uikit.now
import app.fresence.uikit.rememberRunner
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

@Composable
fun TileTime(now: Instant, vararg provided: ProvidedValue<*>, zone: TimeZone = TimeZone.UTC, content: @Composable () -> Unit) {
    TileTime(remember(now) { mutableStateOf(now) }, *provided, zone = zone, content = content)
}

@Composable
@Suppress("ktlint:compose:state-param-check")
fun TileTime(clock: State<Instant>, vararg provided: ProvidedValue<*>, zone: TimeZone = TimeZone.UTC, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalNow provides clock, LocalZone provides zone, *provided, content = content)
}

@Composable
internal fun Heard(back: TestBack) {
    val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
    DisposableEffect(dispatcher) {
        dispatcher.addInput(back)
        onDispose { dispatcher.removeInput(back) }
    }
}

@Composable
fun WithRunner(runner: Runner = rememberRunner(rememberCoroutineScope()), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRunner provides runner, content = content)
}

// Android keeps lazy item keys and rememberSaveable values in a Bundle and throws on other types; the desktop registry takes anything.
@Composable
fun WithAndroidSaving(content: @Composable () -> Unit) {
    val registry = remember { SaveableStateRegistry(null) { it is java.io.Serializable } }
    CompositionLocalProvider(LocalSaveableStateRegistry provides registry, content = content)
}

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.showsText(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.showsDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

suspend fun SampleAgent.dropOwnWeatherTiles() = editAccount(null) { content ->
    val card = checkNotNull(content.main_card)
    val layout = checkNotNull(card.layout)
    val skyless = layout.copy(row = layout.row.filter { it.weather == null }, detail = layout.detail.filter { it.weather == null })
    content.copy(main_card = card.copy(layout = skyless))
}

suspend fun SampleAgent.deleteOwnPosts() =
    model.value.media.items.values.flatten().filter { it.owner == Sample.me }.map { it.ref.id }.toSet().forEach { deleteMedia(it) }

fun testPost(agent: Agent? = null): PostState {
    val clock = DemoClock()
    return closing(PostState(agent ?: SampleAgent(clock), Sample.friends, clock, null))
}

private const val MAX_BACK_STEPS = 6
private const val BACK_STEP = 0.3f

/**
 * A system back gesture: a start, up to [MAX_BACK_STEPS] progress events a frame apart, then a commit, or a cancel when [commit] is false.
 * [each] runs after every frame and [event] after every dispatched phase, so a test can count what reached whom.
 */
@OptIn(ExperimentalTestApi::class)
internal fun Chaos.back(input: TestBack, commit: Boolean, each: () -> Unit = {}, event: (BackFixture.Phase) -> Unit = {}) {
    var progress = 0f
    fun dispatch(phase: BackFixture.Phase) {
        input.dispatch(BackFixture.Event(phase, progress, NavigationEvent.EDGE_LEFT, 0f, test.mainClock.currentTime))
        event(phase)
    }
    dispatch(BackFixture.Phase.STARTED)
    repeat(random.nextInt(0, MAX_BACK_STEPS + 1)) {
        frame()
        each()
        progress = (progress + random.nextFloat() * BACK_STEP).coerceAtMost(1f)
        dispatch(BackFixture.Phase.PROGRESSED)
    }
    if (commit) {
        dispatch(BackFixture.Phase.COMPLETED)
    } else {
        progress = 0f
        dispatch(BackFixture.Phase.CANCELLED)
    }
    note("back ${if (commit) "committed" else "cancelled"} at ${test.mainClock.currentTime} ms")
}

class TestBack : NavigationEventInput() {
    var taken = false
        private set

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        taken = hasEnabledHandlers
    }

    fun back() = dispatchOnBackCompleted()

    fun dispatch(event: BackFixture.Event) = when (event.phase) {
        BackFixture.Phase.STARTED -> dispatchOnBackStarted(event.navigationEvent())
        BackFixture.Phase.PROGRESSED -> dispatchOnBackProgressed(event.navigationEvent())
        BackFixture.Phase.CANCELLED -> dispatchOnBackCancelled()
        BackFixture.Phase.COMPLETED -> dispatchOnBackCompleted()
    }

    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.replay(fixture: BackFixture, afterEach: (BackFixture.Event) -> Unit = {}) {
        mainClock.autoAdvance = false
        var at = fixture.events.firstOrNull()?.atMillis ?: return
        for (event in fixture.events) {
            mainClock.advanceTimeBy(event.atMillis - at)
            at = event.atMillis
            dispatch(event)
            afterEach(event)
        }
    }
}

// A back gesture recorded by tools/run/android back-log: lines "back_gesture_<phase> source=... progress=... edge=...
// touch_x=... frame_ms=... t_ms=...", t_ms on the phone's uptime clock.
class BackFixture(val events: List<Event>) {
    enum class Phase { STARTED, PROGRESSED, CANCELLED, COMPLETED }

    class Event(val phase: Phase, val progress: Float, val edge: Int, val touchX: Float, val atMillis: Long) {
        fun navigationEvent() = NavigationEvent(swipeEdge = edge, touchX = touchX, touchY = 0f, progress = progress, frameTimeMillis = atMillis)
    }

    companion object {
        fun load(name: String): BackFixture {
            val text = checkNotNull(BackFixture::class.java.getResource("/back-gestures/$name.txt")) { "no fixture $name" }.readText()
            return BackFixture(text.lines().filter { it.startsWith("back_gesture_") }.map(::event))
        }

        private fun event(line: String): Event {
            val words = line.split(' ')
            val fields = words.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
            return Event(
                phase = Phase.valueOf(words[0].removePrefix("back_gesture_").uppercase()),
                progress = fields["progress"]?.toFloat() ?: 0f,
                edge = when (fields["edge"]) {
                    "left" -> NavigationEvent.EDGE_LEFT
                    "right" -> NavigationEvent.EDGE_RIGHT
                    else -> NavigationEvent.EDGE_NONE
                },
                touchX = fields["touch_x"]?.toFloat() ?: 0f,
                atMillis = checkNotNull(fields["t_ms"]) { "no t_ms in $line" }.toLong(),
            )
        }
    }
}
