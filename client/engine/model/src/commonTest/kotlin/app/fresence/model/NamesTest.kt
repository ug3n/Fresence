package app.fresence.model

import kotlin.test.Test
import kotlin.test.assertEquals

class NamesTest {
    @Test
    fun aNamePutIntoTextReadsAsTheNameNotItsTypeName() {
        val formatArgs: List<Any> = listOf(RoomName("Climbers"), AccountName("Sasha"), DeviceName("Pixel"))

        assertEquals("Climbers, Sasha, Pixel", formatArgs.joinToString())
    }
}
