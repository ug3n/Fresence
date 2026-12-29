package app.fresence.media

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private typealias ShowFrame = (ImageBitmap, Duration, Duration) -> Unit

class FakeClipEngine(
    val length: Duration = 10.seconds,
    private val firstFrameAfter: Duration = Duration.ZERO,
    private val failsIn: (String) -> Boolean = { false },
    private val soundIn: (String) -> Boolean = { true },
) : ClipDecoder {
    data class Start(val file: String, val sound: Boolean, val from: Duration?)

    private inner class Player(val file: String, val sound: Boolean, val held: StateFlow<Duration?>, val muted: StateFlow<Boolean>) {
        @Volatile var seen = clock.value

        @Volatile var position = held.value ?: Duration.ZERO

        @Volatile var shown = false

        val volume get() = if (sound && shown && !muted.value && held.value == null) 1f else 0f
    }

    private val clock = MutableStateFlow(Duration.ZERO)
    private val players = ConcurrentHashMap<Any, Player>()
    val starts = CopyOnWriteArrayList<Start>()
    val reachedSeeks = CopyOnWriteArrayList<Pair<String, Duration>>()
    val failures = CopyOnWriteArrayList<String>()

    fun advance(by: Duration) {
        clock.value += by
        val until = System.nanoTime() + CATCH_UP_NS
        while (players.values.any { it.seen < clock.value } && System.nanoTime() < until) Thread.yield()
    }

    fun running(file: String) = players.values.count { it.file == file }

    fun volume(file: String) = players.values.filter { it.file == file }.maxOfOrNull { it.volume } ?: 0f

    fun position(file: String) = players.values.filter { it.file == file && it.shown }.maxOfOrNull { it.position }

    fun frameAt(file: String, at: Duration) = ImageBitmap(FRAME_SIDE, FRAME_SIDE).apply {
        Canvas(this).drawRect(0f, 0f, FRAME_SIDE.toFloat(), FRAME_SIDE.toFloat(), Paint().apply { color = colorAt(file, at) })
    }

    fun colorAt(file: String, at: Duration) = Color(red = shadeOf(file), green = (at / length).toFloat().coerceIn(0f, 1f), blue = FILE_BLUE)

    fun positionIn(pixel: Color): Duration? = if (abs(pixel.blue - FILE_BLUE) > PIXEL_SLACK) null else length * pixel.green.toDouble()

    fun shows(file: String, pixel: Color) = abs(pixel.blue - FILE_BLUE) <= PIXEL_SLACK && abs(pixel.red - shadeOf(file)) <= PIXEL_SLACK

    private fun shadeOf(file: String) = 0.2f + (file.hashCode().mod(SHADES)) * 0.6f / SHADES

    override fun firstFrame(file: String) = frameAt(file, Duration.ZERO)

    override fun hasSound(file: String) = soundIn(file)

    override suspend fun play(file: String, sound: Boolean, limit: Duration?, pausedAt: StateFlow<Duration?>, show: ShowFrame) =
        play(file, sound, limit, pausedAt, MutableStateFlow(null), MutableStateFlow(false), MutableStateFlow(IntSize.Zero), show)

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        lastSeek: StateFlow<SeekRequest?>,
        muted: StateFlow<Boolean>,
        box: StateFlow<IntSize>,
        show: ShowFrame,
    ) {
        val key = Any()
        val player = Player(file, sound, pausedAt, muted)
        starts += Start(file, sound, pausedAt.value)
        players[key] = player
        try {
            if (failsIn(file)) {
                failures += file
                error("fake engine failed on $file")
            }
            val opened = clock.value
            var last = opened
            var answered: SeekRequest? = null
            combine(clock, pausedAt, lastSeek, ::Triple).first { (now, held, asked) ->
                var ended = false
                if (now >= opened + firstFrameAfter) {
                    val target = held ?: asked?.takeIf { it !== answered }?.at
                    if (target != null) {
                        if (!player.shown || target != player.position) {
                            player.position = target
                            reachedSeeks += file to target
                            show(frameAt(file, target), target, length)
                        }
                    } else {
                        if (player.shown) player.position += now - last
                        if (player.position >= length) {
                            if (sound) ended = true else player.position = Duration.ZERO
                        }
                        show(frameAt(file, player.position.coerceAtMost(length)), player.position.coerceAtMost(length), length)
                    }
                    player.shown = true
                    if (asked?.at == player.position) answered = asked
                }
                last = now
                player.seen = now
                ended
            }
        } finally {
            players.remove(key)
        }
    }

    private companion object {
        const val FRAME_SIDE = 8
        const val FILE_BLUE = 0.75f
        const val PIXEL_SLACK = 0.04f
        const val SHADES = 4
        const val CATCH_UP_NS = 2_000_000_000L
    }
}
