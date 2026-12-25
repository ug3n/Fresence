package app.fresence.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SwitchItem
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_auto_update
import app.fresence.uikit.theme.FresenceTheme
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ROW_WIDTH = 379
private const val ANDROID_TITLE_SCALE_AT_200_PERCENT = 1.75f
private const val ICON = "system_update"

@OptIn(ExperimentalTestApi::class)
class AboutToggleLabelTest : MainClockTest() {
    @Test
    fun theRussianAutoUpdateTitleIsNotBrokenInsideAWordAtTheLargestFontScale() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runOnMainClock {
                var title = ""
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, ANDROID_TITLE_SCALE_AT_200_PERCENT)) {
                        FresenceTheme(dynamicColors = null) {
                            title = stringResource(Res.string.about_auto_update)
                            Box(Modifier.width(ROW_WIDTH.dp)) {
                                SwitchItem(GroupPosition.SINGLE, ICON, IconTone.NEUTRAL, title, null, checked = true, onCheckedChange = {})
                            }
                        }
                    }
                }
                waitForIdle()
                val node = onNode(
                    SemanticsMatcher("is the title") { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
                    },
                    useUnmergedTree = true,
                ).fetchSemanticsNode()
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                val layout = results.single()
                val lines = List(layout.lineCount) { title.substring(layout.getLineStart(it), layout.getLineEnd(it, visibleEnd = true)) }
                assertEquals(title.split(' '), lines.flatMap { it.trim().split(' ') })
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
