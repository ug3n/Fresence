package app.fresence.desktop.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.cat.CAT_HEAD_TAG
import app.fresence.card.cat.CatAct
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.rooms.PersonCard
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private const val FILM_SCALE = 2f
private const val FILM_WIDTH = 390
private const val FILM_HEIGHT = 500
private const val COMES_AT = 400
private const val ARRIVES_AT = 900
private const val GREETS_AT = 1_300
private const val APPROACH_MS = 240
private const val PRESS_MS = 80
private const val SWAT_MS = 475

private class Finger(val ms: Int, val swatted: Boolean = false)

private class Film(val act: CatAct, val fingers: List<Finger>, val arrives: Boolean) {
    private val comesAt = if (arrives) GREETS_AT else COMES_AT
    val cat = RoomCat()
    var ms by mutableIntStateOf(0)
    val spots = mutableStateMapOf<Int, Offset>()

    fun step(scene: ImageComposeScene, now: Int) {
        val before = ms
        ms = now
        fun passes(at: Int) = at in (before + 1)..now
        if (passes(comesAt)) assertTrue(cat.play(act), "no card in the film has a seat")
        for (finger in fingers) {
            if (passes(finger.ms - APPROACH_MS)) scene.head()?.let { spots[finger.ms] = it }
            val at = spots[finger.ms] ?: continue
            if (passes(finger.ms)) scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
            if (passes(finger.ms + PRESS_MS)) scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
        }
    }

    fun seen(person: PersonUi, first: Boolean): PersonUi =
        if (arrives && first && ms < ARRIVES_AT) person.copy(presence = MemberPresence.LastSeen(FsClock.now() - 3.hours)) else person

    fun draw(scope: DrawScope) = fingers.forEach { finger -> spots[finger.ms]?.let { scope.finger(finger, it / FILM_SCALE) } }

    private fun ImageComposeScene.head(): Offset? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == CAT_HEAD_TAG }?.center

    private fun DrawScope.finger(finger: Finger, at: Offset) {
        val since = ms - finger.ms
        val shown = eased((since + APPROACH_MS) / 120f)
        val from = lerp(at + Offset(10f, 34f), at, eased((since + APPROACH_MS) / 220f))
        val pressed = eased((since + 50) / 50f) * (1f - eased((since - 90) / 90f))
        if (finger.swatted) {
            val away = clamp01((since - SWAT_MS) / 260f)
            touch(lerp(from, at + Offset(-80f, 110f), 1f - (1f - away) * (1f - away)), pressed, shown * (1f - away * away))
        } else {
            touch(from, pressed, shown * (1f - eased((since - 150) / 200f)))
        }
    }

    private fun DrawScope.touch(at: Offset, press: Float, alpha: Float) {
        val radius = (19f - 4f * press) * density
        drawCircle(Color.Gray, radius, at * density, alpha = (0.42f + 0.2f * press) * alpha)
        drawCircle(Color.Black, radius + 1.2f * density, at * density, alpha = 0.22f * alpha, style = Stroke(1.2f * density))
        drawCircle(Color.White, radius, at * density, alpha = 0.85f * alpha, style = Stroke(1.4f * density))
    }

    private fun eased(t: Float) = clamp01(t).let { it * it * (3f - 2f * it) }
}

class CatFilm {
    private val home = listOf(FsMe) + FsFriends.take(2)

    private fun film(
        name: String,
        act: CatAct,
        durationMs: Int,
        fingers: List<Finger> = emptyList(),
        people: List<PersonUi> = FsFriends.take(3),
        arrives: Boolean = false,
    ) {
        val film = Film(act, fingers, arrives)
        ImageComposeScene((FILM_WIDTH * FILM_SCALE).toInt(), (FILM_HEIGHT * FILM_SCALE).toInt(), Density(FILM_SCALE)) {
            FsLocals {
                FsThemed(FsLight) {
                    CompositionLocalProvider(LocalRoomCat provides film.cat) {
                        Box(Modifier.fillMaxSize()) {
                            Column(
                                Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                people.forEachIndexed { i, person -> PersonCard(film.seen(person, first = i == 0)) }
                            }
                            Canvas(Modifier.fillMaxSize()) { film.draw(this) }
                        }
                    }
                }
            }
        }.use { scene ->
            scene.settle()
            saveVideo("room-cat/$name", scene, durationMs, step = { film.step(scene, it) })
        }
    }

    @Test
    fun taps() = film("taps", CatAct.TAPS, 10_600, listOf(Finger(2_100), Finger(3_300), Finger(4_600, swatted = true), Finger(6_900)))

    @Test
    fun untouched() = film("taps-untouched", CatAct.TAPS, 9_000)

    @Test
    fun number() = film("number", CatAct.NUMBER, 11_000, people = home)

    @Test
    fun tail() = film("tail", CatAct.TAIL, 9_000, people = home)

    @Test
    fun tailTapped() = film("tail-tapped", CatAct.TAIL, 11_000, listOf(Finger(2_400), Finger(6_000)), home)

    @Test
    fun wake() = film("wake", CatAct.WAKE, 10_000, arrives = true)
}
