package app.fresence.desktop

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MemoryWatchTest {
    @Test
    fun readsResidentAndPrivateMemoryOfThisProcess() {
        val heapMb = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) shr 20 }
        val memory = assertNotNull(processMemory())
        assertTrue(memory.residentMb > heapMb && memory.residentMb < 64L * 1024, "resident=${memory.residentMb} heap=$heapMb")
        assertTrue(memory.privateMb in 1..memory.residentMb, "private=${memory.privateMb} resident=${memory.residentMb}")
    }
}
