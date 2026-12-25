package app.fresence.uikit

import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.util.lerp
import app.fresence.media.Live
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val INSET = 0.15f
private const val MAX_LEGS = 5
private const val MAX_STEPS = 8
private const val MIN_STEP_MS = 4L
private const val MAX_STEP_MS = 24L
private const val HOLD_ONE_IN = 4
private const val MAX_HOLD_MS = 150L
private const val LONG_HOLD_ONE_IN = 10
private const val MAX_LONG_HOLD_MS = 1200L
private const val TAP_ONE_IN = 8
private const val MAX_TAP_MS = 120L
private const val JERK_ONE_IN = 4
private const val JERK_MS = 4L
private const val EDGE_ONE_IN = 6
private const val SIDEWAYS_ONE_IN = 6
private const val SIDEWAYS_JITTER = 2f
private const val SECOND_ONE_IN = 4
private const val SECOND_FLIP_ONE_IN = 5
private const val MAIN = 0
private val MIN_TIMEOUT = 120.seconds
private val TIMEOUT_PER_TOUCH = 400.milliseconds
private const val SECOND = 1
private const val CANCEL_ONE_IN = 6
private const val LOG_SIZE = 8
private const val REST_SLOPS = 5

/** The seed a chaos test plays: `-Dtwitchy.seed=<n|random>` overrides [fixed] for a soak run. */
internal fun twitchySeed(fixed: Int): Int = when (val seed = System.getProperty("twitchy.seed")) {
    null -> fixed
    "random" -> Random.nextInt()
    else -> seed.toInt()
}

/** The touch count of a chaos test: `-Dtwitchy.touches=<n>` overrides [fixed]. */
internal fun twitchyTouches(fixed: Int): Int = System.getProperty("twitchy.touches")?.toInt() ?: fixed

/** Touches played per test, so `-Dtwitchy.trace=<n>` prints every input from the test's touch n on. */
private val touchesPlayed = WeakHashMap<Any, Int>()

/** A test timeout that grows with a soak run; the floor holds a default run on a loaded build host. */
internal fun twitchyTimeout(touches: Int): Duration = maxOf(MIN_TIMEOUT, TIMEOUT_PER_TOUCH * touches)

/**
 * A played touch: [text] for a failure message, [sideways] when one finger ran every leg across over [vertical] px of travel up and down,
 * [start] where the first finger went down in the node, [net] its displacement from its down to its up, [farthest] the most it was ever away from its down
 * and [tapped] when it was one still finger with no press that lifted within 120 ms, so a [TapRule] applies to it.
 */
internal class Twitch(
    val text: String,
    val sideways: Boolean,
    val vertical: Float,
    val start: Offset,
    val net: Offset,
    val farthest: Float,
    val tapped: Boolean = false,
    val tapShaped: Boolean = false,
    val cancelled: Boolean = false,
    val doubled: Boolean = false,
)

