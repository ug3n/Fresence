package app.fresence.ui.app

import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.on
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class SheetMarkProbe(private val action: FrameAction) {
    private val codes = mutableListOf<String?>()
    private val frames = mutableListOf<Pair<Float, Boolean>>()
    val marks = FrameMarks { key, value -> if (key == FRAME_ACTION) codes += value }

    val on: Boolean get() = codes.lastOrNull()?.split("+")?.contains(action.code) == true

    fun frame(top: Float) {
        frames += top to on
    }

    fun restart() = frames.clear()

    fun assertBracketsTheMove() {
        val moving = frames.indices.drop(1).filter { abs(frames[it].first - frames[it - 1].first) > MOVED_PX }
        assertTrue(moving.isNotEmpty(), "the sheet never moved: $frames")
        val last = moving.last()
        val unmarked = moving.filter { it != last }.filterNot { frames[it].second }
        assertEquals(emptyList(), unmarked, "frames where the sheet moved with no ${action.code} mark: $frames")
        assertTrue(frames.drop(last + 1).none { it.second }, "the ${action.code} mark outlived the move: $frames")
        val early = frames.take((moving.first() - LEAD_FRAMES).coerceAtLeast(0))
        assertTrue(early.none { it.second }, "the ${action.code} mark came before the first moving frame: $frames")
    }

    fun assertQuiet() {
        assertTrue(frames.none { it.second }, "${action.code} marked a sheet at rest: $frames")
    }

    private companion object {
        const val MOVED_PX = 0.01f
        const val LEAD_FRAMES = 2
    }
}
