package app.fresence.ui.editor

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SEED = 20261218
private const val TRACE_STEPS = 2000

private val landing = Finger(down = true, pressed = true, wasPressed = false)
private val dragging = Finger(down = false, pressed = true, wasPressed = true)
private val lifting = Finger(down = false, pressed = false, wasPressed = true)
private val hovering = Finger(down = false, pressed = false, wasPressed = false)

private val none = emptyList<FingerEffect>()
private val consume = listOf(FingerEffect.ConsumeDowns)

private fun SheetTouch.seen(site: TouchSite, vararg fingers: Finger) = on(site, fingers.toList())

class SheetTouchTest {
    @Test
    fun aFirstFingerOnTheSheetStopsTheListAndMarksTheTouchAsTheSheets() {
        val step = SheetTouch().seen(TouchSite.Sheet, landing)
        assertEquals(listOf(FingerEffect.StopList), step.effects)
        assertEquals(SheetTouch(firstOnSheet = true), step.touch)
    }

    @Test
    fun aFirstFingerOnTheListCatchesTheFlightAndLeavesTheMarkAlone() {
        val step = SheetTouch(firstOnSheet = true).seen(TouchSite.ItemList, landing)
        assertEquals(listOf(FingerEffect.CatchFlight), step.effects)
        assertEquals(SheetTouch(firstOnSheet = true), step.touch)
    }

    @Test
    fun aFirstFingerOnTheEditorOutsideTheSheetClearsTheMarkAndConsumesNothing() {
        val step = SheetTouch(firstOnSheet = true).seen(TouchSite.Editor, landing)
        assertEquals(none, step.effects)
        assertEquals(SheetTouch(firstOnSheet = false), step.touch)
    }

    @Test
    fun aFirstFingerOnTheBackdropConsumesNothing() {
        assertEquals(none, SheetTouch().seen(TouchSite.Backdrop, landing).effects)
    }

    @Test
    fun aSecondFingerOnTheSheetWhileTheFirstIsPressedIsConsumed() {
        val step = SheetTouch(firstOnSheet = true).seen(TouchSite.Sheet, dragging, landing)
        assertEquals(consume, step.effects)
        assertEquals(SheetTouch(firstOnSheet = true), step.touch)
    }

    @Test
    fun aSecondFingerOnTheBackdropWhileTheFirstIsPressedIsConsumed() {
        assertEquals(consume, SheetTouch().seen(TouchSite.Backdrop, dragging, landing).effects)
    }

    @Test
    fun aSecondFingerAnywhereInTheEditorIsConsumedOnlyWhenTheFirstLandedOnTheSheet() {
        assertEquals(consume, SheetTouch(firstOnSheet = true).seen(TouchSite.Editor, dragging, landing).effects)
        assertEquals(none, SheetTouch(firstOnSheet = false).seen(TouchSite.Editor, dragging, landing).effects)
    }

    @Test
    fun aSecondFingerOnTheListNeverCatchesTheFlightNorStopsTheList() {
        assertEquals(none, SheetTouch(firstOnSheet = true).seen(TouchSite.ItemList, dragging, landing).effects)
        assertEquals(none, SheetTouch(firstOnSheet = true).seen(TouchSite.Sheet, dragging, landing).effects.filter { it != FingerEffect.ConsumeDowns })
    }

    @Test
    fun aSecondFingerLandingOnASiteThatDoesNotSeeTheFirstIsNotASecondFingerThere() {
        val onSheet = SheetTouch().seen(TouchSite.Sheet, landing)
        assertEquals(listOf(FingerEffect.StopList), onSheet.effects)
        assertEquals(none, SheetTouch().seen(TouchSite.Backdrop, landing).effects)
    }

    @Test
    fun twoFingersLandingInOneEventAreBothFirstAndNeitherIsConsumed() {
        listOf(TouchSite.Editor, TouchSite.Backdrop).forEach { assertEquals(none, SheetTouch(firstOnSheet = true).seen(it, landing, landing).effects) }
        assertEquals(listOf(FingerEffect.StopList), SheetTouch().seen(TouchSite.Sheet, landing, landing).effects)
        assertEquals(listOf(FingerEffect.CatchFlight), SheetTouch().seen(TouchSite.ItemList, landing, landing).effects)
    }

    @Test
    fun movesAndLiftsAndHoversAreNeverConsumedAndNeverTouchTheMark() {
        TouchSite.entries.forEach { site ->
            listOf(true, false).forEach { onSheet ->
                val touch = SheetTouch(onSheet)
                listOf(listOf(dragging), listOf(lifting), listOf(hovering), listOf(dragging, lifting), listOf(dragging, dragging), emptyList()).forEach {
                    val step = touch.on(site, it)
                    assertEquals(none, step.effects, "$site $onSheet $it")
                    assertEquals(touch, step.touch, "$site $onSheet $it")
                }
            }
        }
    }

    @Test
    fun aFingerLandingWhileAnotherLiftsInTheSameEventIsNotASecondFinger() {
        assertEquals(none, SheetTouch(firstOnSheet = true).seen(TouchSite.Editor, lifting, landing).effects)
        assertEquals(none, SheetTouch().seen(TouchSite.Backdrop, lifting, landing).effects)
    }

    @Test
    fun theMarkFollowsTheLatestFirstFingerWhereverItLanded() {
        var touch = SheetTouch()
        touch = touch.seen(TouchSite.Editor, landing).touch.seen(TouchSite.Sheet, landing).touch
        assertEquals(true, touch.firstOnSheet)
        touch = touch.seen(TouchSite.Editor, landing).touch.seen(TouchSite.Backdrop, landing).touch
        assertEquals(false, touch.firstOnSheet)
    }

    @Test
    fun seededEventsConsumeOnlyOnASecondFingerAndStopOrCatchOnlyOnAFirstOne() {
        val random = Random(SEED)
        var touch = SheetTouch()
        repeat(TRACE_STEPS) {
            val site = TouchSite.entries.random(random)
            val fingers = List(random.nextInt(0, 4)) { listOf(landing, dragging, lifting, hovering).random(random) }
            val step = touch.on(site, fingers)
            val first = fingers.any { it.down } && fingers.none { it.wasPressed }
            val second = fingers.any { it.down } && fingers.any { it.pressed && it.wasPressed }
            if (FingerEffect.ConsumeDowns in step.effects) assertEquals(true, second, "$site $fingers")
            if (FingerEffect.StopList in step.effects || FingerEffect.CatchFlight in step.effects) assertEquals(true, first, "$site $fingers")
            if (first && site == TouchSite.Sheet) assertEquals(true, step.touch.firstOnSheet)
            if (first && site == TouchSite.Editor) assertEquals(false, step.touch.firstOnSheet)
            if (site == TouchSite.Backdrop || site == TouchSite.ItemList) assertEquals(touch, step.touch)
            touch = step.touch
        }
    }
}