/**
 * One touch the way a hurried thumb makes it: a tap, or down anywhere (sometimes right at an edge), one to five legs
 * in any direction (sometimes only across) and at any speed with reversals and pauses (some long enough for a long
 * press) among them, sometimes a jerk back right before the up. A second finger may land and lift at random moments
 * and outlast the first. The down lands inside [origin] when given, else anywhere; a [press] holds the finger still for that long right after the down,
 * which the random legs seldom do and a long press needs. Frames run between the moves, as on a phone, and [each] runs after the down and after every
 * move while a finger is down. With [cancels] one touch in [CANCEL_ONE_IN] ends in a cancel instead of an up, injected by [cancelTouch].
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.twitch(
    node: SemanticsNodeInteraction,
    random: Random,
    reach: Float,
    origin: Rect? = null,
    press: Long = 0L,
    cancels: Boolean = false,
    each: () -> Unit = {},
): Twitch {
    val size = node.fetchSemanticsNode().size
    val width = size.width.toFloat()
    val height = size.height.toFloat()
    fun inside(point: Offset) = Offset(point.x.coerceIn(0f, width - 1f), point.y.coerceIn(0f, height - 1f))
    fun anywhere() = Offset(width * lerp(INSET, 1f - INSET, random.nextFloat()), height * lerp(INSET, 1f - INSET, random.nextFloat()))
    var finger = Offset.Zero
    var vertical = 0f
    var downAt = Offset.Zero
    var farthest = 0f
    val touch = synchronized(touchesPlayed) { touchesPlayed.merge(this, 1, Int::plus)!! - 1 }
    val traced = System.getProperty("twitchy.trace")?.toInt()?.let { touch >= it } == true
    fun Offset.text() = "(${x.roundToInt()}, ${y.roundToInt()})"
    fun input(what: String, block: TouchInjectionScope.() -> Unit) {
        if (traced) println("twitch touch $touch at ${mainClock.currentTime} ms: $what")
        node.performTouchInput(block)
    }
    fun move(to: Offset, ms: Long, pointer: Int = MAIN) {
        if (pointer == MAIN) {
            vertical += abs(to.y - finger.y)
            farthest = maxOf(farthest, (to - downAt).getDistance())
            finger = to
        }
        val before = mainClock.currentTime
        input("finger $pointer to ${to.text()} in $ms ms") { moveTo(pointer, to, delayMillis = ms) }
        val passed = mainClock.currentTime - before
        if (passed < ms) mainClock.advanceTimeBy(ms - passed)
        each()
    }

    val parts = mutableListOf<String>()
    val doubled = random.nextInt(SECOND_ONE_IN) == 0
    var second: Offset? = null
    var landed = false
    fun maybeSecond() {
        if (!doubled || random.nextInt(SECOND_FLIP_ONE_IN) != 0) return
        val down = second
        if (down == null) {
            val at = anywhere()
            input("finger 1 down at ${at.text()}") { down(SECOND, at) }
            second = at
            landed = true
            parts += "second finger down at ${at.text()}"
        } else {
            input("finger 1 up") { up(SECOND) }
            second = null
            parts += "second finger up"
        }
        each()
    }

    val edge = origin == null && random.nextInt(EDGE_ONE_IN) == 0
    val start = when {
        origin != null -> inside(Offset(lerp(origin.left, origin.right, random.nextFloat()), lerp(origin.top, origin.bottom, random.nextFloat())))
        !edge -> anywhere()
        else -> when (random.nextInt(4)) {
            0 -> Offset(0f, height * random.nextFloat())
            1 -> Offset(width - 1f, height * random.nextFloat())
            2 -> Offset(width * random.nextFloat(), 0f)
            else -> Offset(width * random.nextFloat(), height - 1f)
        }.let(::inside)
    }
    var at = start
    finger = at
    downAt = start
    input("finger 0 down at ${at.text()}") { down(MAIN, at) }
    parts += "down at ${at.text()}" + if (edge) " on the edge" else ""
    each()
    if (press > 0L) {
        move(at, press)
        parts += "pressed $press ms"
    }
    val tap = random.nextInt(TAP_ONE_IN) == 0
    val sideways = !tap && random.nextInt(SIDEWAYS_ONE_IN) == 0
    if (tap) {
        val held = random.nextLong(1L, MAX_TAP_MS + 1)
        maybeSecond()
        move(at, held)
        parts += "tap of $held ms"
    } else {
        var last = Offset.Zero
        repeat(random.nextInt(1, MAX_LEGS + 1)) {
            val length = reach * random.nextFloat()
            val from = at
            val to = if (sideways) {
                val jitter = start.y + random.nextFloat() * 2 * SIDEWAYS_JITTER - SIDEWAYS_JITTER
                inside(Offset(from.x + if (random.nextBoolean()) length else -length, jitter))
            } else {
                val angle = random.nextDouble(0.0, 2 * PI)
                inside(Offset(from.x + length * cos(angle).toFloat(), from.y + length * sin(angle).toFloat()))
            }
            val steps = random.nextInt(1, MAX_STEPS + 1)
            val stepMs = random.nextLong(MIN_STEP_MS, MAX_STEP_MS + 1)
            for (step in 1..steps) {
                maybeSecond()
                val share = step.toFloat() / steps
                move(Offset(lerp(from.x, to.x, share), lerp(from.y, to.y, share)), stepMs)
            }
            at = to
            val hold = when {
                random.nextInt(LONG_HOLD_ONE_IN) == 0 -> random.nextLong(1L, MAX_LONG_HOLD_MS + 1)
                random.nextInt(HOLD_ONE_IN) == 0 -> random.nextLong(1L, MAX_HOLD_MS + 1)
                else -> 0L
            }
            if (hold > 0L) move(at, hold)
            last = to - from
            parts += (to - from).text() + " in ${steps * stepMs} ms" + if (hold > 0L) ", held $hold ms" else ""
        }
        val jerk = if (random.nextInt(JERK_ONE_IN) == 0) -last * (random.nextFloat() / 4f) else Offset.Zero
        if (jerk != Offset.Zero) {
            at = inside(at + jerk)
            move(at, JERK_MS)
            parts += "jerked ${jerk.text()} in $JERK_MS ms"
        }
    }
    val held = second
    val cancel = cancels && random.nextInt(CANCEL_ONE_IN) == 0
    when {
        cancel -> {
            cancelTouch(node)
            parts += "cancelled"
        }
        held != null && random.nextBoolean() -> {
            input("finger 0 up") { up(MAIN) }
            each()
            val outlast = random.nextLong(1L, MAX_HOLD_MS + 1)
            move(held, outlast, SECOND)
            input("finger 1 up") { up(SECOND) }
            parts += "up, the second finger $outlast ms later"
        }
        else -> {
            if (held != null) {
                input("finger 1 up") { up(SECOND) }
                each()
            }
            input("finger 0 up") { up(MAIN) }
            parts += "up"
        }
    }
    return Twitch(
        parts.joinToString(", "),
        sideways && !landed,
        vertical,
        downAt,
        finger - downAt,
        farthest,
        tapped = tap && !landed && press == 0L && !cancel,
        tapShaped = tap && press == 0L,
        cancelled = cancel,
        doubled = landed,
    )
}

/**
 * Cancels every pointer the scene holds, then drops the dispatcher's own record of the gesture: the desktop test input has no cancel
 * (CMP 1.12.2 `SkikoInputDispatcher.enqueueCancel` is empty), so the cancel goes to the scene below it.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
internal fun ComposeUiTest.cancelTouch(node: SemanticsNodeInteraction) {
    (this as SkikoComposeUiTest).scene.cancelPointerInput()
    node.performTouchInput { cancel() }
}

/** The name of the clickable drawn on top at [point] (its content description, else [fallback]), or [none] when nothing there takes a click. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.topmostClickable(point: Offset, fallback: String = "unnamed", none: String = "nothing"): String {
    val hit = onAllNodes(
        SemanticsMatcher("clickable at $point") { it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInRoot.contains(point) },
    ).fetchSemanticsNodes().lastOrNull() ?: return none
    return hit.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: fallback
}

/**
 * What a tap at one point must do. The test declares [layer], the one it says is drawn on top there, and [topmost] reads the one that is: a
 * tap that reaches what lies under a layer, or a layer that no longer takes input but still covers the point, shows as a mismatch.
 * [state] reads what the tap may change; [frames] frames after the tap it must be [expect] of the state before: [keeps] for a tap that
 * must change nothing (a scrim of a layer that is leaving, a tile inside an open card), [becomes] for one that must set a state.
 */
