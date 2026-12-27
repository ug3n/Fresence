package app.fresence.desktop.snapshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SAMPLE_REJECTED_KEY
import app.fresence.demo.SampleAgent
import app.fresence.model.IQAIR
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.settings.IntegrationKeysEvents
import app.fresence.ui.settings.IntegrationKeysState
import app.fresence.ui.settings.IntegrationsContent
import app.fresence.ui.settings.IntegrationsPage
import app.fresence.ui.settings.IntegrationsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 360
private const val PAGE_HEIGHT = 1100
private const val HEIGHT_ABOVE_KEYBOARD = 340
private const val GALLERY_HEIGHT = 2000

@OptIn(ExperimentalTestApi::class)
private val LockedGalleryBugs = textsLaidOutExcept(
    KnownTextBug(
        "2026-12-15",
        "locked air tile in the editor gallery: the \"Connect IQAir\" label overlaps the preview text \"Good\" (possibly by design)",
        Regex(""""Good" .* overlaps "Connect IQAir""""),
    ),
)

@OptIn(ExperimentalTestApi::class)
class IntegrationsSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    private fun agent(own: Boolean) = SampleAgent(DemoClock()).also { agent ->
        runBlocking { if (!own) agent.removeIntegrationKey(IQAIR) }
    }

    @Test
    @Snapshot("integrations#key-in-account-data")
    fun notConnected() = page(IntegrationsNone)

    @Test
    @Snapshot("integrations#key-is-checked-when-added/wrong-key")
    fun keyEntryWithError() = rule.screen(
        PHONE_WIDTH,
        PAGE_HEIGHT,
        dark = true,
        make = { scope ->
            IntegrationKeysState(agent(own = false)).also {
                it.connect(IQAIR)
                it.typed(SAMPLE_REJECTED_KEY)
                it.save()
            }
        },
        act = { waitUntil { it.ui.entry?.problem != null } },
        check = TextsLaidOut,
    ) { IntegrationsPage(it, onBack = {}) }

    @Test
    @Snapshot("integrations#key-is-checked-when-added")
    fun keyEntry() = rule.screen(
        PHONE_WIDTH,
        PAGE_HEIGHT,
        dark = true,
        make = { _ -> IntegrationKeysState(agent(own = false)).also { it.connect(IQAIR) } },
        check = TextsLaidOut,
    ) { IntegrationsPage(it, onBack = {}) }

    @Test
    @Snapshot("integrations#key-is-checked-when-added")
    fun rejectedKeyAboveTheKeyboard() = rule.screen(
        PHONE_WIDTH,
        HEIGHT_ABOVE_KEYBOARD,
        dark = true,
        make = { _ ->
            IntegrationKeysState(agent(own = false)).also {
                it.connect(IQAIR)
                it.typed(SAMPLE_REJECTED_KEY)
                it.save()
            }
        },
        act = { waitUntil { it.ui.entry?.problem != null } },
        check = { onNodeWithText("Open IQAir").assertHeightIsAtLeast(56.dp) },
    ) { IntegrationsPage(it, onBack = {}) }

    @Test
    @Snapshot("integrations#key-in-account-data/key-added-on-the-pc")
    fun connected() = page(IntegrationsOwn)

    @Test
    @Snapshot("integrations#revocation")
    fun removeKeyDialog() = page(IntegrationsOwn.removing(), DialogTextsLaidOut)

    @Test
    @Snapshot("integrations#own-key-unlocks-tiles/no-own-key")
    fun galleryWithTheAirTileLocked() = gallery(agent(own = false), LockedGalleryBugs)

    @Test
    @Snapshot("integrations#own-key-unlocks-tiles")
    fun galleryWithTheAirTileUnlocked() = gallery(agent(own = true), TextsLaidOut)

    private fun page(ui: IntegrationsUiState, check: DesktopComposeUiTest.() -> Unit = TextsLaidOut) =
        rule.screen(PHONE_WIDTH, PAGE_HEIGHT, dark = true, make = { ui }, check = check) {
            IntegrationsContent(it, IntegrationKeysEvents(), onBack = {})
        }

    private fun gallery(agent: SampleAgent, check: DesktopComposeUiTest.() -> Unit) = rule.screen(
        PHONE_WIDTH,
        GALLERY_HEIGHT,
        dark = true,
        make = { scope: CoroutineScope -> EditorState(agent, platform.builtinSources, Sample.friends) },
        check = check,
    ) {
        CompositionLocalProvider(LocalTileMotion provides false) {
            CardEditor(it, platform, onBack = {}, startBrowsing = true, onIntegrations = {})
        }
    }
}
