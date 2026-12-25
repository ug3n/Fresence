package app.fresence.ui.factory

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileVersion
import app.fresence.uikit.Chaos
import app.fresence.uikit.RestCheck
import app.fresence.uikit.chaos
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val TOUCHES = 90
private const val SEED = 20261223
private const val PHONE_WIDTH = 412f
private const val STAGE_HEIGHT = 560f
private const val PAGE_PX = 300f
private const val SETTLE_MS = 2_000L
private const val MAX_WAIT_FRAMES = 30
private const val FIRST_VERSIONS = 4
private const val LAST_VERSION = 12
private const val STEP_ONE_IN = 4
private const val VERSION_ONE_IN = 10
private const val MIN_TURNED = 10
private const val TURNED = "turned"
private const val STEPPED = "stepped"
private const val CAME = "a version came under the finger"
private val MADE_AT = Instant.parse("2026-12-23T09:00:00Z")

@OptIn(ExperimentalTestApi::class)
class FactoryVersionsChaosTest {
    private var page by mutableStateOf(stage(FIRST_VERSIONS))

    @Test
    fun hurriedSwipesStepsAndANewVersionUnderTheFingerRestOnTheVersionTheFactoryNames() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(Size(PHONE_WIDTH, STAGE_HEIGHT), testTimeout = twitchyTimeout(touches)) { turnVersions(touches) }
    }

    private fun ComposeUiTest.turnVersions(touches: Int) {
        val landing = Landing()
        setContent { MaterialTheme { TileStage(page, landing, FactoryEvents(onTurn = { page = page.copy(shown = it) })) } }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SETTLE_MS)
        val pager = onNode(SemanticsMatcher("scrolls sideways") { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null })

        fun offset() = pager.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()

        val named = RestCheck("version") {
            val drawn = offset() / PAGE_PX
            "page $drawn while version ${page.shown} is named".takeIf { abs(drawn - (page.shown!! - 1)) * PAGE_PX > 1f }
        }
        val run = chaos(SEED, touches, listOf(TURNED, STEPPED, CAME), cancels = true, rest = listOf(named)) {
            val before = page.shown
            if (random.nextInt(STEP_ONE_IN) == 0) step(this@turnVersions) else twitch(pager, PHONE_WIDTH, each = arrival(this))
            wait(MAX_WAIT_FRAMES)
            if (page.shown != before) played(TURNED)
            random.nextBoolean() && settle(::offset)
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(page.shown!! - 1, (offset() / PAGE_PX).roundToInt(), "the last touch rests on the named version")
        if (run.fixed) assertTrue(run.count(TURNED) >= MIN_TURNED, "only ${run.count(TURNED)} touches turned the version")
    }

    private fun Chaos.step(ui: ComposeUiTest) {
        val arrow = if (random.nextBoolean()) "Later version" else "Earlier version"
        note("press $arrow")
        ui.onAllNodesWithContentDescription(arrow)[0].performClick()
        played(STEPPED)
    }

    private fun arrival(run: Chaos): () -> Unit {
        var due = page.versions.size < LAST_VERSION && run.random.nextInt(VERSION_ONE_IN) == 0
        return {
            if (due) {
                due = false
                page = stage(page.versions.size + 1)
                run.note("version ${page.shown} came")
                run.played(CAME)
            }
        }
    }

    private fun stage(versions: Int) = FactoryPage.Stage(
        versions = (1..versions).map { TileVersion(it, "", MADE_AT) },
        shown = versions,
        line = FactoryLine.Note("Sole and laces"),
        preview = TilePreview(),
        scenes = emptyMap(),
        size = TileSize(2, 2),
        state = null,
        tone = null,
        living = null,
        knobs = emptyList(),
        tools = FactoryTool.entries,
        tool = null,
        working = false,
        button = FactoryButton.PLACE,
        linked = true,
        approving = null,
    )
}
