package app.fresence.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.card.geometry.GridSize
import app.fresence.card.motion.LocalTileMotion
import app.fresence.desktop.audit.AuditCell
import app.fresence.desktop.audit.AuditSnapshot
import app.fresence.desktop.audit.AuditTile
import app.fresence.desktop.audit.AuditTiles
import app.fresence.desktop.audit.FontScales
import app.fresence.desktop.audit.PhoneCell
import app.fresence.desktop.audit.RussianLabels
import app.fresence.desktop.audit.auditTag
import app.fresence.desktop.audit.isCut
import app.fresence.desktop.audit.overflowsOnPurpose
import app.fresence.desktop.audit.shapes
import app.fresence.desktop.audit.textLayout
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.withEventThreadHeld
import fresence.content.v1.TileShape
import kotlinx.datetime.TimeZone
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

private const val SCENE_DP = 400
private const val FRAME_NS = 50_000_000L
private const val SETTLE_FRAMES = 10
private const val TOLERANCE_DP = 1f
private const val SHEET_LOCALE = "ru-RU"

private class CellText(val text: String, val bounds: Rect, val cut: Boolean)

private fun SemanticsNode.withDescendants(): List<SemanticsNode> =
    if (!layoutInfo.isPlaced) emptyList() else listOf(this) + children.flatMap { it.withDescendants() }

private fun SemanticsNode.placedTexts(): List<CellText> = withDescendants().mapNotNull { node ->
    val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    CellText(text, node.boundsInRoot, node.textLayout()?.isCut() == true)
}

private fun Rect.leaves(outer: Rect) = left < outer.left - TOLERANCE_DP || top < outer.top - TOLERANCE_DP ||
    right > outer.right + TOLERANCE_DP || bottom > outer.bottom + TOLERANCE_DP

private fun Rect.crosses(other: Rect) = intersect(other).let { it.width > TOLERANCE_DP && it.height > TOLERANCE_DP }

private val String.isOneWord get() = none(Char::isWhitespace)

class TileFitTest {
    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun everyTileFormFitsItsTexts() {
        val problems = withEventThreadHeld { withLocale(SHEET_LOCALE) { AuditTiles.flatMap { problemsIn(it) } } }
        if (problems.isNotEmpty()) {
            fail(
                "Tile texts do not fit, see the sheets from tools/build/gradle :desktopApp:render --tests '*TileAuditScenes*' in unsynced/app/render/audit:\n" +
                    problems.joinToString("\n"),
            )
        }
    }

    @Test
    fun theNewYearGreetingIsNotCutAtALargeFont() {
        val problems = withEventThreadHeld {
            withLocale(SHEET_LOCALE) { AuditTiles.filter { it.widget.season != null }.flatMap { problemsIn(it, wholePhrases = true) } }
        }
        assertEquals(emptyList(), problems)
    }

    private fun problemsIn(tile: AuditTile, wholePhrases: Boolean = false): List<String> {
        val cells = tile.sizes.flatMap { size ->
            tile.shapes(size).flatMap { shape -> FontScales.flatMap { font -> tile.snapshots.map { CellCase(size, shape, it, font) } } }
        }
        val snapshotOf = cells.associate { auditTag(tile, it.size, it.shape, it.snapshot, it.font) to it.snapshot }
        val now = tile.snapshots.first().now
        return ImageComposeScene(SCENE_DP, SCENE_DP, Density(1f)) {
            CompositionLocalProvider(LocalNow provides mutableStateOf(now), LocalZone provides TimeZone.UTC, LocalTileMotion provides false) {
                MaterialTheme(typography = fresenceTypography()) {
                    Column(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)) {
                        cells.forEach { AuditCell(tile, it.size, it.shape, it.snapshot, RussianLabels, PhoneCell, it.font) }
                    }
                }
            }
        }.use { scene ->
            repeat(SETTLE_FRAMES) { scene.render(it * FRAME_NS).close() }
            repeat(SETTLE_FRAMES) { scene.render((SETTLE_FRAMES + it) * FRAME_NS).close() }
            scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.withDescendants() }.flatMap { node ->
                val tag = node.config.getOrNull(SemanticsProperties.TestTag)
                val snapshot = snapshotOf[tag] ?: return@flatMap emptyList()
                cellProblems(node.boundsInRoot, node.placedTexts(), snapshot, wholePhrases).map { "$tag: $it" }
            }
        }
    }

    private fun cellProblems(tile: Rect, texts: List<CellText>, snapshot: AuditSnapshot, wholePhrases: Boolean): List<String> = texts.flatMap { text ->
        listOfNotNull(
            "\"${text.text}\" is cut".takeIf { text.cut && (wholePhrases || text.text.isOneWord) && !snapshot.overflowsOnPurpose },
            "\"${text.text}\" leaves the tile".takeIf { text.bounds.leaves(tile) },
        )
    } + texts.flatMapIndexed { i, a -> texts.drop(i + 1).filter { a.bounds.crosses(it.bounds) }.map { "\"${a.text}\" overlaps \"${it.text}\"" } }
}

private class CellCase(val size: GridSize, val shape: TileShape, val snapshot: AuditSnapshot, val font: Float)

private fun <T> withLocale(tag: String, block: () -> T): T {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(tag))
    return try {
        block()
    } finally {
        Locale.setDefault(previous)
    }
}
