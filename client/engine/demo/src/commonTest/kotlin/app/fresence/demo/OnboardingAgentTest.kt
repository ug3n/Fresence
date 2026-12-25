package app.fresence.demo

import app.fresence.model.ClientError
import app.fresence.model.SessionState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingAgentTest {
    private val agent = OnboardingAgent(DemoClock())

    @Test
    fun itStartsWithoutAnAccount() {
        val model = agent.model.value

        assertEquals(SessionState.NoAccount, model.session)
        assertNull(model.me)
        assertTrue(model.rooms.isEmpty())
    }

    @Test
    fun creatingTheAccountMovesToReadyWithAnEmptyOwnCardAndNoRooms() = runTest {
        agent.createAccount("  Zed ")

        val model = agent.model.value
        assertEquals(SessionState.Online, model.session)
        val me = assertNotNull(model.me)
        assertEquals("Zed", me.content.main_card?.name)
        assertTrue(me.content.main_card?.layout?.row.orEmpty().isEmpty())
        assertTrue(me.content.main_card?.layout?.detail.orEmpty().isEmpty())
        assertEquals(1, me.devices.size)
        assertTrue(model.rooms.isEmpty())
        assertTrue(model.cards.isEmpty())
    }

    @Test
    fun aSecondAccountAndABlankNameAreRefused() = runTest {
        assertFailsWith<ClientError.Failed> { agent.createAccount(" ") }
        assertEquals(SessionState.NoAccount, agent.model.value.session)

        agent.createAccount("Zed")

        assertFailsWith<ClientError.Failed> { agent.createAccount("Zed again") }
    }

    @Test
    fun nothingWorksBeforeTheAccountExists() = runTest {
        assertFailsWith<ClientError.NotAllowed> { agent.createRoom("Early") }
    }

    @Test
    fun theFirstRoomOfANewAccountIsOwnedByIt() = runTest {
        agent.createAccount("Zed")

        val room = agent.createRoom("Home")

        val model = agent.model.value
        assertEquals(room, model.rooms.single().id)
        assertEquals(setOf(model.me?.account), model.cards.getValue(room).keys)
    }
}
