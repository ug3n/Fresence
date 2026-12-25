package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import app.fresence.card.media.PINCH_CLOSES
import app.fresence.card.media.PINCH_OPENS
import app.fresence.uikit.PhaseProperty
import app.fresence.uikit.theme.rubber
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.fresence.card.tile.StageGesture as G

class StageTouchPropertyTest {
    private sealed interface Ev {
        class Move(val pressed: Int, val span: Float, val finger: Offset?, val down: Boolean, val at: Long, val zoomed: Boolean, val paged: Boolean) : Ev {
            override fun toString() = "Move($pressed, span=$span, $finger, down=$down, at=$at, zoomed=$zoomed, paged=$paged)"
        }

        data object Held : Ev

        class Scaled(val scale: Float) : Ev {
            override fun toString() = "Scaled($scale)"
        }

        class End(val outside: Boolean, val photo: Boolean, val scale: Float, val speed: Float, val vx: Float) : Ev {
            override fun toString() = "End(outside=$outside, photo=$photo, scale=$scale, speed=$speed, vx=$vx)"
            fun pastReach() = speed > FLY_SPEED
        }

        fun input(): StageInput = when (this) {
            is Move -> StageInput.Move(StageFacts(pressed, span, finger?.let { StageFinger(it, down, at) }, zoomed, paged))
            Held -> StageInput.Held
            is Scaled -> StageInput.Scaled(scale)
            is End -> StageInput.End(StageEnd({ outside }, { photo }, { scale }, { it > FLY_SPEED }, { Velocity(vx, speed) }))
        }
    }

    private val eventKinds: List<KClass<out Ev>> = listOf(Ev.Move::class, Ev.Held::class, Ev.Scaled::class, Ev.End::class)

    private fun coordinate(random: Random): Float = when (random.nextInt(6)) {
        0 -> 0f
        1 -> SLOP
        2 -> -SLOP
        3 -> SLOP + 0.01f
        4 -> (random.nextFloat() - 0.5f) * 400f
        else -> (random.nextFloat() - 0.5f) * 30f
    }

    private fun event(kind: KClass<out Ev>, random: Random): Ev = when (kind) {
        Ev.Move::class -> Ev.Move(
            pressed = listOf(0, 1, 1, 1, 2, 3).random(random),
            span = listOf(0f, 50f, 100f, 100f * PINCH_OPENS, 100f * PINCH_OPENS + 1f, random.nextFloat() * 300f).random(random),
            finger = if (random.nextInt(8) == 0) null else Offset(coordinate(random), coordinate(random)),
            down = random.nextInt(5) > 0,
            at = random.nextLong(0, 600),
            zoomed = random.nextInt(5) == 0,
            paged = random.nextInt(4) > 0,
        )
        Ev.Held::class -> Ev.Held
        Ev.Scaled::class -> Ev.Scaled(listOf(0.5f, 1f, PINCH_OPENS, PINCH_OPENS + 0.01f, 2f).random(random))
        else -> Ev.End(
            random.nextBoolean(),
            random.nextBoolean(),
            listOf(0.5f, 1f, 1f + rubber(PINCH_CLOSES - 1f, 1f), 2f).random(random),
            listOf(0f, FLY_SPEED, FLY_SPEED + 1f, 2000f).random(random),
            listOf(0f, -10f, 10f, -FLING * 2, FLING * 2).random(random),
        )
    }

    private fun step(touch: StageTouch, event: Ev): StageTouch = touch.on(event.input()).touch

