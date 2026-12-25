package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.editorState
import app.fresence.desktop.named
import app.fresence.desktop.onlyTheo
import app.fresence.desktop.pileRoom
import app.fresence.desktop.roomsHome
import app.fresence.desktop.theoStack
import app.fresence.desktop.withFirstHome
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.clip_edit
import app.fresence.ui.resources.clip_resume_short
import app.fresence.ui.resources.editor_detail
import app.fresence.ui.room.clip.CLIP_SEND_TAG
import app.fresence.ui.room.clip.CLIP_TRIM_PANEL_TAG
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.assertApart
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.test.fail

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val FULL_STACK = 10
private const val LONG_NOTE = "see you at eight by the corner cafe, bring the book"
private const val LONG_NAME = "Bartholomew Montgomery-Featherstonehaugh"
private const val SETTLE_MS = 2000L
private const val FRAME_MS = 16L
private const val FAB_BOTTOM = 56

private class Setting(val label: String, val fontScale: Float, val locale: String)

private val Settings = listOf(
    Setting("en x1.0", 1f, "en-US"),
    Setting("en x1.3", 1.3f, "en-US"),
    Setting("en x2.0", 2f, "en-US"),
    Setting("ru x1.3", 1.3f, "ru-RU"),
    Setting("ru x2.0", 2f, "ru-RU"),
)

// Music, computer, weather and note in Sample.friends: the panels with the most settings in one row.
private val PanelTiles = listOf(0, 1, 4, 6)

private val Notes = hasContentDescription(LONG_NOTE, substring = true)

private fun cardContent(): SemanticsMatcher {
    val details = runBlocking { getString(Res.string.editor_detail) }
    return SemanticsMatcher("text or the card toggle") {
        SemanticsProperties.Text in it.config || it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(details) == true
    }
}

// Layers drawn over the home screen (the sticker viewer, the full-screen post): the home beneath them is covered and is not swept.
private val AboveHome = SemanticsMatcher("a layer above the home screen") { node ->
    val container = node.parent
    container?.parent?.parent == null && container?.parent != null && container.children.first().id != node.id
}

private class KnownBug(val bug: String, val scene: String, val settings: List<String>, val problem: String)

// Real defects that need a visual change. An entry that stops matching fails the test: delete it. New problems are never added here.
private val KnownBugs = listOf<KnownBug>()

