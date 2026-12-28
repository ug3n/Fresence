package app.fresence.desktop.api

import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private val SHELL_STYLE = """
var style = { card: { plate: "#101418" }, accents: { red: "#ff0000", blue: "#0000ff" } };
var styled = paletteOf(null, true, style);
var plain = paletteOf(null, true);
function colour(spec, palette) { return hexOf(colorOf(spec, palette || styled)); }
"""

// Every character of the shell's font is 1.2 units of size wide, or 0.1 in the narrow one.
private val TEXT = """
var wide = function (font, text) { return 1.2 * text.length; };
var narrow = function (font, text) { return 0.1 * text.length; };
function shown(text, measure) {
    var player = createPlayer();
    player.show({ width: 152, height: 72, plate: "surface", nodes: [{ id: "a", x: 76, y: 36, text: text }] }, 0, false);
    return textData(player.roots[0], 1, player.time, measure);
}
function near(a, b) { return Math.abs(a - b) < 0.05; }
"""

class SceneScriptStyleTest {
    private fun asked(steps: String): String = runBlocking {
        QuickJs.create(Dispatchers.Unconfined).use { js ->
            js.loadScene()
            js.evaluate<String>("$SHELL_STYLE\n$TEXT\n$steps")
        }
    }

    @Test
    fun aHueIsTheAccentOfTheShellOrTheNearestOne() {
        val seen = asked("""["red", "blue", "orange", "hue240", "hue340"].map(function (s) { return colour(s); }).join(" ");""")

        assertEquals("#ffff0000 #ff0000ff #ffff0000 #ff0000ff #ffff0000", seen)
    }

    @Test
    fun aContainerIsTheCardAndWhatIsOnItTheText() {
        val seen = asked(
            """[colour("redContainer"), colour("onRed"), colour("surfaceContainerHighest"), colour("surface"),
                colour("onRedContainer") === colour("onSurface", plain)].join(" ");""",
        )

        assertEquals("#ff101418 #ff101418 #ff101418 #ff101418 true", seen)
    }

    @Test
    fun withNoAccentAHueIsTheOneOfTheApp() {
        val seen = asked(
            """
            var bare = paletteOf(null, true, { card: { radius: 4 }, font: "Mono" });
            ["orange", "onOrange", "orangeContainer", "onOrangeContainer", "hue200"]
                .every(function (s) { return colour(s, bare) === colour(s, plain); }) + "";
            """,
        )

        assertEquals("true", seen)
    }

    @Test
    fun aTileThatAsksForContrastKeepsItAgainstTheCardOfTheShell() {
        val seen = asked(
            """
            var faint = paletteOf(null, true, { card: { plate: "#101418" }, accents: { blue: "#1a2030" } });
            function gap(spec) {
                return Math.abs(toOklab(colorOf(spec, faint))[0] - toOklab(colorOf("surface", faint))[0]);
            }
            (gap("blue") < 0.1) + " " + (gap("apart(blue,surface,0.5)") > 0.49);
            """,
        )

        assertEquals("true true", seen)
    }

    @Test
    fun aColourWrittenAsHexStaysAsItsAuthorWroteIt() {
        val seen = asked("""[colour("#1a2b3c"), colour("#801a2b3c")].join(" ");""")

        assertEquals("#ff1a2b3c #801a2b3c", seen)
    }

    @Test
    fun aWiderFontOfTheShellShrinksATextToItsWidthInTheApp() {
        val seen = asked(
            """
            var text = { text: "Rain 7", size: 20, align: "center" };
            var app = shown(text)[0], shell = shown(text, wide)[0];
            var short = app.width - shell.width, sizeStep = wide("", text.text) / 64;
            [short > -0.000001 && short < sizeStep, shell.size < app.size, near(shell.x, app.x)].join(" ");
            """,
        )

        assertEquals("true true true", seen)
    }

    @Test
    fun aNarrowerFontOfTheShellKeepsTheSizeAndStaysAligned() {
        val seen = asked(
            """
            var text = { text: "Rain 7", size: 20, align: "end" };
            var app = shown(text)[0], shell = shown(text, narrow)[0];
            [shell.size === app.size, near(shell.x + shell.width, app.x + app.width), near(shell.width, 12)].join(" ");
            """,
        )

        assertEquals("true true true", seen)
    }

    @Test
    fun aRunQtShapesNarrowerOrWiderIsDrawnAsWideAsTheAppMeasuredIt() {
        val seen = asked("""[stretchOf(342, 341.4) * 341.4, stretchOf(342, 400) * 400, stretchOf(342, 300), stretchOf(342, 0)].map(Math.round).join(" ");""")

        assertEquals("342 342 1 1", seen)
    }

    @Test
    fun anIconKeepsItsFontAndSizeUnderTheFontOfTheShell() {
        val seen = asked(
            """
            var player = createPlayer();
            player.show({ width: 72, height: 72, plate: "surface", nodes:[{ id: "a", icon: { text: "home", face: "icon", size: 24 } }] }, 0, false);
            JSON.stringify(textData(player.roots[0], 1, player.time, wide)) === JSON.stringify(textData(player.roots[0], 1, player.time)) ? "same" : "changed";
            """,
        )

        assertEquals("same", seen)
    }

    @Test
    fun withNoStyleATileHasTheLookOfTheApp() {
        val seen = asked(
            """
            var none = paletteOf(null, true, null);
            var same = ["surface", "orange", "orangeContainer", "onHue200", "primary", "apart(red,surface,0.6)"]
                .every(function (s) { return colour(s, none) === colour(s, plain); });
            var text = { text: "Rain 7", size: 20 };
            same + " " + (JSON.stringify(shown(text, null)) === JSON.stringify(shown(text)));
            """,
        )

        assertEquals("true true", seen)
    }
}
