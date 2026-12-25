package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.cat.CatAct
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.PersonCard
import app.fresence.ui.rooms.roomUi
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 360
private const val HEIGHT = 230
private const val PAW_ON_THE_EDGE = 2_000L
private const val PAW_RAISED = 2_900L
private const val BACK_TO_THE_ROOM = 1_500L
private const val SEES_THE_NAME = 4_500L

@OptIn(ExperimentalTestApi::class)
class CatSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private fun people(): List<PersonUi> {
        val clock = DemoClock()
        val room = checkNotNull(roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now()))
        return room.cards.filterIsInstance<PersonUi>()
    }

    private fun caught(act: CatAct, at: Long, on: (PersonUi) -> Boolean) = rule.screen(
        WIDTH,
        HEIGHT,
        dark = false,
        make = { RoomCat() },
        act = { cat ->
            mainClock.autoAdvance = false
            runOnUiThread { assertTrue(cat.play(act), "no card gave the cat a seat") }
            mainClock.advanceTimeBy(at)
            assertTrue(cat.out, "the cat is gone at $at ms")
        },
    ) { cat ->
        CompositionLocalProvider(LocalRoomCat provides cat) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                people().filter(on).forEach { PersonCard(it) }
            }
        }
    }

    @Test
    @Snapshot("room-cat#the-cat-keeps-the-card-readable")
    fun taps() = caught(CatAct.TAPS, PAW_ON_THE_EDGE) { it.card.name.value == "Theo" }

    @Test
    @Snapshot("room-cat#values-stay-true")
    fun number() = caught(CatAct.NUMBER, PAW_RAISED) { it.me }

    @Test
    @Snapshot("room-cat#the-cat-reacts-to-what-the-cards-show/music-plays")
    fun tail() = caught(CatAct.TAIL, BACK_TO_THE_ROOM) { it.me }

    @Test
    @Snapshot("room-cat#the-cat-reacts-to-changes-not-to-loading/friend-comes-online-in-front-of-the-person")
    fun wake() = caught(CatAct.WAKE, SEES_THE_NAME) { it.card.name.value == "Theo" }
}
