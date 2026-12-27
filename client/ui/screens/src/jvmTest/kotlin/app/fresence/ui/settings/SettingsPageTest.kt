package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.IntegrationsState
import app.fresence.model.SessionState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.CommandShell
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.warmStrings
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Runner
import app.fresence.uikit.plainText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceCaches
import org.jetbrains.compose.resources.ResourceReader
import org.jetbrains.compose.resources.clearBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PHONE_WIDTH = 360f
private const val PHONE_HEIGHT = 640f
private const val SETTLE_FRAMES = 12
private const val ROWS_PER_FRAME_BOUND = 3
private val RowTitles = listOf("Rooms", "Devices", "Photos and clips", "Widgets", "Advanced", "About Fresence")
private val AdvancedTitles = listOf("Hidden", "Integrations", "View and gestures", "Keyboard shortcuts", "Wake friends' phones")

private object ShellPlatform : BarePlatform() {
    override val commandShell = CommandShell.SH
    override val shellModule = "/opt/fresence/shell"
}

private fun prompt(look: String): String {
    val module = ShellPlatform.shellModule
    return """
        Add Fresence tiles to my desktop shell's widgets. The Fresence module is in $module (import "file://$module"). Read $module/guide.md first and follow it.
        Look of the built-in tiles: $look.
        Look at my shell, name the files you will touch, offer ways to pick tiles if the shell has no widget list, and wait for my answer. Then wire the module and draw the built-in tiles.
        Work on the samples in $module/samples: do not run `fresence get` or `fresence watch` and do not screenshot live cards.
    """.trimIndent()
}

@OptIn(ExperimentalComposeUiApi::class)
private class RecordingClipboard : Clipboard {
    var entry: ClipEntry? = null
        private set

    override val nativeClipboard: NativeClipboard get() = error("only the shared entry is written")

    override suspend fun getClipEntry(): ClipEntry? = entry

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        entry = clipEntry
    }
}