internal class TapRule(val layer: String, val topmost: () -> String, val state: () -> String, val frames: Int = 1, val expect: (before: String) -> String) {
    companion object {
        fun keeps(layer: String, topmost: () -> String, state: () -> String, frames: Int = 1) = TapRule(layer, topmost, state, frames) { it }

        fun becomes(layer: String, topmost: () -> String, state: () -> String, to: String, frames: Int = 1) = TapRule(layer, topmost, state, frames) { to }
    }
}

/** One rest-state invariant of a screen: [left] says what a drag, hold or scrim still holds, or null when it is gone. */
internal class RestCheck(val name: String, val left: () -> String?)

/**
 * One chaos run of [touches] touches with seed [seed] ([twitchySeed] of the fixed one). The run counts how often each kind
 * of touch was [played] and keeps the last steps [note]d, the previous touches included, for [what], the head of every failure.
 */
@OptIn(ExperimentalTestApi::class)
internal class Chaos(val test: ComposeUiTest, fixedSeed: Int, kinds: List<String>, private val logSize: Int, val cancels: Boolean = false) {
    val seed = twitchySeed(fixedSeed)
    val fixed = seed == fixedSeed
    val random = Random(seed)
    var touch = -1
        internal set
    var gesture: Twitch? = null
        private set

