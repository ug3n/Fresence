package app.fresence.card.tile

import androidx.compose.material3.lightColorScheme
import app.fresence.model.ScriptView
import app.fresence.model.ValueLook
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.ValueMood
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

class ScriptFaceTest {
    private val scheme = lightColorScheme()

    private val waiting = ScriptView.Agent(ValueMood.VALUE_MOOD_WAITING)
    private val working = ScriptView.Agent(ValueMood.VALUE_MOOD_WORKING)
    private val done = ScriptView.Agent(ValueMood.VALUE_MOOD_DONE)

    private fun face(view: ScriptView, cols: Int, text: String = "text", role: ColorRole = ColorRole.COLOR_UNSPECIFIED, staleSince: Instant? = null) =
        ScriptFace("label", MeasureReading(text = text, look = ValueLook(view)), staleSince, cols, role)

    @Test
    fun oneCellDrawsDaysLevelsAndAgentsWithoutAPlate() {
        val views = listOf(ScriptView.Days, ScriptView.Level, ScriptView.Bars, ScriptView.Plain, ScriptView.Slots(1, 4), waiting, working, done)

        assertEquals(listOf(ScriptView.Days, ScriptView.Level, waiting, working, done), views.filter { face(it, 1).bare })
        assertEquals(emptyList(), views.filter { face(it, 2).bare })
    }

    @Test
    fun eachViewTakesItsOwnRole() {
        val pale = mapOf(
            ScriptView.Days to scheme.primaryContainer,
            ScriptView.Level to scheme.secondaryContainer,
            ScriptView.Bars to scheme.secondaryContainer,
            ScriptView.Slots(1, 4) to scheme.tertiaryContainer,
            ScriptView.Plain to scheme.secondaryContainer,
            working to scheme.secondaryContainer,
            done to scheme.primaryContainer,
        )

        for ((view, color) in pale) assertEquals(color, face(view, 2).tint(scheme).pale, "$view")
    }

    @Test
    fun aWaitingAgentIsStrongAtEveryWidth() {
        for (cols in listOf(1, 2, 4)) {
            val tint = face(waiting, cols).tint(scheme)

            assertEquals(scheme.tertiary, tint.pale, "$cols")
            assertEquals(scheme.onTertiary, tint.onPale, "$cols")
        }
    }

    @Test
    fun aContainerAsLightAsItsAccentGivesWayToADimOne() {
        val flat = scheme.copy(tertiaryContainer = scheme.tertiary)

        val tint = face(ScriptView.Slots(1, 4), 2).tint(flat)

        assertEquals(flat.tertiary, tint.solid)
        assertNotEquals(flat.tertiary, tint.pale)
    }

    @Test
    fun aClockPairIsStrongOnAPlate() {
        assertEquals(scheme.primary, face(ScriptView.Plain, 2, text = "12:40").tint(scheme).pale)
    }

    @Test
    fun aPickedRoleFillsTheBareShapeOfAWaitingAgent() {
        val tint = face(waiting, 1, role = ColorRole.COLOR_ERROR).tint(scheme)

        assertEquals(scheme.error, tint.pale)
    }

    @Test
    fun aFormTheOwnerPickedKeepsTheOldLook() {
        val tile = Widget(measure = MeasureTile(ref = ElementRef(element = "pushed:build")), place = Place(cols = 2, rows = 1))
        fun takes(vararg forms: Form) = tile.copy(forms = forms.toList()).takesScriptLook()

        assertEquals(true, listOf(takes(), takes(Form.FORM_TEXT), takes(Form.FORM_RING), takes(Form.FORM_TIMER)).all { it })
        assertEquals(false, listOf(takes(Form.FORM_DIAL), takes(Form.FORM_NUMBER), takes(Form.FORM_CHIP)).any { it })
    }

    @Test
    fun anOldValueIsDimWhateverItsView() {
        val tint = face(waiting, 1, staleSince = Instant.parse("2026-11-08T12:00:00Z")).tint(scheme)

        assertEquals(scheme.surfaceContainerHighest, tint.pale)
    }
}
