package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.SeriesItem
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.assertTextsLaidOut
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertTrue

private const val PHONE_WIDTH = 360
private const val SETTLE_MS = 600L
private const val LARGEST_FONT = 2f

@OptIn(ExperimentalTestApi::class)
class FreshPillLayoutTest : MainClockTest() {
    private val items = listOf(SeriesItem.Shot("a", Photo(), null), SeriesItem.Reel(ClipPost("b", Clip()), null))

    private fun ComposeUiTest.pill(fresh: Boolean, fontScale: Float) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    val seen = if (fresh) emptySet() else items.mapTo(HashSet()) { it.id }
                    Box(Modifier.width(PHONE_WIDTH.dp)) { FreshPill(pillStack(items, seen), expands = true, onOpen = {}) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun anUnseenPostOlderThanTheThumbsKeepsThePillNew() {
        val posts = List(4) { SeriesItem.Shot("p$it", Photo(), null) }
        val stack = pillStack(posts, seen = posts.drop(1).mapTo(HashSet()) { it.id })
        assertTrue(stack.fresh)
    }

    @Test
    fun thePhotoAndClipPillLabelIsNotCutAtTheLargestFontScale() = runOnMainClock {
        pill(fresh = false, fontScale = LARGEST_FONT)
        assertTextsLaidOut()
    }

    @Test
    fun theNewPhotoAndClipPillLabelIsNotCutAtTheLargestFontScale() = runOnMainClock {
        pill(fresh = true, fontScale = LARGEST_FONT)
        assertTextsLaidOut()
    }
}
