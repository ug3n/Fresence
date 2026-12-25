package app.fresence.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalApiExamplesTest {
    private val strict = Json { explicitNulls = false }

    @Test
    fun requestsSurviveTheKotlinTypes() = assertExamples("ApiRequest", ApiRequest.serializer())

    @Test
    fun repliesSurviveTheKotlinTypes() = assertExamples("ApiReply", ApiReply.serializer())

    private fun <T> assertExamples(dir: String, serializer: KSerializer<T>) {
        val files = File("../../../protocol/json/examples/local_api/$dir").listFiles { file -> file.extension == "json" }.orEmpty()
        assertTrue(files.isNotEmpty(), "no examples in $dir")
        for (file in files) {
            val text = file.readText()
            val encoded = strict.encodeToString(serializer, strict.decodeFromString(serializer, text))
            assertEquals(strict.parseToJsonElement(text), strict.parseToJsonElement(encoded), file.name)
        }
    }
}
