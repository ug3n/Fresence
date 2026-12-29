package app.fresence.model

import com.squareup.wire.Message
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.AccountContent
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Element
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ContentGoldenTest {
    private val dir = File("../../../protocol/tests/testdata/golden/content")

    private val adapters: Map<String, ProtoAdapter<*>> = mapOf(
        "fresence.content.v1.Card" to Card.ADAPTER,
        "fresence.content.v1.Element" to Element.ADAPTER,
        "fresence.content.v1.Content" to Content.ADAPTER,
        "fresence.content.v1.AccountContent" to AccountContent.ADAPTER,
    )

    @Test
    fun everyGoldenFileDecodesAndEncodesToItsBytes() {
        val files = dir.listFiles { file -> file.extension == "textproto" }.orEmpty().sorted()
        assertEquals(adapters.keys, files.map(::messageOf).toSet(), "golden files in ${dir.absolutePath}")
        files.forEach { text ->
            val adapter = adapters.getValue(messageOf(text))
            val bytes = File(dir, text.nameWithoutExtension + ".hex").readText().trim().decodeHex()
            val decoded = adapter.decode(bytes) as Message<*, *>
            assertEquals(bytes, reencode(adapter, decoded), "${text.name} re-encodes to its golden bytes")
            assertEquals(0, decoded.unknownFields.size, "${text.name} has fields this schema does not know")
        }
    }

    private fun messageOf(text: File): String = text.readLines().first().removePrefix("# proto-message: ")

    @Suppress("UNCHECKED_CAST")
    private fun reencode(adapter: ProtoAdapter<*>, message: Any): ByteString = (adapter as ProtoAdapter<Any>).encodeByteString(message)
}
