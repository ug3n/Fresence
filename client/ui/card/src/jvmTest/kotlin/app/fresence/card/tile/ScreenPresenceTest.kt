package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SETTLE_MS = 500L

@OptIn(ExperimentalTestApi::class)
class ScreenPresenceTest {
    private fun ComposeUiTest.show(sectionHeight: FloatState): () -> Boolean {
        var visible: () -> Boolean = { false }
        setContent {
            Box(Modifier.size(200.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val height = (placeable.height * sectionHeight.floatValue).toInt()
                            layout(placeable.width, height) { placeable.placeRelative(0, 0) }
                        },
                ) {
                    val presence = rememberScreenPresence()
                    visible = { presence.visible }
                    Box(Modifier.fillMaxWidth().height(100.dp).then(presence.tracker))
                }
            }
        }
        return visible
    }

    @Test
    fun aSectionClippedToNothingIsOffScreenEvenWhenItsContentIsPlaced() = runComposeUiTest {
        val fraction = mutableFloatStateOf(0f)
        val visible = show(fraction)
        mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse(visible(), "content placed inside a zero-height clip counts as on screen")
    }

    @Test
    fun aSectionOpenedAfterwardsIsOnScreen() = runComposeUiTest {
        val fraction = mutableFloatStateOf(0f)
        val visible = show(fraction)
        mainClock.advanceTimeBy(SETTLE_MS)
        fraction.floatValue = 1f
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(visible(), "content in an open section is not on screen")
    }
}
