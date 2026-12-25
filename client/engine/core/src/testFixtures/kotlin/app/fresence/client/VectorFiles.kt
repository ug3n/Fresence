package app.fresence.client

import app.fresence.protocol.ProtocolJson
import java.io.File

private val vectorDir = File("../../../protocol/tests/testdata/vectors")

inline fun <reified T> readVectors(name: String): T = ProtocolJson.decodeFromString(vectorText(name))

fun vectorText(name: String): String {
    val file = File(vectorDir, "$name.json")
    check(file.isFile) { "no vectors at ${file.absolutePath}, run go test ./protocol -run TestVectors -update" }
    return file.readText()
}
