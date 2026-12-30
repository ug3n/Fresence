package app.fresence.card.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RollingCookieTest {
    private val film = Rect(20f, 10f, 216f, 74f)

    @Test
    fun theCookieRestsOnEveryPostInTheSamePosition() {
        val first = edge(cookiePath(film, CORNER, SIDE, 1f))
        repeat(12) { post ->
            val rested = edge(cookiePath(film, CORNER, SIDE, 1f, post * COOKIE_TURN))
            val off = first.zip(rested) { one, other -> (one - other).getDistance() }.max()
            assertTrue(off < 0.5f, "the cookie on post $post is $off off")
        }
    }

    @Test
    fun theCookieFillsItsSideAndTheFrameItsRect() {
        val cookie = cookiePath(film, CORNER, SIDE, 1f).getBounds()
        assertEquals(film.center.x, cookie.center.x, 1f)
        assertTrue(cookie.width in SIDE * 0.95f..SIDE + 0.5f && cookie.height in SIDE * 0.95f..SIDE + 0.5f, "a cookie of $SIDE takes $cookie")
        assertEquals(film, cookiePath(film, CORNER, SIDE, 0f).getBounds())
    }

    @Test
    fun theFrameOpensFromATurningCookieWithoutTilting() {
        for (turn in 0..80 step 5) {
            val edge = edge(cookiePath(film, CORNER, SIDE, 0.02f, turn.toFloat()))
            val tilt = edge.filter { abs(it.x - film.center.x) < film.width / 4 }.maxOf { minOf(abs(it.y - film.top), abs(it.y - film.bottom)) }
            assertTrue(tilt < 1f, "the frame is $tilt off its edge with the cookie turned by $turn")
        }
    }

    @Test
    fun theCookieGrowsOutOfTheFrameWithoutAJump() {
        val frame = edge(cookiePath(film, CORNER, SIDE, 0f)).toSet()
        val far = edge(cookiePath(film, CORNER, SIDE, 0.001f)).maxOf { point -> frame.minOf { (it - point).getDistance() } }
        assertTrue(far < 1.5f, "the outline jumps by $far as the frame starts to close")
    }

    @Test
    fun theShareOfThePostsUnderTheCookieAddsUpToOne() {
        assertEquals(listOf(0f, 0.75f, 0.25f, 0f), List(4) { cookieShare(1.25f, it) })
    }

    private fun edge(path: Path): List<Offset> {
        val measure = PathMeasure().apply { setPath(path, true) }
        return List(POINTS) { measure.getPosition(measure.length * it / POINTS) }
    }

    private companion object {
        const val CORNER = 16f
        const val SIDE = 68f
        const val POINTS = 720
    }
}