@OptIn(InternalComposeTracingApi::class)
private class RowRuns : CompositionTracer {
    val rows = mutableListOf(0)

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (info.startsWith("app.fresence.ui.SettingsRow (")) rows[rows.lastIndex]++
    }

    override fun traceEventEnd() {}

    fun nextFrame() {
        rows += 0
    }
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class SettingsPageTest : MainClockTest() {
    private fun androidx.compose.ui.test.ComposeUiTest.show(onMedia: (() -> Unit)? = null, onAbout: (() -> Unit)? = null) {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onMedia = onMedia, onAbout = onAbout)
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun anUnreadablePhotoTurnsThePickButtonRedInsteadOfShowingANotice() = runSkikoOnMainClock {
        mainClock.autoAdvance = false
        lateinit var runner: Runner
        val base = SampleAgent(DemoClock())
        val agent = object : Agent by base {
            override suspend fun avatarPreview(path: String): ByteArray = throw ClientError.Failed("photo_unreadable")
        }
        val state = closing(SettingsState(agent, "test"))
        val platform = object : BarePlatform() {
            override val photoSources = object : PhotoSources {
                override val sources = listOf(PhotoSource.GALLERY)
                override suspend fun pick(source: PhotoSource) = "broken.jpg"
            }
        }
        setContent {
            MaterialTheme {
                WithRunner {
                    ProfilePage(state, platform, onBack = {})
                    runner = LocalRunner.current
                    NoticeHost(runner.notices)
                }
            }
        }
        onNodeWithContentDescription("Profile photo").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("Gallery").performClick()
        mainClock.advanceTimeBy(32)
        mainClock.advanceTimeBy(500)

        onNodeWithText("Not readable").assertExists()
        onNodeWithText("Gallery").assertDoesNotExist()
        assertNull(runner.notices.shown)
    }

    @Test
    fun rowsWithoutAScreenAreNotShown() = runSkikoOnMainClock {
        show()

        onNodeWithText("Rooms").assertExists()
        onNodeWithText("Devices").assertExists()
        onNodeWithText("Photos and clips").assertDoesNotExist()
        onNodeWithText("Advanced").assertDoesNotExist()
        onNodeWithText("About Fresence").assertDoesNotExist()
    }

    @Test
    fun aRowWithAScreenIsShown() = runSkikoOnMainClock {
        show(onMedia = {}, onAbout = {})

        onNodeWithText("Photos and clips").assertExists()
        onNodeWithText("About Fresence").assertExists()
        onNodeWithText("Advanced").assertDoesNotExist()
    }

    @Test
    fun theTopLevelKeepsTheAdvancedRowsOneLevelDeeper() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onMedia = {}, onAdvanced = {}, onWidgets = {}, onAbout = {})
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        RowTitles.forEach { onNodeWithText(it).assertExists() }
        AdvancedTitles.forEach { onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun tappingTheProfileCardOpensTheProfile() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        var opened = false
        setContent {
            MaterialTheme {
                WithRunner {
                    SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onProfile = { opened = true })
                }
            }
        }
        waitForIdle()

        onNodeWithText("Nika").performClick()

        assertTrue(opened, "the card did not open the profile")
        onNodeWithText("Delete account").assertDoesNotExist()
    }

    @Test
    fun theProfilePageHoldsThePhotoNameTagAndDeleteAccount() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent { MaterialTheme { WithRunner { ProfilePage(state, BarePlatform(), onBack = {}) } } }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        listOf("Name", "Tag", "Delete account").forEach { onNodeWithText(it).assertExists() }
        onNodeWithContentDescription("Profile photo").assertExists()
        listOf("Rooms", "Devices", "Advanced").forEach { onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun theAdvancedPageHoldsTheRowsTheTopLevelDropped() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}, onShortcuts = {})
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        AdvancedTitles.forEach { onNodeWithText(it).assertExists() }
        listOf("Rooms", "Devices", "Photos and clips", "About Fresence").forEach { onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun theShellRowIsThereOnlyWhileTheLocalApiIsOn() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        var opened = false
        setContent {
            MaterialTheme {
                WithRunner {
                    AdvancedPage(state, ShellPlatform, onBack = {}, onConnectShell = { opened = true })
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Connect your shell").assertDoesNotExist()

        val localApi = onAllNodes(isToggleable()).onFirst()
        localApi.performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Connect your shell").performScrollTo().performClick()
        assertTrue(opened, "the row did not open the page")

        localApi.performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Connect your shell").assertDoesNotExist()
    }

    @Test
    fun theCopiedPromptNamesTheModuleAndTheChosenLook() = runSkikoOnMainClock {
        val clipboard = RecordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme { WithRunner { ConnectShellPage(checkNotNull(ShellPlatform.shellModule), onBack = {}) } }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        onNodeWithText("Copy prompt").performClick()
        waitForIdle()
        assertEquals(prompt("like Fresence"), clipboard.entry?.plainText())

        onNodeWithText("My shell's style").performClick()
        waitForIdle()
        onNodeWithText("Copied, paste it to your agent").performClick()
        waitForIdle()
        assertEquals(prompt("the style of the shell"), clipboard.entry?.plainText())
    }

    private fun androidx.compose.ui.test.ComposeUiTest.advanced(agent: Agent) {
        val state = closing(SettingsState(agent, "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}, onShortcuts = {})
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
    }

    @Test
    fun theIntegrationsRowNamesTheConnectedProviders() = runSkikoOnMainClock {
        advanced(SampleAgent(DemoClock()))

        onNodeWithText("IQAir").assertExists()
        onNodeWithText("Not connected").assertDoesNotExist()
    }

    @Test
    fun theIntegrationsRowSaysNotConnectedWhenNoKeyIsHeld() = runSkikoOnMainClock {
        val sample = SampleAgent(DemoClock())
        advanced(object : Agent by sample {
            override val integrations = MutableStateFlow(IntegrationsState())
        })

        onNodeWithText("Not connected").assertExists()
        onNodeWithText("IQAir").assertDoesNotExist()
    }

    @Test
    fun theViewRowHasASummaryLikeTheOthers() = runSkikoOnMainClock {
        advanced(SampleAgent(DemoClock()))

        onNodeWithText("Holiday look, room cat").assertExists()
    }

    private fun ComposeUiTest.about(model: AppModel, onServer: () -> Unit) {
        val agent = SampleAgent(DemoClock(), model)
        val state = closing(SettingsState(agent, "0.9.0"))
        val feedback = closing(FeedbackState(agent, null, state.version))
        setContent {
            MaterialTheme { WithRunner { AboutPage(state, feedback, BarePlatform(), {}, {}, {}, {}, onBack = {}, onServer = onServer) } }
        }
        waitForIdle()
    }

    @Test
    fun theServerRowOnAboutNamesTheServerAndAsksForTheSheet() = runSkikoOnMainClock {
        var asked = 0
        about(sampleModel(DemoClock().now()).copy(server = "https://fresence.example.com")) { asked++ }

        onNodeWithText("fresence.example.com").assertExists()
        onNodeWithText("Server").performScrollTo().performClick()

        assertEquals(1, asked)
    }

    @Test
    fun aDeviceWithoutAnAccountStillReachesTheServerThroughAbout() = runSkikoOnMainClock {
        var asked = 0
        val model = sampleModel(DemoClock().now()).copy(me = null, session = SessionState.NoAccount)
        about(model) { asked++ }

        onNodeWithText("Server").performScrollTo().performClick()

        assertEquals(1, asked)
    }

    @Test
    fun aDeviceWithoutAnAccountHasTheAboutRowInSettings() = runSkikoOnMainClock {
        var opened = 0
        val model = sampleModel(DemoClock().now()).copy(me = null, session = SessionState.NoAccount)
        val state = closing(SettingsState(SampleAgent(DemoClock(), model), "0.9.0"))
        setContent {
            MaterialTheme { WithRunner { SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onAbout = { opened++ }) } }
        }
        waitForIdle()

        onNodeWithContentDescription("Back").assertExists()
        onNodeWithText("About Fresence").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun theHiddenAppsRowIsATitledRowWithTheCountForItsSummary() = runSkikoOnMainClock {
        setContent { MaterialTheme { HiddenApps(listOf("slack")) {} } }
        onNodeWithText("Apps").assertExists()
        onNodeWithText("1 app").assertExists()
    }

    @Test
    fun theFirstComposedFrameTakesOnlyTheRowsInViewAndTheRestFollowAFewPerFrame() = runSkikoOnMainClock(Size(PHONE_WIDTH, PHONE_HEIGHT)) {
        mainClock.autoAdvance = false
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        val runs = RowRuns()
        Composer.setTracer(runs)
        try {
            setContent {
                MaterialTheme {
                    WithRunner {
                        SettingsPage(
                            state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {},
                            onMedia = {}, onAdvanced = {}, onWidgets = {}, onAbout = {},
                        )
                    }
                }
            }
            repeat(SETTLE_FRAMES) {
                mainClock.advanceTimeByFrame()
                runs.nextFrame()
            }
        } finally {
            Composer.setTracer(null)
        }
        val composing = runs.rows.filter { it > 0 }
        val inView = RowTitles.count { title ->
            onAllNodesWithText(title).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.let { it.height > 0f } == true
        }
        assertTrue(composing.first() <= inView, "the first frame composing rows composed ${composing.first()} rows, $inView are in view: ${runs.rows}")
        assertTrue(composing.size > 1, "the rows arrive in more than one frame: ${runs.rows}")
        assertTrue(composing.all { it <= ROWS_PER_FRAME_BOUND }, "no frame composes more than $ROWS_PER_FRAME_BOUND rows: ${runs.rows}")
        onNodeWithText("About Fresence").assertExists()
    }

    @OptIn(InternalResourceApi::class, ExperimentalResourceApi::class)
    private fun readsOfTheFirstFrames(warm: Boolean): List<String> {
        val reads = mutableListOf<String>()
        ResourceCaches.clearBlocking()
        if (warm) runBlocking { warmStrings() }
        runSkikoOnMainClock {
            mainClock.autoAdvance = false
            val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
            setContent {
                val base = LocalResourceReader.current
                val reader = remember(base) {
                    object : ResourceReader by base {
                        override suspend fun readPart(path: String, offset: Long, size: Long): ByteArray {
                            reads += "$path@$offset"
                            return base.readPart(path, offset, size)
                        }
                    }
                }
                CompositionLocalProvider(LocalResourceReader provides reader) {
                    MaterialTheme {
                        WithRunner {
                            SettingsPage(
                                state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {},
                                onMedia = {}, onAdvanced = {}, onWidgets = {}, onAbout = {},
                            )
                        }
                    }
                }
            }
            repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
            onNodeWithText("About Fresence").assertExists()
        }
        return reads
    }

    @Test
    fun aColdPageReadsItsStringsInItsFirstFrames() {
        assertTrue(readsOfTheFirstFrames(warm = false).isNotEmpty())
    }

    @Test
    fun onceWarmedThePageReadsNoStringInItsFirstFrames() {
        assertEquals(emptyList(), readsOfTheFirstFrames(warm = true))
    }
}
