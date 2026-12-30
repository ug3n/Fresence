package app.fresence.ui.app

import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(InternalSerializationApi::class)
class TwitchyScreensTest {
    private val sources = File("src/jvmTest/kotlin")

    @Test
    fun everyScreenRouteIsRegisteredForTwitchOrOptedOutWithAReason() {
        val missing = homeRouteNames() - TwitchyScreens.keys.map { it.serializer().descriptor.serialName }.toSet()
        assertTrue(missing.isEmpty(), "routes with no twitch test and no opt-out reason: $missing")
        val blank = TwitchyScreens.filterValues { it is TwitchyCoverage.OptedOut && it.reason.isBlank() }.keys
        assertTrue(blank.isEmpty(), "opt-outs without a reason: $blank")
        val empty = TwitchyScreens.filterValues { it is TwitchyCoverage.Twitched && it.tests.isEmpty() }.keys
        assertTrue(empty.isEmpty(), "registered routes without a test: $empty")
    }

    @Test
    fun everyRegisteredTestPlaysTwitchOrChaos() {
        val tests = TwitchyScreens.values.filterIsInstance<TwitchyCoverage.Twitched>().flatMap { it.tests }.distinct()
        val plain = tests.filter { test ->
            val file = sources.walkTopDown().firstOrNull { it.name == "${test.simpleName}.kt" }
            file == null || !Regex("""\b(chaos|twitch|twitchTap)\(""").containsMatchIn(file.readText())
        }
        assertEquals(emptyList(), plain.map { it.simpleName }, "registered tests that never twitch")
    }
}
