package app.fresence.ui.editor

import app.fresence.ui.platform.CommandShell
import fresence.content.v1.Layout
import kotlin.test.Test
import kotlin.test.assertEquals

class ExamplesTest {
    @Test
    fun everyExampleIsSavableRightAway() {
        CommandShell.entries.flatMap { it.examples() }.forEach { example ->
            assertEquals(emptyList(), Layout().problems(listOf(example.command.copy(id = "example")), ""), example.command.toString())
        }
    }
}
