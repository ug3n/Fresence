package app.fresence.client.tiles

import app.fresence.client.tiles.check.writtenSetting
import fresence.content.v1.FieldValue
import kotlin.test.Test
import kotlin.test.assertEquals

class PersonValuesTest {
    private fun refused(value: String, code: String) = writtenSetting(mapOf("nick" to FieldValue(text = value)), listOf(code)) != null

    @Test
    fun aValueThatIsOnlyANameAKeyOrATypeOfTheProgramIsNotReported() {
        val program = """
            tile({ settings: { nick: { type: "text", label: "Nick" } }, sample: { "data": 1 },
              render: ({ data }) => [text(data.anna64 / 2, 16, 16, 24, { "text": /data'/.source })] });
        """

        for (value in listOf("text", "data", "anna64", "nick", "render")) assertEquals(false, refused(value, program), value)
    }

    @Test
    fun aValueInsideAStringLiteralOrACommentIsReported() {
        val literals = listOf(
            "// for anna64\nrender()",
            "/* anna64 */",
            "\"hi anna64\"",
            "'anna64'",
            "`${'$'}{data.n} of anna64`",
            "`a ${'$'}{ { n: 'anna64' }.n } b`",
            "x ? 'anna64' : 'no'",
            "w / 2 + '/anna64/'",
            "{ url: s => 'https://example.com/anna64' }",
        )

        for (code in literals) assertEquals(true, refused("anna64", code), code)
        assertEquals(true, refused("L'Aquila", "text('L\\'Aquila')"))
        assertEquals(true, refused("ab", "text('ab')"))
        assertEquals(false, refused("ab", "text('about')"))
    }
}
