package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.IntegrationsState
import app.fresence.model.SessionState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.warmStrings
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Runner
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
private val RowTitles = listOf("Rooms", "Devices", "Photos and clips", "Widgets", "App", "About")
private val AppTitles = listOf("Integrations", "Keyboard shortcuts", "Wake friends' phones")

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
        onNodeWithText("App").assertDoesNotExist()
        onNodeWithText("About").assertDoesNotExist()
    }

    @Test
    fun aRowWithAScreenIsShown() = runSkikoOnMainClock {
        show(onMedia = {}, onAbout = {})

        onNodeWithText("Photos and clips").assertExists()
        onNodeWithText("About").assertExists()
        onNodeWithText("App").assertDoesNotExist()
    }

    @Test
    fun theTopLevelKeepsTheAppRowsOneLevelDeeper() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onMedia = {}, onApp = {}, onWidgets = {}, onAbout = {})
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        RowTitles.forEach { onNodeWithText(it).assertExists() }
        AppTitles.forEach { onNodeWithText(it).assertDoesNotExist() }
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
        listOf("Rooms", "Devices", "App").forEach { onNodeWithText(it).assertDoesNotExist() }
    }

    private fun ComposeUiTest.app(agent: Agent, onServer: (() -> Unit)? = null) {
        val state = closing(SettingsState(agent, "0.9.0"))
        val links = AppLinks(onEnergy = {}, onServer = onServer, onIntegrations = {}, onShortcuts = {})
        setContent { MaterialTheme { WithRunner { AppPage(state, BarePlatform(), links, onBack = {}) } } }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
    }

    @Test
    fun theAppPageHoldsTheRowsTheTopLevelDropped() = runSkikoOnMainClock {
        app(SampleAgent(DemoClock()))

        AppTitles.forEach { onNodeWithText(it).assertExists() }
        listOf("Rooms", "Devices", "Photos and clips", "About").forEach { onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun theIntegrationsRowNamesTheConnectedProviders() = runSkikoOnMainClock {
        app(SampleAgent(DemoClock()))

        onNodeWithText("IQAir").assertExists()
        onNodeWithText("Not connected").assertDoesNotExist()
    }

    @Test
    fun theIntegrationsRowSaysNotConnectedWhenNoKeyIsHeld() = runSkikoOnMainClock {
        val sample = SampleAgent(DemoClock())
        app(object : Agent by sample {
            override val integrations = MutableStateFlow(IntegrationsState())
        })

        onNodeWithText("Not connected").assertExists()
        onNodeWithText("IQAir").assertDoesNotExist()
    }

    @Test
    fun theLookRowHasASummaryLikeTheOthers() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme { WithRunner { SettingsPage(state, BarePlatform(), onBack = {}, onRooms = {}, onDevices = {}, onView = {}) } }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

        onNodeWithText("Quick buttons, cat, app icon").assertExists()
    }

    @Test
    fun theServerRowOnAppNamesTheServerAndAsksForTheSheet() = runSkikoOnMainClock {
        var asked = 0
        app(SampleAgent(DemoClock(), sampleModel(DemoClock().now()).copy(server = "https://fresence.example.com"))) { asked++ }

        onNodeWithText("fresence.example.com").assertExists()
        onNodeWithText("Server").performScrollTo().performClick()

        assertEquals(1, asked)
    }

    @Test
    fun aDeviceWithoutAnAccountStillReachesTheServerThroughApp() = runSkikoOnMainClock {
        var asked = 0
        val model = sampleModel(DemoClock().now()).copy(me = null, session = SessionState.NoAccount)
        app(SampleAgent(DemoClock(), model)) { asked++ }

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
        onNodeWithText("About").performClick()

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
                            onMedia = {}, onApp = {}, onWidgets = {}, onAbout = {},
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
        onNodeWithText("About").assertExists()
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
                                onMedia = {}, onApp = {}, onWidgets = {}, onAbout = {},
                            )
                        }
                    }
                }
            }
            repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
            onNodeWithText("About").assertExists()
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
