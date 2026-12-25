package app.fresence.desktop.tileagent

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.fresence.card.scene.sceneColor
import app.fresence.client.tiles.TilePalette
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme

// A viewer's colours follow their own accent; the fallback theme is grey and would hide every hue.
private val Seed = Color(0xFF7A5BD0)

/** The schemes a tile is checked and shown to the agent in. */
internal val tileSchemes: Map<String, ColorScheme> =
    mapOf("light" to false, "dark" to true).mapValues { (_, dark) -> dynamicColorScheme(seedColor = Seed, isDark = dark) }

/** A viewer without an accent has a grey scheme, where forms told apart by the hue alone melt together. */
private val greySchemes: Map<String, ColorScheme> = mapOf("grey light" to false, "grey dark" to true)
    .mapValues { (_, dark) -> dynamicColorScheme(seedColor = Color.Gray, isDark = dark, style = PaletteStyle.Monochrome) }

internal val tilePalettes: Map<String, TilePalette> =
    (tileSchemes + greySchemes).mapValues { (_, colors) -> TilePalette { sceneColor(it, colors).toArgb() } }
