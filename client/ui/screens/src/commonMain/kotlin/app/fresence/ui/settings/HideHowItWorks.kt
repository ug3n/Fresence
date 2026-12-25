@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hide_example_hidden
import app.fresence.ui.resources.hide_example_no_address
import app.fresence.ui.resources.hide_example_whole_word
import app.fresence.ui.resources.hide_example_window
import app.fresence.ui.resources.hide_how
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val ExampleChipWidth = 92.dp
private const val EXAMPLE_TITLE = "Tinder | Dating - Google Chrome"

private class RuleExample(val rule: String, val hides: Boolean, val verdict: StringResource)

private val RuleExampleCases = listOf(
    RuleExample("tinder", hides = true, Res.string.hide_example_hidden),
    RuleExample("tind*", hides = true, Res.string.hide_example_hidden),
    RuleExample("tinder.com", hides = false, Res.string.hide_example_no_address),
    RuleExample("tind", hides = false, Res.string.hide_example_whole_word),
)

@Composable
internal fun HowWordsWork(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(Res.string.hide_how), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        Text(stringResource(Res.string.hide_example_window, EXAMPLE_TITLE), style = MaterialTheme.typography.labelLarge)
        RuleExampleCases.forEach { example ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(ChipCorner),
                    color = colors.onSurface.copy(alpha = CHIP_ALPHA),
                    modifier = Modifier.width(ExampleChipWidth),
                ) {
                    Text(example.rule, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
                Symbol(if (example.hides) "check" else "close", tint = if (example.hides) colors.primary else colors.error)
                Text(stringResource(example.verdict), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}