    /** The touch began before the last one came to rest. */
    var caught = false
        internal set
    private val played = (kinds + CAUGHT).associateWith { 0 }.toMutableMap()
    private val log = ArrayDeque<String>()

    fun played(kind: String) {
        played[kind] = played.getValue(kind) + 1
    }

    fun count(kind: String): Int = played.getValue(kind)

    fun note(step: String) {
        log.addLast(step)
        if (log.size > logSize) log.removeFirst()
    }

    fun what(): String = "touch $touch of seed $seed, ${gesture?.text}, after $log"

    fun twitch(node: SemanticsNodeInteraction, reach: Float, origin: Rect? = null, press: Long = 0L, each: () -> Unit = {}): Twitch =
        test.twitch(node, random, reach, origin, press, cancels, each).also {
            gesture = it
            note("touch $touch: ${it.text}")
        }

    fun frame() = run {
        test.mainClock.advanceTimeByFrame()
        test.waitForIdle()
    }

    /** A click at [at] in [root] coordinates under [rule]: the layer drawn on top must be the declared one and the state after must be the expected one. */
    fun tap(root: SemanticsNodeInteraction, at: Offset, rule: TapRule) {
        ruled(rule) { root.performTouchInput { click(at) } }
        note("tap at (${at.x.roundToInt()}, ${at.y.roundToInt()}) on ${rule.layer}")
    }

    /** A [twitch] under [rule]: when the touch was a pure tap the same two checks as in [tap] apply, any other touch only has to leave the declared layer on top. */
    fun twitchTap(node: SemanticsNodeInteraction, reach: Float, origin: Rect?, rule: TapRule, press: Long = 0L, each: () -> Unit = {}): Twitch {
        val top = rule.topmost()
        val before = rule.state()
        val touch = twitch(node, reach, origin, press, each)
        assertEquals(rule.layer, top, "${what()}: a touch lands on ${rule.layer} but $top is drawn on top")
        if (touch.tapped) {
            repeat(rule.frames) { frame() }
            assertEquals(rule.expect(before), rule.state(), "${what()}: a tap on ${rule.layer} leaves the state ${rule.state()} after $before")
        } else if (cancels && touch.tapShaped && (touch.cancelled || touch.doubled)) {
            repeat(rule.frames) { frame() }
            assertEquals(before, rule.state(), "${what()}: a ${if (touch.cancelled) "cancelled" else "two-finger"} tap on ${rule.layer} changes the state")
        }
        return touch
    }

    private fun ruled(rule: TapRule, act: () -> Unit) {
        val top = rule.topmost()
        assertEquals(rule.layer, top, "${what()}: a tap lands on ${rule.layer} but $top is drawn on top")
        val before = rule.state()
        act()
        repeat(rule.frames) { frame() }
        assertEquals(rule.expect(before), rule.state(), "${what()}: a tap on ${rule.layer} leaves the state ${rule.state()} after $before")
    }

    /** Up to [maxFrames] frames, a random count, as a hand waits between touches; [each] runs after every frame. */
    fun wait(maxFrames: Int, each: () -> Unit = {}) = repeat(random.nextInt(0, maxFrames)) {
        frame()
        each()
    }

    /** One to [maxFrames] frames, so the next input lands on the move the last one started, as a tap or a back after a tap does on a phone. */
    fun pause(maxFrames: Int, each: () -> Unit = {}) = repeat(random.nextInt(1, maxFrames + 1)) {
        frame()
        each()
    }

    /** Frames until [look] stays the [same] and [idle] holds for [calm] frames in a row; false when [maxFrames] pass first. */
    fun <T> settle(
        look: () -> T,
        same: (T, T) -> Boolean = { a, b -> a == b },
        idle: () -> Boolean = { true },
        maxFrames: Int = SETTLE_FRAMES,
        calm: Int = CALM_FRAMES,
        each: () -> Unit = {},
    ): Boolean {
        var still = 0
        var last = look()
        repeat(maxFrames) {
            frame()
            each()
            val now = look()
            still = if (same(now, last) && idle()) still + 1 else 0
            last = now
            if (still >= calm) return true
        }
        return false
    }

