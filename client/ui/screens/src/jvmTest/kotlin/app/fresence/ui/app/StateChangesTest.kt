package app.fresence.ui.app

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.layer.OverlayLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StateChangesTest : MainClockTest() {
    @Test
    fun everyRegisteredStateChangeRunsWithoutAPopUnlessItIsOptedOutWithAReason() {
        val failures = StateChanges.mapNotNull { change ->
            runCatching { runSkikoOnMainClock(change.window) { runStateChange(change) } }
                .exceptionOrNull()?.let { "${change.name}: ${it.message}" }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun aSheetThatLeavesCompositionInOneFrameCountsAsAPopOfItsWindowLayer() {
        val problem = runCatching { runSkikoOnMainClock(SheetRemovedAtOnce.window) { runStateChange(SheetRemovedAtOnce) } }.exceptionOrNull()
        assertTrue(problem?.message.orEmpty().contains("popped"), "the pop of a window layer went unseen: $problem")
    }

    @Test
    fun everyOverlayLayerHasAStateChangeRegistered() {
        val covered = StateChanges.mapNotNull { it.layer }.toSet()
        assertEquals(OverlayLayer.entries.toSet(), covered)
    }

    @Test
    fun everyKindOfStateChangeHasOneRegistered() {
        assertEquals(StateKind.entries.toSet(), StateChanges.map { it.kind }.toSet())
    }

    @Test
    fun aPageStateChangeKeepsItsEndStateWhenTheContentIsRecreated() {
        val failures = StateChanges.filter { it.survivesRecreation != null }.mapNotNull { change ->
            runCatching { runSkikoOnMainClock(change.window) { runRecreation(change) } }
                .exceptionOrNull()?.let { "${change.name}: ${it.message}" }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun everyOptOutNamesARegisteredChangeAndGivesAReason() {
        val names = StateChanges.map { it.name }
        assertEquals(names.distinct(), names)
        for ((name, reason) in NoPopOptOuts) {
            assertTrue(name in names, "opt-out \"$name\" names no registered state change")
            assertTrue(reason.isNotBlank(), "opt-out \"$name\" has no reason")
        }
    }
}
