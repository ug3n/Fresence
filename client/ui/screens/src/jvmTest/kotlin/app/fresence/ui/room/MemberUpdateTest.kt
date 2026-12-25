package app.fresence.ui.room

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SETTLE_MS = 20_000L

private object StillPlatform : BarePlatform()

@OptIn(InternalComposeTracingApi::class)
internal class CardRuns(private val function: String = "app.fresence.ui.rooms.PersonCard") : CompositionTracer {
    var count = 0
    override fun isTraceInProgress() = true
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (info.startsWith("$function (")) count++
    }
    override fun traceEventEnd() {}
}

@OptIn(InternalComposeTracingApi::class)
internal class FrameRuns : CompositionTracer {
    private val frames = mutableListOf(mutableMapOf<String, Int>())

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (!info.startsWith("app.fresence.")) return
        frames.last().merge(info.substringBefore(" (").substringAfterLast('.'), 1, Int::plus)
    }

    override fun traceEventEnd() {}

    fun nextFrame() {
        frames += mutableMapOf()
    }

    fun assertCalm(heavy: Set<String>, perFrame: Int, afterFrame: Int = 0) {
        val inside = frames.dropLast(1).withIndex().toList().drop(afterFrame + 1).dropLast(1)
        val ran = inside.flatMap { (frame, runs) -> runs.filterKeys { it in heavy }.map { (name, count) -> "$name x$count in frame $frame" } }
        assertTrue(ran.isEmpty(), "composed during the move: $ran")
        val busy = inside.filter { (_, runs) -> runs.values.sum() > perFrame }.map { (frame, runs) -> "frame $frame: $runs" }
        assertTrue(busy.isEmpty(), "more than $perFrame app composables in a frame: $busy")
    }

    fun count(name: String, frame: Int): Int = frames[frame][name] ?: 0

    fun framesComposing(name: String, afterFrame: Int = 0): List<Int> =
        frames.withIndex().drop(afterFrame + 1).filter { (_, runs) -> name in runs }.map { it.index }
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
internal fun ComposeUiTest.composedFrames(frames: Int, stepMs: Long = 16, drive: (Int) -> Unit): FrameRuns {
    val runs = FrameRuns()
    Composer.setTracer(runs)
    try {
        repeat(frames) {
            drive(it)
            mainClock.advanceTimeBy(stepMs)
            runs.nextFrame()
        }
    } finally {
        Composer.setTracer(null)
    }
    return runs
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class MemberUpdateTest : MainClockTest() {
    @Test
    fun updateOfOneMemberRerunsOnlyTheirCard() = runOnMainClock {
        val clock = DemoClock()
        val initial = sampleModel(clock.now()).let { it.copy(rooms = it.rooms.filter { room -> room.id == Sample.friends }) }
        val updates = MutableStateFlow(initial)
        val agent = object : Agent by SampleAgent(clock, initial) {
            override val model = updates
        }
        val runs = CardRuns()
        Composer.setTracer(runs)
        try {
            setContent {
                val actions = rememberCoroutineScope()
                val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
                TestShell(state, StillPlatform, actions, computer = false, clock = clock)
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            val settled = runs.count
            val members = initial.cards.getValue(Sample.friends)
            val ilya = members.getValue(Sample.ilya)
            val updated = ilya.copy(card = ilya.card.copy(name = "Ilya updated"))
            updates.value = initial.copy(cards = initial.cards + (Sample.friends to (members + (Sample.ilya to updated))))
            waitForIdle()
            assertEquals(1, runs.count - settled)
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun aMemberGoingOfflineFadesTheirAvatarInDraw() = runOnMainClock {
        val clock = DemoClock()
        val initial = sampleModel(clock.now()).let { it.copy(rooms = it.rooms.filter { room -> room.id == Sample.friends }) }
        val updates = MutableStateFlow(initial)
        val agent = object : Agent by SampleAgent(clock, initial) {
            override val model = updates
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, StillPlatform, actions, computer = false, clock = clock)
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        assertEquals(ROOM_CARDS, initial.cards.getValue(Sample.friends).size)
        val going = initial.cards.getValue(Sample.friends).keys.first { initial.people[it]?.online == true }
        val person = initial.people.getValue(going)
        mainClock.autoAdvance = false
        composedFrames(PRESENCE_FADE_FRAMES) { frame ->
            if (frame == 0) updates.value = initial.copy(people = initial.people + (going to person.copy(online = false, lastSeen = clock.now())))
        }.assertCalm(setOf("RoomCards", "PersonCard"), AVATAR_DOT_LEAVES, afterFrame = PRESENCE_CHANGE_FRAMES)
    }
}

private const val ROOM_CARDS = 6
private const val PRESENCE_FADE_FRAMES = 30
private const val PRESENCE_CHANGE_FRAMES = 2
private const val AVATAR_DOT_LEAVES = 3
