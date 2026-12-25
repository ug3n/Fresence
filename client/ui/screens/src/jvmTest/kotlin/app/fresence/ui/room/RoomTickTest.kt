package app.fresence.ui.room

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.kind
import app.fresence.card.tile.showsSeries
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Start = Instant.parse("2026-11-08T12:00:00Z")
private const val TICKS = 5

internal object IdleClipRecorder : ClipRecorder {
    override val permitted = true
    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = FakeClipSession().apply { records = false }
}

internal class CountingPlatform : BarePlatform() {
    override val clipRecorder: ClipRecorder = IdleClipRecorder
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class RoomTickTest {
    private fun ticksLeaveCardsAlone(withOwnMedia: Boolean, step: Duration) = runComposeUiTest {
        val original = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        val room = original.copy(
            cards = original.cards.map { card ->
                if (withOwnMedia || card !is PersonUi || !card.me) {
                    card
                } else {
                    card.copy(
                        card = card.card.copy(
                            row = card.card.row.filter { !it.widget.kind.showsSeries },
                            detail = card.card.detail.filter { !it.widget.kind.showsSeries },
                        ),
                    )
                }
            },
        )
        val runs = CardRuns()
        val ticker = mutableStateOf(Start)
        Composer.setTracer(runs)
        try {
            setContent {
                MaterialTheme {
                    val runner = rememberRunner(rememberCoroutineScope())
                    TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                        RoomCards(room, onUpdate = {}, onLeave = {})
                    }
                }
            }
            waitForIdle()
            assertTrue(runs.count > 0)
            val settled = runs.count
            repeat(TICKS) { tick ->
                ticker.value = Start + step * (tick + 1)
                waitForIdle()
            }
            assertEquals(settled, runs.count, "cards with equal data recomposed on a clock tick")
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun secondTicksLeaveCardsAloneWithOwnMedia() = ticksLeaveCardsAlone(withOwnMedia = true, 1.seconds)

    @Test
    fun secondTicksLeaveCardsAloneWithoutOwnMedia() = ticksLeaveCardsAlone(withOwnMedia = false, 1.seconds)

    @Test
    fun minuteTicksLeaveCardsWithEqualDataAlone() = ticksLeaveCardsAlone(withOwnMedia = true, 1.minutes)
}