    /** Fails with what is left when any of [checks] finds a drag, hold or scrim still up after a touch that ended at rest. */
    fun assertAtRest(checks: List<RestCheck>) {
        val left = checks.mapNotNull { check -> check.left()?.let { "${check.name}: $it" } }
        assertTrue(left.isEmpty(), "${what()}: left at rest: $left")
    }

    internal fun assertPlayed(min: Int) {
        if (fixed) assertTrue(played.values.all { it >= min }, "every kind of touch is played: $played")
    }

    companion object {
        const val CAUGHT = "caught"
        const val RESTORED = "restored"
        private const val SETTLE_FRAMES = 240
        private const val CALM_FRAMES = 4
    }
}

/**
 * Plays [touches] chaos touches: before each one [restore] brings the subject back to where a touch can start when a touch
 * left it elsewhere (true when it had to, counted as [Chaos.RESTORED]), then [play] plays it and says whether it ended at rest;
 * a touch after one that did not is counted as [Chaos.CAUGHT]. On the fixed seed every kind is played at least [minPlayed] times.
 * Afterwards no more players, decoders, view models and scopes may be open than at the start plus [stillOpen] ([ClosedAfterFlow]).
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.chaos(
    fixedSeed: Int,
    touches: Int,
    kinds: List<String>,
    minPlayed: Int = 1,
    logSize: Int = LOG_SIZE,
    cancels: Boolean = false,
    rest: List<RestCheck> = emptyList(),
    stillOpen: Map<Live, Int> = emptyMap(),
    restore: (Chaos.() -> Boolean)? = null,
    play: Chaos.() -> Boolean,
): Chaos {
    val run = Chaos(this, fixedSeed, if (restore == null) kinds else kinds + Chaos.RESTORED, logSize, cancels)
    val closed = ClosedAfterFlow(stillOpen)
    var rested = true
    repeat(touches) { index ->
        run.touch = index
        if (restore != null && run.restore()) {
            run.played(Chaos.RESTORED)
            rested = true
        }
        run.caught = !rested
        if (run.caught) run.played(Chaos.CAUGHT)
        rested = run.play()
        if (rested && rest.isNotEmpty()) run.assertAtRest(rest)
    }
    run.assertPlayed(minPlayed)
    closed.assertClosed(run.what())
    return run
}

/**
 * The `(event, old, new)` triples of a phase holder: appended through its test hook ([record]) or seen by [watch], which observes
 * every write of the phase state and names the event of the edge table that takes the old phase to the new one; [touch] names
 * the touch that caused each one ([Chaos.what]). [check] runs after each input: every triple logged since the last check must be
 * `on(old, event)` and the screen must agree with the newest phase, [disagrees] returning what it draws instead or null when it agrees.
 */
internal class PhaseLog<P, E>(private val on: (P, E) -> P, private val touch: () -> String) {
    class Entry<P, E>(val event: E?, val old: P, val new: P, val touch: String) {
        override fun toString() = "$touch: $event took $old to $new"
    }

    val entries = mutableListOf<Entry<P, E>>()
    private var checked = 0
    private val watches = mutableListOf<ObserverHandle>()

    fun record(event: E, old: P, new: P) {
        entries += Entry(event, old, new, touch())
    }

    fun watch(read: () -> P, events: (P) -> List<E>, moved: (Entry<P, E>) -> Unit = {}) {
        var last = Snapshot.withoutReadObservation(read)
        val seen = {
            val now = Snapshot.withoutReadObservation(read)
            if (now != last) {
                val old = last
                last = now
                val entry = Entry(events(now).firstOrNull { on(old, it) == now }, old, now, touch())
                entries += entry
                moved(entry)
            }
        }
        watches += Snapshot.registerGlobalWriteObserver { seen() }
        watches += Snapshot.registerApplyObserver { _, _ -> seen() }
    }

    fun close() = watches.forEach { it.dispose() }

    fun check(disagrees: (P) -> String?) {
        val fresh = entries.drop(checked)
        checked = entries.size
        fresh.forEach {
            val event = it.event ?: fail("$it: no event of the edge table takes ${it.old} to ${it.new}")
            assertEquals(on(it.old, event), it.new, "$it, not what the edge table gives")
        }
        val last = fresh.lastOrNull() ?: return
        disagrees(last.new)?.let { fail("$last, but the screen shows $it") }
    }
}