@OptIn(ExperimentalTestApi::class)
class ExtremeLayoutSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun personCardsStayInOnePiece() = everySetting("person cards") { setting ->
        home(setting, roomsHome(Sample.friends)) { assertTextsLaidOut() }
    }

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun longNamesStayInOnePiece() = everySetting("long names") { setting ->
        home(setting, roomsHome(Sample.friends) { it.named(Sample.theo, LONG_NAME).named(Sample.maya, LONG_NAME) }) { assertTextsLaidOut() }
    }

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/zero-rooms")
    fun theEmptyHomeStaysInOnePiece() = everySetting("empty home") { setting ->
        home(setting, roomsHome(null, edit = ::withFirstHome)) { assertTextsLaidOut() }
    }

    @Test
    @Snapshot("stickers#notes-in-a-row-on-the-card/full-stack")
    fun aFullStackOfLongNotesStaysOnTheCardAndOffItsContent() = everySetting("full stack") { setting ->
        home(setting, roomsHome(Sample.friends) { it.onlyTheo().theoStack(FULL_STACK, LONG_NOTE) }) {
            everyCheck({ assertInsideWindow(Notes) }, { assertApart(Notes, cardContent()) }, { assertTextsLaidOut() })
        }
    }

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun theOpenedPileOfLongNotesStaysInOnePiece() = everySetting("opened pile") { setting ->
        home(
            setting,
            roomsHome(Sample.friends) { it.pileRoom().theoStack(FULL_STACK, LONG_NOTE) },
            act = {
                onAllNodesWithText("Maya").onLast().performScrollTo()
                onAllNodesWithContentDescription(LONG_NOTE, substring = true).onLast().performScrollTo().performClick()
                mainClock.advanceTimeBy(SETTLE_MS)
            },
        ) {
            everyCheck({ assertInsideWindow(Notes) }, { assertTextsLaidOut(scope = AboveHome) })
        }
    }

    @Test
    @Snapshot("clip-recording#stop-opens-the-send-step/record-more")
    fun theClipTrimPanelStaysApartFromTheSendStepControls() = everySetting("clip trim panel") { setting ->
        val panel = hasTestTag(CLIP_TRIM_PANEL_TAG)
        val recordMore = hasClickAction() and hasAnyDescendant(hasText(runBlocking { getString(Res.string.clip_resume_short) }))
        val done = hasClickAction() and hasAnyDescendant(hasText(runBlocking { getString(Res.string.action_done) }))
        val send = hasTestTag(CLIP_SEND_TAG)
        val edit = hasText(runBlocking { getString(Res.string.clip_edit) }) and hasClickAction()
        rule.screen(
            PHONE_WIDTH,
            PHONE_HEIGHT,
            dark = true,
            make = { scope ->
                val clock = DemoClock()
                val base = sampleModel(clock.now())
                val first = base.rooms.first()
                val rooms = listOf("Friends", "Work colleagues", "Family", "Climbing club", "Neighbours").mapIndexed { i, name ->
                    if (i == 0) first.copy(name = RoomName(name)) else first.copy(id = RoomId("room-$i".encodeUtf8()), name = RoomName(name))
                }
                val control = ClipControl()
                val session = SnapshotClipSession(torchUnit = true) { control.now }
                val agent = SampleAgent(clock, base.copy(rooms = rooms))
                Take(control, session, SnapshotClipRecorder(session), PostState(agent, Sample.friends, clock, null))
            },
            act = { held ->
                mainClock.autoAdvance = false
                repeat(2) { mainClock.advanceTimeBy(FRAME_MS) }
                held.control.press()
                mainClock.advanceTimeBy(SETTLE_MS)
                held.control.release()
                mainClock.advanceTimeBy(SETTLE_MS)
                held.control.pause()
                mainClock.advanceTimeBy(SETTLE_MS)
                onNode(edit).performClick()
                mainClock.advanceTimeBy(SETTLE_MS)
                everyCheck(
                    { assertApart(panel, recordMore) },
                    { assertApart(panel, done) },
                    { assertApart(panel, send) },
                    { assertInsideWindow(panel, recordMore, done, send) },
                    { assertTextsLaidOut(scope = panel) },
                )
            },
            fontScale = setting.fontScale,
            capture = false,
        ) { held ->
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = FAB_BOTTOM.dp).size(ClipFabSize).onGloballyPositioned { held.control.fab = it })
                ClipOverlay(held.recorder, held.control, held.post)
            }
        }
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun theTilePanelStaysInOnePiece() = everySetting("tile panel") { setting ->
        everyCheck(
            *PanelTiles.map { tile ->
                {
                    rule.still().screen(
                        PHONE_WIDTH,
                        PHONE_HEIGHT,
                        dark = true,
                        make = editorState(Sample.friends, platform.builtinSources),
                        act = { state ->
                            state.select(EditorScope.Main)
                            waitForIdle()
                            onAllNodesWithTag(GRID_TILE_TAG)[tile].performClick()
                            waitForIdle()
                            val sheet = SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)
                            val title = onNode(sheet).fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
                            assertTextsLaidOut(scope = sheet, ignore = { it == "\"$title\"" })
                        },
                        fontScale = setting.fontScale,
                        capture = false,
                    ) { state -> CardEditor(state, platform, onBack = {}) }
                }
            }.toTypedArray(),
        )
    }

    private fun home(
        setting: Setting,
        make: (CoroutineScope) -> RoomsHomeHolders,
        act: DesktopComposeUiTest.() -> Unit = {},
        check: DesktopComposeUiTest.() -> Unit,
    ) = rule.still().screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = make,
        act = {
            act()
            check()
        },
        fontScale = setting.fontScale,
        capture = false,
    ) { home -> RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}) }

    private fun everyCheck(vararg checks: () -> Unit) {
        val failures = checks.mapNotNull { check ->
            try {
                check()
                null
            } catch (e: AssertionError) {
                e
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n") { it.message.orEmpty() })
    }

    private fun everySetting(scene: String, run: (Setting) -> Unit) {
        val known = KnownBugs.filter { it.scene == scene }
        val matched = mutableSetOf<KnownBug>()
        val failures = Settings.flatMap { setting ->
            val previous = Locale.getDefault()
            Locale.setDefault(Locale.forLanguageTag(setting.locale))
            try {
                run(setting)
                emptyList()
            } catch (e: AssertionError) {
                e.message.orEmpty().lines().filter { it.isNotBlank() && !it.endsWith(":") }.filterNot { line ->
                    known.filter { setting.label in it.settings && it.problem in line }.onEach(matched::add).isNotEmpty()
                }.map { "at ${setting.label}: $it" }
            } finally {
                Locale.setDefault(previous)
            }
        }
        val fixed = (known - matched).map { "known bug no longer happens, delete its entry: ${it.bug}" }
        if (failures.isNotEmpty() || fixed.isNotEmpty()) fail((failures + fixed).joinToString("\n"))
    }
}