    private fun violation(before: StageTouch, event: Ev, effects: List<StageEffect>, after: StageTouch): String? {
        if (before.over) return null
        fun count(type: KClass<out StageEffect>) = effects.count { type.isInstance(it) }
        val was = before.gesture
        val now = after.gesture
        val grabs = count(StageEffect.Grab::class)
        val transitionsFromTap = was == G.TAP && now != G.TAP
        val outcomes = effects.count {
            it is StageEffect.DragAway || it is StageEffect.SettleDismiss || it is StageEffect.Tap || it is StageEffect.DoubleTap || it is StageEffect.Close
        }
        return when {
            after.config != before.config || after.started != before.started || after.downAt != before.downAt -> "$event changes what the touch was born with"
            after.holding && after.held -> "$event leaves the touch both holding and held"
            before.held && !after.held -> "$event releases a held press outside an end"
            !before.pinchCloses && after.pinchCloses -> "$event re-arms the pinch close"
            grabs > 1 -> "$event grabs the pager $grabs times"
            grabs == 1 && !(was == G.TAP && now == G.SWIPE) -> "$event grabs the pager from $was to $now"
            was == G.TAP && now == G.SWIPE && grabs != 1 -> "$event starts a swipe without grabbing the pager"
            was != now && !transitionsFromTap && now != G.PINCH -> "$event moves $was to $now"
            was == G.PINCH && now != G.PINCH -> "$event leaves a pinch for $now"
            was == G.PAN && now != G.PAN && now != G.PINCH -> "$event leaves a pan for $now"
            now == G.DISMISS && !(before.config.fullscreen && before.config.hasDismiss) -> "$event dismisses a stage that cannot"
            transitionsFromTap && now == G.SWIPE && event is Ev.Move && (event.zoomed || !event.paged) -> "$event swipes a zoomed or single item"
            transitionsFromTap && now == G.PAN && event is Ev.Move && !event.zoomed -> "$event pans an unzoomed photo"
            transitionsFromTap && now != G.PINCH && StageEffect.CancelHold::class.let {
                count(it) == 0
            } -> "$event crosses the slop and keeps the hold timer"
            transitionsFromTap && after.holding -> "$event crosses the slop and still waits for a hold"
            effects.any { it is StageEffect.SwipeBy } && now != G.SWIPE -> "$event swipes the pager in $now"
            effects.any { it is StageEffect.Follow } && now != G.DISMISS -> "$event pulls the stage in $now"
            effects.any { it is StageEffect.Follow && it.pulled < 0f } -> "$event pulls the stage upward"
            count(StageEffect.Pause::class) > 0 && event is Ev.Held && !before.holding -> "$event pauses a touch that was not holding"
            event is Ev.Held && before.holding &&
                (
                    !after.held || after.holding || effects.filterIsInstance<StageEffect.Pause>().map {
                        it.paused
                    } != listOf(true)
                    ) -> "$event does not pause once"
            event is Ev.Held && !before.holding && (after != before || effects.isNotEmpty()) -> "$event on a touch that is not holding changes it"
            effects.any { it is StageEffect.Transform } && !before.config.hasZoom -> "$event transforms a stage without zoom"
            effects.any { it is StageEffect.OpenFullscreen } && before.config.fullscreen -> "$event opens a stage already full screen"
            event is Ev.Move && event.pressed >= 2 && (now != G.PINCH || after.holding || count(StageEffect.CancelHold::class) == 0) ->
                "$event with ${event.pressed} fingers gives $now holding=${after.holding}"
            event is Ev.Move && event.pressed >= 2 && effects.none { it is StageEffect.ConsumeAll } -> "$event pinches without consuming every change"
            event is Ev.Move && event.pressed >= 2 && was == G.SWIPE && effects.none {
                it is StageEffect.Release
            } -> "$event drops a swipe without releasing the pager"
            event is Ev.Move && event.pressed >= 2 && was == G.DISMISS && effects.none { it is StageEffect.ResetArmed } ->
                "$event drops a dismiss without disarming it"
            event is Ev.Scaled && (
                effects.isNotEmpty() || (event.scale > PINCH_OPENS && after.pinchCloses) || (event.scale <= PINCH_OPENS && after != before)
                ) ->
                "$event mishandles the pinch close flag"
            event is Ev.End -> endViolation(before, event, effects, after, outcomes)
            else -> null
        }
    }

