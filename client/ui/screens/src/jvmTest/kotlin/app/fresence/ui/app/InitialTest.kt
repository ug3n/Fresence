package app.fresence.ui.app

import app.fresence.ui.avatar.initial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InitialTest {
    @Test
    fun letterIsUppercased() {
        assertEquals("Ж", "  женя".initial())
        assertEquals("A", "ann".initial())
    }

    @Test
    fun blankNameHasNoInitial() {
        assertNull("".initial())
        assertNull("   ".initial())
    }

    @Test
    fun emojiStaysWhole() {
        assertEquals("😀", "😀 Bob".initial())
        assertEquals("👍🏽", "👍🏽ok".initial())
        assertEquals("❤️", "❤️ love".initial())
        assertEquals("👨‍👩‍👧", "👨‍👩‍👧 family".initial())
        assertEquals("🇷🇺", "🇷🇺🇺🇸".initial())
        assertEquals("1️⃣", "1️⃣st".initial())
        assertEquals("🏴󠁧󠁢󠁳󠁣󠁴󠁿", "🏴󠁧󠁢󠁳󠁣󠁴󠁿 Scot".initial())
    }

    @Test
    fun combiningMarkStaysWithItsLetter() {
        assertEquals("E\u0301", "e\u0301mile".initial())
    }
}
