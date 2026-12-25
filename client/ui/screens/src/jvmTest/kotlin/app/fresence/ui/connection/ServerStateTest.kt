package app.fresence.ui.connection

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_IN_USE
import app.fresence.model.REASON_SERVER_ADDRESS
import app.fresence.model.REASON_SERVER_INSECURE
import app.fresence.model.REASON_SERVER_MOVING
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CURRENT = "cloud.example.com"

internal class MovingAgent(inner: Agent) : Agent by inner {
    override val model = MutableStateFlow(inner.model.value.copy(server = "https://$CURRENT"))
    val asked = mutableListOf<String>()
    var answer = CompletableDeferred<Unit>()

    override suspend fun useServer(address: String) {
        asked += address
        answer.await()
    }

    fun startLeaving() {
        model.value = model.value.copy(serverLeaving = true)
    }
}

class ServerStateTest : MainClockTest() {
    private val agent = MovingAgent(SampleAgent(DemoClock()))

    private fun TestScope.picker() = closing(ServerState(agent))

    private fun TestScope.asking(address: String) = picker().also {
        it.type(address)
        it.use()
        runCurrent()
    }

    @Test
    fun theFieldStartsWithTheCurrentServerWithoutItsScheme() = runTestOnMain {
        val ui = picker().ui.value

        assertEquals(CURRENT, ui.input)
        assertTrue(ui.canUse)
    }

    @Test
    fun theCurrentServerClosesTheSheetWithoutAskingAnyServer() = runTestOnMain {
        val picker = picker()

        picker.use()
        runCurrent()

        assertTrue(picker.ui.value.done)
        assertEquals(emptyList(), agent.asked)
    }

    @Test
    fun aBlankAddressCannotBeUsed() = runTestOnMain {
        val picker = asking("  ")

        assertFalse(picker.ui.value.canUse)
        assertEquals(emptyList(), agent.asked)
    }

    @Test
    fun aMoveStaysBusyAndASecondPressAsksNothing() = runTestOnMain {
        val picker = asking(" own.example.com ")

        picker.use()
        picker.type("other.example.com")
        runCurrent()

        assertTrue(picker.ui.value.busy)
        assertEquals(" own.example.com ", picker.ui.value.input)
        assertEquals(listOf("own.example.com"), agent.asked)

        agent.answer.complete(Unit)
        runCurrent()

        assertTrue(picker.ui.value.done)
        assertTrue(picker.ui.value.busy)
        assertFalse(picker.ui.value.canUse)
    }

    @Test
    fun aMoveThatStartedToLeaveTheOldServerCannotBeDismissed() = runTestOnMain {
        val picker = asking("own.example.com")
        assertTrue(picker.ui.value.dismissible)

        agent.startLeaving()
        runCurrent()

        assertFalse(picker.ui.value.dismissible)
    }

    @Test
    fun aRefusedServerSaysWhyAndKeepsTheAddressUntilItChanges() = runTestOnMain {
        val refusals = mapOf(
            ClientError.Offline to ServerProblem.Unreachable,
            ClientError.Failed(REASON_SERVER_ADDRESS) to ServerProblem.Address,
            ClientError.Failed(REASON_SERVER_INSECURE) to ServerProblem.Insecure,
            ClientError.Failed(REASON_SERVER_MOVING) to ServerProblem.Moving,
            ClientError.NotAllowed(REASON_ACCOUNT_IN_USE) to ServerProblem.InUse,
            ClientError.NotSent to ServerProblem.Failed,
        )
        val picker = asking("own.example.com")
        refusals.forEach { (error, problem) ->
            agent.answer.completeExceptionally(error)
            runCurrent()

            assertEquals(problem, picker.ui.value.problem)
            assertEquals("own.example.com", picker.ui.value.input)
            assertTrue(picker.ui.value.canUse)

            agent.answer = CompletableDeferred()
            picker.use()
            runCurrent()
            assertNull(picker.ui.value.problem)
        }
        agent.answer.completeExceptionally(ClientError.Offline)
        runCurrent()

        picker.type("own.example.org")

        assertNull(picker.ui.value.problem)
    }
}
