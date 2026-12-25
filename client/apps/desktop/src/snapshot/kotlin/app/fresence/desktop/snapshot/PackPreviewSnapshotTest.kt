package app.fresence.desktop.snapshot

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.desktop.failedPackPreviewState
import app.fresence.desktop.packPreviewState
import app.fresence.model.ClientError
import app.fresence.ui.editor.PackPreviewSheet
import app.fresence.ui.platform.LayoutClass
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 390
private const val PHONE_HEIGHT = 844
private const val DESKTOP_WIDTH = 1920
private const val DESKTOP_HEIGHT = 1080
private val Missing = setOf("uptime", "memory")

@OptIn(ExperimentalTestApi::class)
class PackPreviewSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-with-every-value")
    fun fullPhone() = preview(emptySet(), PHONE_WIDTH, PHONE_HEIGHT, dark = false)

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-with-tiles-the-recipient-has-no-value-for")
    fun emptyTilesPhone() = preview(Missing, PHONE_WIDTH, PHONE_HEIGHT, dark = false)

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-with-tiles-the-recipient-has-no-value-for")
    fun emptyTilesPhoneDark() = preview(Missing, PHONE_WIDTH, PHONE_HEIGHT, dark = true)

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-with-tiles-the-recipient-has-no-value-for")
    fun emptyTilesDesktop() = preview(Missing, DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = false, LayoutClass.DESKTOP)

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-that-does-not-open")
    fun offlinePhone() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, failedPackPreviewState(ClientError.Offline), check = TextsLaidOut) {
        PackPreviewSheet(it, onDismiss = {})
    }

    @Test
    @Snapshot("client-card-editor#pack-link-opens-a-preview/pack-that-does-not-open")
    fun removedPackPhone() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = false,
        failedPackPreviewState(ClientError.NotFound("pack_missing")),
        check = TextsLaidOut,
    ) {
        PackPreviewSheet(it, onDismiss = {})
    }

    private fun preview(missing: Set<String>, width: Int, height: Int, dark: Boolean, layout: LayoutClass = LayoutClass.PHONE) =
        rule.screen(width, height, dark, packPreviewState(missing), check = TextsLaidOut) { PackPreviewSheet(it, onDismiss = {}, layout = layout) }
}
