package app.fresence.client.tiles

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.Network
import app.fresence.client.scenario
import app.fresence.model.DeviceId
import app.fresence.model.InputReading
import app.fresence.model.mergeInputs
import fresence.content.v1.AllowedHost
import fresence.content.v1.ElementRef
import fresence.content.v1.InputProblem
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun aHostAllowedOnOneDeviceIsAllowedOnAnotherAndStaysSoAfterARestart() = scenario {
        TileApi.builtAs("0-dev")
        val (phone, tablet) = pair()
        val program = TileProgram(
            code = "tile({ api: 2, name: 'T', settings: { nick: { type: 'text', label: 'Nick', value: 'anna' } }, sample: { rating: { now: 1 } }, " +
                "render: ({ data }) => ({ nodes: [text(String(data.rating?.now ?? '-'), 0, 0, 12)] }) });",
            source = "source({ needs: { rating: { uses: ['nick'], every: '1h', url: s => 'https://chess.invalid/' + s.nick, read: a => a } } });",
        )
        val widget = Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_chess", device = tablet.id())))
        phone.editAccount(null) {
            it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(widget))), tiles = mapOf("chess" to program))
        }
        val asked = tablet.core.tiles.awaitedHosts.awaitWhere(60.seconds, "the tablet asks for the host", { it.toString() }) { it.isNotEmpty() }
        val hosts = listOf(AllowedHost(host = "chess.invalid", settings = listOf("nick")))
        assertEquals(mapOf("chess" to hosts), asked)

        phone.core.tiles.custom.allowTileHosts("chess", hosts)
        tablet.core.tiles.awaitedHosts.awaitWhere(60.seconds, "the tablet stops asking", { it.toString() }) { it.isEmpty() }

        tablet.kill()
        harness.setOffline(true)
        val reopened = harness.device("tablet", home = tablet.home)
        val held = checkNotNull(reopened.awaitModel(30.seconds) { "chess" in it.me?.content?.tiles.orEmpty() }.me).content
        assertEquals(hosts, held.allowedHosts("chess"))
    }

    @Test
    fun aLineOfOneComputerIsReadThereOnlyAndDrawnOnEveryDevice() = scenario {
        TileApi.builtAs("0-dev")
        val ranAtDesktop = CopyOnWriteArrayList<String>()
        val ranAtLaptop = CopyOnWriteArrayList<String>()
        val (phone, _) = pair()
        val desktop = harness.device("desktop", tileShell = { line, _ -> """{"load": 41}""".also { ranAtDesktop += line } })
        desktop.joinAccountOf(phone)
        val laptop = harness.device("laptop", tileShell = { line, _ -> """{"load": 99}""".also { ranAtLaptop += line } })
        laptop.joinAccountOf(phone)
        phone.putsLoadOf(desktop)
        laptop.editConfig { it.copy(tile_shells = mapOf("gpu" to "gpu-load")) }
        desktop.awaitStatus(TileStatus.AwaitsApproval(listOf("gpu-load")))
        listOf(phone, laptop).forEach { it.awaitStatus(TileStatus.Elsewhere) }
        assertEquals(emptyList(), ranAtDesktop.toList())

        desktop.editConfig { it.copy(tile_shells = mapOf("gpu" to "gpu-load")) }

        listOf(desktop, phone, laptop).forEach { it.awaitStatus(TileStatus.Drawn) }
        listOf(phone, laptop).forEach { device ->
            val read = device.held().single { it.tile == "gpu" }
            assertEquals(mapOf("load" to 41.0), read.value_?.data_)
            assertEquals(desktop.id(), read.device)
        }
        assertEquals(setOf("gpu-load"), ranAtDesktop.toSet())
        assertEquals(emptyList(), ranAtLaptop.toList())
    }

    @Test
    fun aLineOfARemovedComputerIsAskedForOnAnotherOneAndRunsOnceApprovedThere() = scenario {
        TileApi.builtAs("0-dev")
        val ranAtLaptop = CopyOnWriteArrayList<String>()
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop", tileShell = { _, _ -> """{"load": 41}""" })
        desktop.joinAccountOf(phone)
        val laptop = harness.device("laptop", tileShell = { line, _ -> """{"load": 99}""".also { ranAtLaptop += line } })
        laptop.joinAccountOf(phone)
        phone.putsLoadOf(desktop)
        laptop.editConfig { it.copy(tile_shells = mapOf("gpu" to "gpu-load")) }
        laptop.awaitStatus(TileStatus.Elsewhere)

        phone.core.revokeDevice(DeviceId(desktop.id()))
        laptop.awaitStatus(TileStatus.AwaitsApproval(listOf("gpu-load")))
        assertEquals(emptyList(), ranAtLaptop.toList())

        laptop.core.customTiles.approveTileLine("gpu", "gpu-load")
        listOf(laptop, phone).forEach { it.awaitStatus(TileStatus.Drawn) }
        val read = phone.held().single { it.tile == "gpu" && it.device == laptop.id() }
        assertEquals(mapOf("load" to 99.0), read.value_?.data_)
    }

    private suspend fun TestDevice.awaitStatus(status: TileStatus) =
        core.tiles.status.awaitWhere(60.seconds, "$name has the tile $status", { it.toString() }) { it["gpu"] == status }

    private suspend fun TestDevice.putsLoadOf(computer: TestDevice) {
        val program = TileProgram(
            code = "tile({ api: 2, name: 'T', sample: { gpu: { load: 9 } }, " +
                "render: ({ data }) => ({ nodes: [text(String(data.gpu?.load ?? '-'), 0, 0, 12)] }) });",
            source = "source({ needs: { gpu: { shell: 'gpu-load', every: '1m' } } });",
        )
        val widget = Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_gpu", device = computer.id())))
        editAccount(null) {
            it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(widget))), tiles = mapOf("gpu" to program))
        }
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
