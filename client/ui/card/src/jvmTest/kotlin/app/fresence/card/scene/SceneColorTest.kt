package app.fresence.card.scene

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class SceneColorTest {
    @Test
    fun aLightDarkPairTakesTheColourOfTheViewersTheme() {
        val pair = "light-dark(#102030,#405060)"
        assertEquals(Color(0xFF102030), sceneColor(pair, lightColorScheme()))
        assertEquals(Color(0xFF405060), sceneColor(pair, darkColorScheme()))
    }

    @Test
    fun eachSideOfAPairIsAnyColourAndThePairIsAColourItself() {
        val dark = darkColorScheme()
        val nested = "light-dark(surface,mix(#000000,#ffffff,1.000))"
        assertEquals(Color.White, sceneColor(nested, dark))
        assertEquals(0.5f, sceneColor("$nested@0.5", dark).alpha, 0.01f)
        assertEquals(dark.primary, sceneColor("mix(light-dark(#000000,primary),#ffffff,0)", dark))
        assertEquals(lightColorScheme().surface, sceneColor(nested, lightColorScheme()))
    }
}
