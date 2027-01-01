package app.fresence.client.tiles

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.Network
import app.fresence.client.scenario
import app.fresence.model.InputReading
import app.fresence.model.mergeInputs
import fresence.content.v1.InputProblem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import fresence.content.v1.TileInput as InputObject

private const val ASKED = 1L

private suspend fun TestDevice.id() = checkNotNull(awaitModel { it.me != null }.me).device.bytes

private suspend fun TestDevice.held(): List<InputObject> = core.tileInputs.objects.first()

private suspend fun TestDevice.reads(read: InputRead, ago: kotlin.time.Duration = 0.seconds) {
    val id = id()
    val own = held().firstOrNull { it.device == id } ?: InputObject(tile = "chess", input = "rating", device = id)
    core.tileInputs.write(own.after(read, ASKED, core.serverClock.now() - ago))
}

private suspend fun TestDevice.await(what: String, seen: (InputReading) -> Boolean): InputReading =
    core.tileInputs.objects.map { mergeInputs(it, ASKED) }.awaitWhere(60.seconds, "$name sees $what", { it.toString() }, seen)

class TileInputScenarioTest {
    @After
    fun online() = harness.setOffline(false)

    @Test
    fun aValueAndAFailureOfTwoDevicesMeetOnAThird() = scenario {
        val (phone, tablet) = pair()
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)

        phone.reads(InputRead.Value(1500.0), ago = 5.minutes)
        tablet.await("the value") { it.value?.data_ == 1500.0 }
        tablet.reads(InputRead.Failed(InputProblem.INPUT_PROBLEM_UNREACHABLE))

        val seen = laptop.await("the failure") { it.failed }
        assertTrue(seen.value?.data_ == 1500.0, "the failure erased the good value: $seen")
    }

    @Test
    fun aWriteThatWaitedInAQueueDoesNotWinOverALaterRead() = scenario {
        val (phone, tablet) = pair()
        harness.setOffline(true)
        phone.reads(InputRead.Value(1400.0), ago = 1.hours)
        phone.kill()
        harness.setOffline(false)
        tablet.core.setNetwork(Network(available = true, metered = false))
        tablet.reads(InputRead.Value(1500.0))

        val reopened = harness.device("phone", home = phone.home)
        tablet.core.tileInputs.objects.awaitWhere(60.seconds, "the queued write arrives", { it.toString() }) { it.size == 2 }
        tablet.await("the later value") { it.value?.data_ == 1500.0 }
        reopened.await("the later value") { it.value?.data_ == 1500.0 }
    }

    private suspend fun pair(): Pair<TestDevice, TestDevice> {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        tablet.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }
        return phone to tablet
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
