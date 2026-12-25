package app.fresence.desktop.explore

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.ui.room.CardLanes
import app.fresence.ui.rooms.PersonCard
import kotlin.test.Test

private const val LEAVE_AT_MS = 500
private const val BACK_AT_MS = 1700
private const val VIDEO_MS = 2800

// A member's card leaves the room at 500 ms and comes back at 1700 ms (`first-screens/card-leave-real.mp4`, `-slow.mp4`).
class CardLeaveMockups {
    @Test
    fun leave() {
        val at = mutableIntStateOf(0)
        val leaver = FsPeople[1].account
        fsFilm("card-leave", VIDEO_MS, at) {
            val gone = at.intValue in LEAVE_AT_MS until BACK_AT_MS
            val people = FsPeople.filter { !gone || it.account != leaver }
            CardLanes(
                people,
                keyOf = { it.account.bytes.hex() },
                minLaneWidth = 320.dp,
                gap = 12.dp,
                animateMoves = false,
                modifier = Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(12.dp),
                leave = { true },
            ) { PersonCard(it, showStickers = false) }
        }
    }
}
