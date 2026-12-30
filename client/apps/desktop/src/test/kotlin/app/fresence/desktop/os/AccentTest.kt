package app.fresence.desktop.os

import androidx.compose.ui.graphics.Color
import app.fresence.client.RecordingLog
import app.fresence.desktop.linux.illogicalImpulseAccent
import app.fresence.desktop.tempDir
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private suspend fun AccentSource.watch(check: suspend (Channel<Color?>) -> Unit) = coroutineScope {
    val seen = Channel<Color?>(Channel.UNLIMITED)
    val job = launch { colors().collect { seen.send(it) } }
    check(seen)
    job.cancel()
}

private suspend fun Channel<Color?>.next() = withTimeout(10.seconds) { receive() }

class AccentTest {
    @Test
    fun theEarlierSourceWinsOnlyWhileItHasAColour() = runBlocking {
        val standard = MutableStateFlow<Color?>(null)
        val shell = MutableStateFlow<Color?>(Color.Yellow)
        firstAccent(AccentSource { standard }, AccentSource { shell }).watch { seen ->
            assertEquals(null, seen.next())
            assertEquals(Color.Yellow, seen.next())
            standard.value = Color.Blue
            assertEquals(Color.Blue, seen.next())
            standard.value = null
            assertEquals(Color.Yellow, seen.next())
        }
    }

    @Test
    fun aFailingSourceLeavesTheOthersWorking() = runBlocking {
        val broken = AccentSource { flow { error("no bus") } }
        firstAccent(broken, AccentSource { MutableStateFlow(Color.Red) }, log = RecordingLog("accent")).watch { seen ->
            assertEquals(null, seen.next())
            assertEquals(Color.Red, seen.next())
        }
    }

    @Test
    fun theShellSeedIsFollowedAndAHalfWrittenFileKeepsTheColour() = runBlocking {
        val file = tempDir().resolve("generated").createDirectories().resolve("color.txt")
        illogicalImpulseAccent(file, every = 10.milliseconds).watch { seen ->
            assertEquals(null, seen.next())
            file.writeText("#EFD98F")
            assertEquals(Color(0xFFEFD98F), seen.next())
            file.writeText("")
            assertNull(withTimeoutOrNull(200.milliseconds) { seen.receive() })
            file.writeText("#102030\n")
            assertEquals(Color(0xFF102030), seen.next())
            file.deleteExisting()
            assertEquals(null, seen.next())
        }
    }
}
