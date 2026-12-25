package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import app.fresence.card.motion.TileProp

private const val BODY_HALF = 31f
internal const val GAP = 8f

internal class Stance(val scale: Float, val sits: Boolean = false) {
    val half: Float = BODY_HALF * scale
    val tall: Float = ((if (sits) SEATED else CHIN_UP) + EARS_TALL) * scale
}

internal sealed interface SeatWish {
    val seats: Int get() = 1

    data class AnyTile(override val seats: Int) : SeatWish

    data class RightOf(val prop: TileProp, val gap: Float) : SeatWish

    data object PlayingTile : SeatWish

    fun suits(shows: SeatShows): Boolean = when (this) {
        is AnyTile -> true
        PlayingTile -> shows.music
        is RightOf -> shows.number
    }
}

internal sealed interface CatStep {
    data class To(val beat: String) : CatStep

    data class ToNextSeat(val beat: String) : CatStep

    data object Leave : CatStep

    data object Gone : CatStep
}

internal class Cue(val ms: Int, val play: CatActor.() -> Unit)

internal class CatBeat(val id: String, val lasts: Int, val cues: List<Cue>, val then: CatStep, val stance: Stance, val enters: Look?)

private class CatAnswer(val beat: String, val taps: Int?, val from: String?)

enum class CatReason { QUIET, CAME_ONLINE }

internal class CatScene private constructor(
    val seat: SeatWish,
    val reason: CatReason,
    reach: Float,
    val beats: Map<String, CatBeat>,
    private val answers: List<CatAnswer>,
) {
    val first: CatBeat = beats.values.first()
    val half: Float = beats.values.maxOf { it.stance.half }
    val tall: Float = beats.values.maxOf { it.stance.tall }
    val clear: Float = maxOf(half + GAP, reach * beats.values.maxOf { it.stance.scale })

    fun answer(from: CatBeat, taps: Int): CatBeat? {
        val fitting = answers.filter { it.taps == null || it.taps == taps }
        val answer = fitting.firstOrNull { it.from == from.id } ?: fitting.firstOrNull { it.from == null }
        return answer?.let { beats[it.beat] }
    }

    class Script(private val stance: Stance) {
        private val beats = LinkedHashMap<String, CatBeat>()
        private val answers = mutableListOf<CatAnswer>()

        fun beat(id: String, lasts: Int, then: CatStep, stance: Stance = this.stance, enters: Look? = null, script: BeatScript.() -> Unit) {
            check(id !in beats) { "two beats are called $id" }
            beats[id] = CatBeat(id, lasts, BeatScript().apply(script).cues, then, stance, enters)
        }

        fun answer(to: String, taps: Int? = null, from: String? = null) {
            answers += CatAnswer(to, taps, from)
        }

        fun build(seat: SeatWish, reason: CatReason, reach: Float): CatScene {
            val named = answers.flatMap { listOfNotNull(it.from, it.beat) } + beats.values.mapNotNull { it.then.beat }
            check(beats.keys.containsAll(named)) { "no beat is called ${named - beats.keys}" }
            return CatScene(seat, reason, reach, beats, answers)
        }
    }
}

internal val CatStep.beat: String?
    get() = when (this) {
        is CatStep.To -> beat
        is CatStep.ToNextSeat -> beat
        CatStep.Leave, CatStep.Gone -> null
    }

internal fun catScene(
    stance: Stance,
    seat: SeatWish,
    reason: CatReason = CatReason.QUIET,
    reach: Float = HEAD_HALF,
    script: CatScene.Script.() -> Unit,
): CatScene = CatScene.Script(stance).apply(script).build(seat, reason, reach)

internal class BeatScript {
    val cues = mutableListOf<Cue>()

    private fun cue(ms: Int, play: CatActor.() -> Unit) {
        cues += Cue(ms, play)
    }

    fun at(ms: Int, pace: Float = 1f, change: Look.() -> Look) = cue(ms) { body.turn(pace, change) }

    fun hit(ms: Int, at: Offset, pace: Float, change: Look.() -> Look = { this }) = cue(ms) {
        val paw = aim(at)
        body.turn(pace) { if (paw == null) change() else change().copy(paw = paw) }
    }

    fun blink(vararg ms: Int) = ms.forEach { cue(it) { body.blink() } }

    fun push(ms: Int, by: Float, tilt: Float = 0f) = cue(ms) {
        tile.push(by)
        tile.tilt(tilt)
    }

    fun prop(ms: Int, move: PropMove) = cue(ms) { prop.start(move) }

    fun tail(ms: Int, out: Boolean) = cue(ms) { tail.go(if (out) 1f else 0f) }

    fun groove(ms: Int, on: Boolean) = cue(ms) { groove.go(if (on) 1f else 0f) }

    fun letGo(ms: Int) = at(ms, pace = 1.6f) { copy(paws = 0f, paw = PAW_REST) }

    fun dropDown(ms: Int) = at(ms, pace = 1.4f) { copy(up = UNDER, earL = 0.6f, earR = 0.6f) }
}

internal const val LET_GO_MS = 150

private val leaving = BeatScript().apply {
    prop(0, PropMove.RETURN)
    groove(0, on = false)
    letGo(0)
    dropDown(LET_GO_MS)
    tail(LET_GO_MS + 250, out = false)
}.cues

private const val LEAVE_MS = LET_GO_MS + 450
private const val LEAVE_WITH_TAIL_MS = 1_200

internal fun CatBeat.leave() = CatBeat("leave", if (stance.sits) LEAVE_WITH_TAIL_MS else LEAVE_MS, leaving, CatStep.Gone, stance, enters = null)
