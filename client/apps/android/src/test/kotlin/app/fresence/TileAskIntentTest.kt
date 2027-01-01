package app.fresence

import android.content.Intent
import app.fresence.model.scene.KnobValue
import app.fresence.ui.model.TileAskRequest
import fresence.content.v1.Tap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val ASK = "app.fresence.action.ASK_TILE"

class TileAskIntentTest {
    private val extras = tileAskExtras("water", Tap(act = "add", number = 2.0))

    @Test
    fun aWidgetTapNamesTheTileTheActAndItsValue() {
        assertEquals(TileAskRequest("water", "add", KnobValue.Amount(2.0)), tileAskOf(ASK, 0, extras::get))
    }

    @Test
    fun anIntentRepeatedFromRecentsDoesNotAskAgain() {
        assertNull(tileAskOf(ASK, Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY, extras::get))
    }

    @Test
    fun anotherActionOrAMissingOrBrokenExtraAsksNothing() {
        assertNull(tileAskOf(Intent.ACTION_VIEW, 0, extras::get))
        for (missing in extras.keys) assertNull(tileAskOf(ASK, 0) { name -> extras[name].takeIf { name != missing } })
        assertNull(tileAskOf(ASK, 0) { name -> if (name == "tap") "/w" else extras[name] })
    }
}
