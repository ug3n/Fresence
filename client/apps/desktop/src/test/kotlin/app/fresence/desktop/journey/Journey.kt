package app.fresence.desktop.journey

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import app.fresence.client.NextHarness
import app.fresence.desktop.installTestMediaDecoders
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.uikit.runDesktopComposeUiTest
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.time.Duration.Companion.minutes

private val REPORTS = Path.of(System.getProperty("fresence.journeyReports") ?: "build/reports/journeys")
private val JOURNEY_TIMEOUT = 3.minutes
private const val STEP_TIMEOUT_MS = 30_000L
private const val LOG_TAIL = 60

internal class DeviceSpec(
    val name: String,
    val phone: Boolean,
    val song: String?,
    val headphones: PairedHeadphones? = null,
    val powerSupply: Path? = null,
    val camera: ShootingCamera? = null,
    val sensors: Sensors? = null,
    val reportsFailedStartsTo: FeedbackChannel? = null,
)

internal fun computer(name: String, powerSupply: Path? = null, sensors: Sensors? = null, reportsFailedStartsTo: FeedbackChannel? = null) =
    DeviceSpec(name, phone = false, song = null, powerSupply = powerSupply, sensors = sensors, reportsFailedStartsTo = reportsFailedStartsTo)

internal fun phone(name: String, song: String? = null, headphones: PairedHeadphones? = null, camera: ShootingCamera? = null, sensors: Sensors? = null) =
    DeviceSpec(name, phone = true, song, headphones, camera = camera, sensors = sensors)

internal class JourneyFailure(message: String, cause: Throwable) : AssertionError(message, cause)

internal fun journey(
    title: String,
    vararg devices: DeviceSpec,
    ownNetworks: Boolean = false,
    serverEnv: Map<String, String> = emptyMap(),
    scenario: (List<Device>) -> Unit,
) {
    installTestMediaDecoders()
    NextHarness(spreadSources = ownNetworks, extraEnv = serverEnv).use { server ->
        server.start()
        Journey(title).use { journey ->
            journey.open(server.url, devices.toList()) {
                scenario(journey.devices)
                journey.step("no device logged an error") {
                    val errors = journey.devices.flatMap { device -> device.unexpectedErrors.map { "$device $it" } }
                    if (errors.isNotEmpty()) throw AssertionError(errors.joinToString())
                }
            }
        }
    }
}

internal class Journey(private val title: String) : AutoCloseable {
    private val opened = mutableListOf<Device>()
    private val done = mutableListOf<String>()
    val devices: List<Device> get() = opened

    @OptIn(ExperimentalTestApi::class)
    fun open(origin: String, left: List<DeviceSpec>, scenario: () -> Unit) {
        val spec = left.firstOrNull() ?: return scenario()
        val size = if (spec.phone) PhoneWindow else ComputerWindow
        runDesktopComposeUiTest(size.width, size.height, testTimeout = JOURNEY_TIMEOUT) {
            opened += Device(spec, this@Journey, this as SkikoComposeUiTest, origin)
            open(origin, left.drop(1), scenario)
        }
    }

    fun <T> step(name: String, action: () -> T): T = runCatching(action).onSuccess { done += name }.getOrElse { error ->
        throw error as? JourneyFailure ?: failure(name, error)
    }

    @OptIn(ExperimentalTestApi::class)
    fun await(what: String, window: ComposeUiTest, check: () -> Boolean) = window.waitUntil(what, STEP_TIMEOUT_MS) {
        opened.forEach { it.drawsNextTo(window) }
        check()
    }

    override fun close() = opened.forEach(Device::close)

    private fun failure(step: String, error: Throwable): JourneyFailure {
        val gaveUp = screens()
        val dir = REPORTS.resolve(title.replace(' ', '-')).toAbsolutePath().createDirectories()
        val shown = opened.filter(Device::isOpen).joinToString("\n") { device ->
            runCatching { ImageIO.write(device.picture(), "png", dir.resolve("$device.png").toFile()) }
            "$device shows: ${runCatching { device.texts() }.getOrElse { it.toString() }}"
        }
        val message = "$title: step \"$step\" failed: ${error.message}\n$shown\npictures and logs: $dir"
        val settled = screens()
        val logs = opened.joinToString("\n") { "== $it\n${it.engineState()}\n${it.log.lines.takeLast(LOG_TAIL).joinToString("\n")}" }
        val report = listOf(
            message,
            "done before it:\n${done.joinToString("\n")}",
            "== screens when it gave up\n$gaveUp",
            "== screens after the pictures\n$settled",
            logs,
            "== threads\n${threads()}\n",
        )
        Files.writeString(dir.resolve("failure.txt"), report.joinToString("\n\n"))
        return JourneyFailure(message, error)
    }

    private fun screens() = opened.filter(Device::isOpen).joinToString("\n") { device ->
        "$device: ${runCatching(device::screenState).getOrElse { it.toString() }}"
    }

    private fun threads() = Thread.getAllStackTraces().filterValues { it.isNotEmpty() }.entries.joinToString("\n\n") { (thread, stack) ->
        "${thread.name} ${thread.state}\n${stack.joinToString("\n") { "    at $it" }}"
    }
}
