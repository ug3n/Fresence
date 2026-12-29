package app.fresence.service

import android.app.Application
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

class RecordingPushHost :
    Application(),
    PushHost {
    val registrations = mutableListOf<String>()
    val wakes = mutableListOf<Pair<String, String>>()

    override fun pushRegistered(installationId: String) {
        registrations += installationId
    }

    override suspend fun wake(priority: String, originalPriority: String) {
        wakes += priority to originalPriority
    }

    var retriesLeft = 0

    override suspend fun retryWake(): Boolean = --retriesLeft <= 0
}

@RunWith(RobolectricTestRunner::class)
@Config(application = RecordingPushHost::class, sdk = [35])
class FresenceMessagingServiceTest {
    private val host = RuntimeEnvironment.getApplication() as RecordingPushHost
    private val service = Robolectric.setupService(FresenceMessagingService::class.java)

    @Test
    fun aRegisteredInstallationIdIsHandedToTheHost() {
        service.onRegistered("fid-2")

        assertEquals(listOf("fid-2"), host.registrations)
        assertEquals(emptyList(), host.wakes)
    }

    @Test
    fun aPushWakesTheHostAndReturnsOnlyOnceTheWakeIsOver() {
        service.onMessageReceived(RemoteMessage.Builder("fresence@fcm.googleapis.com").addData("w", "1").build())

        assertEquals(listOf("unknown" to "unknown"), host.wakes)
        assertEquals(emptyList(), host.registrations)
    }
}

class PushRegistrationTest {
    private val calls = mutableListOf<String>()
    private var allowed = true
    private var registers = 0
    private val registration = PushRegistration(
        allowed = { allowed },
        register = { registers++ },
        set = { calls += "set $it" },
        clear = { calls += "clear" },
    )

    @Test
    fun withNotificationsAllowedTheAppRegistersAndItsInstallationIdBecomesTheTarget() = runBlocking {
        registration.refresh()
        registration.registered("fid-1")

        assertEquals(1, registers)
        assertEquals(listOf("set fid-1"), calls)
    }

    @Test
    fun withdrawnNotificationsClearTheTargetAndIgnoreALateRegistration() = runBlocking {
        allowed = false

        registration.refresh()
        registration.registered("fid-2")

        assertEquals(0, registers)
        assertEquals(listOf("clear"), calls)
    }
}
