package app.fresence.ui.rooms

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals

class StickerNoticeTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())
    private val model = agent.model.value

    @Test
    fun theNoticeNamesTheAuthorAndTheRoom() = runTest {
        val notice = stickerNotice(model, Sample.friends, Sample.theo)
        assertEquals(StickerNotice(Sample.friends, "New sticker from Theo", "On your card in Friends"), notice)
    }

    @Test
    fun anAuthorWithoutACardIsAFriend() = runTest {
        val stranger = AccountId("stranger".encodeUtf8())
        assertEquals("New sticker from Friend", stickerNotice(model, Sample.friends, stranger).title)
    }

    @Test
    fun anUnnamedOrMissingRoomIsLeftOutOfTheText() = runTest {
        val unnamed = model.copy(rooms = model.rooms.map { if (it.id == Sample.friends) it.copy(name = RoomName("  ")) else it })
        assertEquals("On your card", stickerNotice(unnamed, Sample.friends, Sample.theo).text)
        assertEquals("On your card", stickerNotice(model.copy(rooms = emptyList()), Sample.friends, Sample.theo).text)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aTapOnTheNoticeOpensItsRoom() = runSkikoOnMainClock {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val app = AppState(agent, "0.30.1", actions) {}
        val opens = Channel<RoomId>(Channel.CONFLATED)
        setContent { TestShell(app, BarePlatform(), actions, computer = false, roomOpens = opens.receiveAsFlow()) }
        val office = { onAllNodesWithText("Office").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("Office")[0].isDisplayed() }
        waitForIdle()
        assertEquals(false, office())

        opens.trySend(Sample.office)

        waitUntil(timeoutMillis = 20_000, condition = office)
    }
}
