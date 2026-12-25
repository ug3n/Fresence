package app.fresence.client.rooms

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val groupRowRemoval = Regex("""removeRow\(GROUP|RowWrite\(GROUP, [^()]*, null\)""")

class RoomsForgetGuardTest {
    @Test
    fun theGroupRowIsRemovedOnlyThroughForget() {
        val lines = File("src/main/kotlin/app/fresence/client/rooms/Rooms.kt").readLines()
        val removals = lines.indices.filter { groupRowRemoval.containsMatchIn(lines[it]) }
        val start = lines.indexOfFirst { it.contains("fun forget(") }
        val end = start + lines.drop(start).indexOfFirst { it == "    }" }
        assertEquals(1, removals.size, "removeRow(GROUP) at lines $removals")
        assertTrue(removals.single() in start..end, "the only removal must sit in forget()")
    }
}
