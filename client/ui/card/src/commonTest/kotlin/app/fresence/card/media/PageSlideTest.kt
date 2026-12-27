package app.fresence.card.media

import app.fresence.card.tile.SeriesItem
import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PageSlideTest {
    private val posts = List(8) { SeriesItem.Shot("post$it", Photo(), "post$it.jpg") }

    @Test
    fun aFarFlipKeepsTheAgeAndTheClipOfThePostItLeavesAndNeverTakesThoseOfAPostInBetween() {
        for (from in posts.indices) {
            for (to in posts.indices.filter { it != from }) {
                val start = slideStart(posts, emptyMap(), from, to)
                fun page(at: Int) = pageDrawing(posts, start.standIns, posts[at].id)

                assertEquals(start.page, page(from), "the post left, $from to $to")
                assertEquals(to, page(to), "the post asked for, $from to $to")
                assertEquals(from, posts.indices.first { page(it) == start.page }, "whose age and clip are on screen, $from to $to")
            }
        }
    }

    @Test
    fun aFarFlipThatInterruptsAFarFlipLeavesThePostOnScreenOnOnePage() {
        for (middle in 2..7) {
            for (to in posts.indices.filter { it != 0 }) {
                val first = slideStart(posts, emptyMap(), 0, middle)
                val second = slideStart(posts, first.standIns, first.page, to)

                assertTrue(second.standIns.values.count { it.id == "post0" } <= 1, "0 to $middle, then $to: ${second.standIns.keys}")
                assertEquals(second.page, pageDrawing(posts, second.standIns, "post0"), "0 to $middle, then $to")
            }
        }
    }
}
