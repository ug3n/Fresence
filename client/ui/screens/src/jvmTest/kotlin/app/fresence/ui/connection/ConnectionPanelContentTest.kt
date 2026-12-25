package app.fresence.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.model.ClientError
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomName
import app.fresence.model.UploadId
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ConnectionPanelContentTest {
    private val clock = DemoClock()
    private val upload = PendingTarget.Upload(UploadId("u1"), setOf(Sample.friends))
    private val failedPhoto = PendingRow(PendingWrite(PendingKind.Photo, upload, PendingState.Failed(ClientError.Offline)))
    private val waitingPhoto = PendingRow(PendingWrite(PendingKind.Photo, upload, PendingState.Waiting))
    private val calls = mutableListOf<String>()
    private val events = ConnectionPanelEvents(
        close = { calls += "close" },
        retryProblem = { calls += "retryProblem" },
        retry = { calls += "retry ${it.key}" },
        cancel = { calls += "cancel ${it.key}" },
        retryAccount = { calls += "retryAccount" },
    )

    private fun show(ui: ConnectionUi, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalNow provides mutableStateOf(clock.now())) {
                    Box(Modifier.fillMaxSize()) { ConnectionPanelContent(ui, open = true, anchor = { null }, events = events) }
                }
            }
        }
        waitForIdle()
        test()
    }

    @Test
    fun aFailedRowOffersRetryAndCancelThatReportTheirRow() = show(ConnectionUi(rows = listOf(failedPhoto))) {
        onNodeWithText("Retry").performClick()
        onAllNodesWithContentDescription("Cancel")[0].performClick()
        assertEquals(listOf("retry ${failedPhoto.key}", "cancel ${failedPhoto.key}"), calls)
    }

    @Test
    fun aWarningSaysWhoAndWhereAndOffersNothingToPress() = show(
        ConnectionUi(warnings = listOf(ServerWarning.Diverged(Sample.friends, "Friends"), ServerWarning.MemberFork(Sample.jonas, "Jonas"))),
    ) {
        onNodeWithText("Friends", substring = true).assertExists()
        onNodeWithText("Jonas", substring = true).assertExists()
        onAllNodesWithText("Retry").assertCountEquals(0)
        onAllNodesWithContentDescription("Cancel").assertCountEquals(0)
    }

    @Test
    fun aWaitingRowOffersNoRetry() = show(ConnectionUi(rows = listOf(waitingPhoto))) {
        onAllNodesWithText("Retry").assertCountEquals(0)
    }

    private fun join(roomName: String) = PendingRow(
        PendingWrite(PendingKind.Join, PendingTarget.Join("link", Sample.friends, RoomName(roomName), clock.now()), PendingState.Waiting),
    )

    @Test
    fun aJoinRowShowsTheRoomNameNotItsTypeName() = show(ConnectionUi(rows = listOf(join("Climbers")))) {
        onNodeWithText("Climbers, from the invite").assertExists()
    }

    @Test
    fun aJoinRowOfAnUnnamedRoomShowsTheDefaultRoomName() = show(ConnectionUi(rows = listOf(join("")))) {
        onNodeWithText("Friends, from the invite").assertExists()
    }
}
