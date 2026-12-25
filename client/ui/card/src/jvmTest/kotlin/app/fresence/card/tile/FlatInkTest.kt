package app.fresence.card.tile

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FlatInkTest {
    private val scheme = lightColorScheme(primary = Color(0xFF3355AA), surfaceContainerHighest = Color(0xFFE0E0E0))

    private fun inkOn(fill: Color, content: Color): FlatInk {
        lateinit var ink: FlatInk
        runComposeUiTest {
            setContent {
                MaterialTheme(scheme) {
                    CompositionLocalProvider(LocalTileFill provides fill, LocalContentColor provides content) { ink = flatInk() }
                }
            }
            waitForIdle()
        }
        return ink
    }

    @Test
    fun solidIsThePrimaryOnTheNeutralPlate() {
        val ink = inkOn(Color.Unspecified, Color.Black)
        assertEquals(scheme.primary, ink.solid)
        assertEquals(lerp(scheme.surfaceContainerHighest, scheme.primary, 0.5f), ink.soft)
        assertEquals(lerp(scheme.surfaceContainerHighest, scheme.primary, 0.2f), ink.light)
    }

    @Test
    fun solidIsTheContentColorOnAColoredPlate() {
        val plate = Color(0xFF884422)
        val ink = inkOn(plate, Color.White)
        assertEquals(Color.White, ink.solid)
        assertEquals(lerp(plate, Color.White, 0.5f), ink.soft)
        assertEquals(lerp(plate, Color.White, 0.2f), ink.light)
    }
}
