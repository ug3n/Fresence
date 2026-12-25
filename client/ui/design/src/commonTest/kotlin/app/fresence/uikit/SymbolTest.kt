package app.fresence.uikit

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SymbolTest {
    @Test
    fun symbolNameIsALowercaseLigature() {
        assertTrue(isSymbolName("battery_full"))
        assertTrue(isSymbolName("3d_rotation"))
        assertFalse(isSymbolName(null))
        assertFalse(isSymbolName(""))
        assertFalse(isSymbolName("Battery"))
        assertFalse(isSymbolName("battery full"))
        assertFalse(isSymbolName("a".repeat(65)))
    }
}
