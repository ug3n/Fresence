package app.fresence.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WidgetDemoTest {
    @Test
    fun realChoicesAreNotDemo() {
        assertNull(widgetDemo("room-id"))
        assertNull(widgetDemo(null))
        assertEquals("account-id", accountOf("account-id"))
    }

    @Test
    fun demoFriendChoiceKeepsItsDemoAndAccount() {
        val choice = widgetDemos.first().friendChoice("abc")
        assertEquals(widgetDemos.first(), widgetDemo(choice))
        assertEquals("abc", accountOf(choice))
    }
}