    private fun endViolation(before: StageTouch, event: Ev.End, effects: List<StageEffect>, after: StageTouch, outcomes: Int): String? {
        fun count(type: KClass<out StageEffect>) = effects.count { type.isInstance(it) }
        val was = before.gesture
        val dragAway = effects.any { it is StageEffect.DragAway }
        val doubled = before.downAt - before.memory.at in before.config.doubleTapMin..before.config.doubleTapTimeout &&
            (before.started - before.memory.where).getDistance() <= before.config.slop * 5f
        return when {
            !after.over -> "$event leaves the touch running"
            count(StageEffect.CancelHold::class) != 1 -> "$event does not cancel the hold once"
            before.held && effects.filterIsInstance<StageEffect.Pause>().map { it.paused } != listOf(false) -> "$event does not resume a held press"
            !before.held && count(StageEffect.Pause::class) > 0 -> "$event resumes a press that was not held"
            outcomes > 1 -> "$event has $outcomes outcomes"
            was == G.TAP && before.held && outcomes > 0 -> "$event taps after a long press"
            was == G.TAP && !before.held && outcomes != 1 -> "$event on a plain touch has $outcomes outcomes"
            was == G.TAP && count(StageEffect.ReleaseZoom::class) != 1 -> "$event of a tap does not release the zoom"
            effects.any {
                it is StageEffect.Close
            } && !(event.outside && was == G.TAP && !before.held) -> "$event closes without a tap outside the rim"
            effects.any { it is StageEffect.DoubleTap } && !(event.photo && doubled) -> "$event double taps outside the window or off a photo"
            was == G.TAP && !before.held && !event.outside && event.photo && doubled && effects.none {
                it is StageEffect.DoubleTap
            } -> "$event misses a double tap"
            was == G.TAP && !before.held && !event.outside && !(event.photo && doubled) && effects.none {
                it is StageEffect.Tap
            } -> "$event misses a tap"
            effects.any { it is StageEffect.DoubleTap } && after.memory.at != Long.MIN_VALUE -> "$event leaves the double tap armed"
            was == G.SWIPE && (count(StageEffect.Release::class) != 1 || outcomes != 0) -> "$event ends a swipe with ${effects.map {
                it::class.simpleName
            }}"
            was == G.DISMISS && outcomes != 1 -> "$event ends a dismiss with $outcomes outcomes"
            was == G.DISMISS && count(StageEffect.ResetArmed::class) != 1 -> "$event ends a dismiss without disarming"
            dragAway && !(before.config.hasDismiss && event.pastReach()) -> "$event drags away without the reach or the right"
            was == G.DISMISS && !dragAway && before.config.hasDismiss && event.pastReach() -> "$event settles a dismiss that passed the reach"
            was == G.DISMISS && effects.any {
                it is StageEffect.Follow || it is StageEffect.Grab
            } -> "$event moves the stage while ending"
            (was == G.PINCH || was == G.PAN) &&
                (
                    count(StageEffect.SettleHome::class) != 1 || count(StageEffect.ReleaseZoom::class) + count(StageEffect.CloseFullscreen::class) != 1 ||
                        outcomes != 0
                    ) ->
                "$event ends a zoom with ${effects.map { it::class.simpleName }}"
            was == G.PAN && effects.any { it is StageEffect.CloseFullscreen } -> "$event closes after a pan"
            effects.any { it is StageEffect.CloseFullscreen } &&
                !(before.pinchCloses && before.config.hasZoom && event.scale < 1f + rubber(PINCH_CLOSES - 1f, 1f)) ->
                "$event closes full screen without a shrunk, never zoomed pinch"
            was == G.PASS && effects.size != 1 -> "$event ends a pass with ${effects.map { it::class.simpleName }}"
            else -> null
        }
    }

    private fun property(fullscreen: Boolean, hasZoom: Boolean, hasDismiss: Boolean, memory: TapMemory) = PhaseProperty<StageTouch, Ev>(
        StageTouch(
            StageConfig(SLOP, REACH, COMMITS, FLING, DOUBLE_MIN, DOUBLE_MAX, fullscreen, hasZoom, hasDismiss),
            Offset.Zero,
            100L,
            memory,
            holding = fullscreen,
            pinchCloses = hasZoom,
        ),
        eventKinds,
        ::event,
        { touch: StageTouch -> touch.gesture to touch.over },
    ) { step, before, event ->
        violation(before, event, before.on(event.input()).effects, step(before, event))
    }

    private val configs = listOf(true, false).flatMap { fullscreen ->
        listOf(true, false).flatMap { zoom ->
            listOf(true, false).flatMap { dismiss ->
                listOf(TapMemory(), TapMemory(at = 20L, where = Offset(1f, 1f))).map { Triple(Triple(fullscreen, zoom, dismiss), it, 0) }
            }
        }
    }

    @Test
    fun seededRunsOfFingerEventsKeepEveryTouchInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        configs.forEachIndexed { index, (flags, memory, _) ->
            val (fullscreen, zoom, dismiss) = flags
            val found = property(fullscreen, zoom, dismiss, memory).hunt(::step, SEED + index, RUNS, RUN_LENGTH, visited)
            assertNull(found, "fullscreen=$fullscreen zoom=$zoom dismiss=$dismiss memory=$memory seed=${SEED + index}: $found")
        }
        val gestures = listOf(G.TAP, G.SWIPE, G.DISMISS, G.PINCH, G.PAN, G.PASS)
        val reached = visited.map { (it.first as Pair<*, *>).first }.toSet()
        assertEquals(gestures.toSet(), reached)
    }

    @Test
    fun aTableThatLeavesATouchRunningAfterItsEndIsFound() {
        val broken = { touch: StageTouch, event: Ev ->
            val reduced = touch.on(event.input())
            if (event is Ev.End && touch.gesture == G.SWIPE) reduced.touch.copy(over = false) else reduced.touch
        }
        assertTrue(checkNotNull(property(true, false, true, TapMemory()).hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    private companion object {
        const val SLOP = 8f
        const val SEED = 7
        const val RUNS = 300
        const val RUN_LENGTH = 30
        const val COMMITS = 194f
        const val FLING = 400f
        const val REACH = 96f
        const val FLY_SPEED = 500f
        const val DOUBLE_MIN = 40L
        const val DOUBLE_MAX = 300L
    }
}
