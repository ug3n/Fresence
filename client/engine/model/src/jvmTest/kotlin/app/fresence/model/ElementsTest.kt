package app.fresence.model

import fresence.content.v1.Element
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

class ElementsTest {
    private val line = Regex("""elements \{ id: "([^"]+)" body: "([^"]+)" valid_for \{ seconds: (\d+)(?: nanos: (\d+))? \} \}""")

    private val registry = File("../../../protocol/protobuf/proto/fresence/content/v1/elements.textproto").readLines()
        .filter { it.startsWith("elements") }
        .map { entry ->
            val m = assertNotNull(line.matchEntire(entry), "unparsed registry line: $entry")
            Elements.Spec(
                id = m.groupValues[1],
                body = m.groupValues[2],
                validFor = m.groupValues[3].toLong().seconds + (m.groupValues[4].toLongOrNull() ?: 0L).nanoseconds,
            )
        }

    @Test
    fun tableEqualsTextproto() {
        assertEquals(
            registry.map { Triple(it.id, it.body, it.validFor) },
            Elements.all.map { Triple(it.id, it.body, it.validFor) },
        )
    }

    @Test
    fun everyBodyNamesAnElementField() {
        val fields = Element::class.java.declaredFields.map { it.name }.toSet()
        Elements.all.forEach { assertEquals(true, it.body in fields, "${it.id}: no Element.${it.body}") }
    }

    @Test
    fun lookupById() {
        assertEquals("load", Elements.spec("cpu")?.body)
        assertEquals(null, Elements.spec("cmd_x"))
    }
}