internal class FingerSample(val at: Long, val finger: Offset, val scroll: Int)

internal class FingerTrack(val down: FingerSample) {
    val samples = mutableListOf(down)
    var upAt: Long? = null

    fun pressedAt(at: Long) = down.at <= at && upAt.let { it == null || it >= at }

    fun restedFor(at: Long, window: Long, reach: Float): Boolean {
        val from = at - window
        if (down.at > from) return false
        val start = samples.indexOfLast { it.at <= from }
        return samples.drop(start).filter { it.at <= at }.all { (it.finger - down.finger).getDistance() <= reach && it.scroll == down.scroll }
    }

    fun stillOnContent(slop: Float): Boolean = samples.all { (it.finger + Offset(0f, (it.scroll - down.scroll).toFloat()) - down.finger).getDistance() <= slop }

    fun restsAway(window: Long, reach: Float): FingerSample? = samples.zipWithNext().firstOrNull { (rest, next) ->
        next.at - rest.at >= window && (rest.finger - down.finger).getDistance() > reach
    }?.first

    override fun toString() =
        "down at ${down.at}: ${down.finger} scroll ${down.scroll}, then ${samples.drop(1).takeLast(6).map { "${it.at}: ${it.finger} scroll ${it.scroll}" }}"
}

/**
 * Every finger's path with the [scroll] of the list under it, recorded by [recorder] on the Initial pass at the root. A long press, a
 * peek or a hold may fire only for a finger that rested within [reach] of its down for the hold time on a list at the scroll it had at
 * that down: [breach] at the moment a path fired names the fingers that broke it, or null.
 */
internal class Fingers(private val now: () -> Long, private val scroll: () -> Int) {
    private val tracks = mutableMapOf<PointerId, FingerTrack>()
    private val started = mutableListOf<FingerTrack>()
    private var slop = 0f
    val reach get() = slop * REST_SLOPS

    val recorder: Modifier = Modifier.pointerInput(Unit) {
        slop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach(::record)
        }
    }

    fun downAt(id: PointerId): Long? = tracks[id]?.down?.at

    /** A mark for [restAway]: the fingers that land after it. */
    fun mark(): Int = started.size

    /** Where a finger that landed after [mark] rested [window] ms or more away from its down, if one did. */
    fun restAway(mark: Int, window: Long): FingerSample? = started.drop(mark).firstNotNullOfOrNull { it.restsAway(window, reach) }

    /** Whether a finger that landed after [mark] rested near its down for [window] ms: a hold was due. */
    fun restedSince(mark: Int, window: Long): Boolean = started.drop(mark).any { it.restedFor(it.down.at + window, window, reach) }

    /** At a click: null when a finger lifting now pressed for less than [holdMs] and stayed within the touch slop of its down on the list content. */
    fun tapBreach(what: String, holdMs: Long): String? {
        val at = now()
        val lifted = tracks.values.filter { it.upAt == at }
        if (lifted.any { at - it.down.at < holdMs && it.stillOnContent(slop) }) return null
        return "$what at $at ms and no finger lifting then was a press under $holdMs ms within $slop px of its down on the list: $lifted"
    }

    fun breach(what: String, window: Long, at: Long = now()): String? {
        val pressed = tracks.values.filter { it.pressedAt(at) }
        val current = at == now()
        if (pressed.any { it.restedFor(at, window, reach) && (!current || it.down.scroll == scroll()) }) return null
        return "$what at $at ms, scroll ${if (current) scroll() else "?"}, and no finger rested within $reach px of its down " +
            "at its scroll for $window ms: $pressed"
    }

    private fun record(change: PointerInputChange) {
        val sample = FingerSample(now(), change.position, scroll())
        if (change.changedToDownIgnoreConsumed()) {
            tracks[change.id] = FingerTrack(sample).also { started += it }
            return
        }
        val track = tracks[change.id]?.takeIf { it.upAt == null } ?: return
        if (change.pressed) track.samples += sample else track.upAt = sample.at
    }
}
