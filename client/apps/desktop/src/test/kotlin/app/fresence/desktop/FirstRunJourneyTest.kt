package app.fresence.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import app.fresence.client.NextHarness
import app.fresence.client.RecordingLog
import app.fresence.ui.app.AppStage
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runDesktopComposeUiTest
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertTrue

private val RUN_DIR: String? = System.getProperty("fresence.journey")?.takeIf { it.isNotBlank() }
private const val FAILURES_FILE = "failures.txt"
private const val STEP_TIMEOUT_MS = 30_000L
private const val HOME_TIMEOUT_MS = 2_000L
private const val NAME = "Ann"

private class Cell(val scale: Float, val width: Int, val height: Int) {
    override fun toString() = "${scale}x-${width}x$height"
}

private val Cells = listOf(Cell(1f, 1280, 800), Cell(1f, 900, 600), Cell(1.25f, 1366, 720), Cell(2f, 2560, 1080))

private val Samples = hasText("Example friend")
private val Rename = hasContentDescription("Change name")

// A fresh install on the real desktop core against the test server: home with the card at once, the account made in the
// background, a rename in the card, per cell with a picture of every step under the run dir. A failed step is listed in
// failures.txt.
@OptIn(ExperimentalTestApi::class)
class FirstRunJourneyTest {
    @Test
    fun aFreshInstallReachesTheHomeScreenInEveryCell() {
        val run = assumeNotNull(RUN_DIR)
        val failures = mutableListOf<String>()
        val harness = NextHarness().also { it.start() }
        try {
            Cells.forEach { cell -> failures += walk(harness, cell, Path.of(run).resolve("own-room").resolve(cell.toString())) }
        } finally {
            harness.close()
        }
        Path.of(run).createDirectories()
        Files.writeString(Path.of(run).resolve(FAILURES_FILE), failures.joinToString("\n"))
        assertTrue(failures.isEmpty(), "journey cells failed:\n${failures.joinToString("\n")}")
    }

    private fun assumeNotNull(run: String?): String {
        assumeTrue("set -Pjourney=<dir> to run the journey", run != null)
        return checkNotNull(run)
    }

    private fun walk(harness: NextHarness, cell: Cell, steps: Path): List<String> {
        steps.createDirectories()
        val failures = mutableListOf<String>()
        val log = RecordingLog("journey")
        val scope = CheckedScope()
        val core = testDesktopCore(Files.createTempDirectory("fresence-journey"), scope, log, origin = harness.url)
        var number = 0
        try {
            core.start()
            runDesktopComposeUiTest(width = cell.width, height = cell.height) {
                fun shot(name: String) {
                    val file = steps.resolve("%02d-%s.png".format(++number, name)).toFile()
                    ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
                }

                fun step(name: String, action: () -> Unit) {
                    try {
                        action()
                        shot(name)
                    } catch (e: AssertionError) {
                        failures += "$cell $name: ${e.message}"
                    } catch (e: ComposeTimeoutException) {
                        failures += "$cell $name: ${e.message}"
                    }
                }

                setContent {
                    val client by core.client.collectAsState()
                    val current = client
                    if (current != null) {
                        CompositionLocalProvider(LocalDensity provides Density(cell.scale)) {
                            MainContent(current.state, DesktopPlatform(), scope, shown = true)
                        }
                    }
                }
                step("home") {
                    waitUntil("home", HOME_TIMEOUT_MS) {
                        core.client.value?.state?.ui is AppStage.Home && onAllNodes(Samples).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                step("account") { waitUntil("account", STEP_TIMEOUT_MS) { core.client.value?.core?.model?.value?.me != null } }
                step("rename") {
                    onNode(Rename).performClick()
                    onNode(hasSetTextAction()).performTextReplacement(NAME)
                    onNode(hasSetTextAction()).performImeAction()
                    waitUntil("renamed", STEP_TIMEOUT_MS) { core.client.value?.core?.model?.value?.me?.content?.main_card?.name == NAME }
                }
            }
            failures += log.errors.map { "$cell error log: $it" }
        } finally {
            core.close()
            scope.finish()
        }
        return failures
    }
}
