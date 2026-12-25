package app.fresence.client.rpc

import java.io.File
import java.lang.reflect.ParameterizedType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WireServicesTest {
    private val protoRoot = File("../../../protocol/protobuf/proto")
    private val packageLine = Regex("""(?m)^package\s+([\w.]+);""")
    private val serviceLine = Regex("""(?m)^service\s+(\w+)\s*\{""")

    private val services: List<String> = protoRoot.walkTopDown()
        .filter { it.extension == "proto" }
        .flatMap { file ->
            val text = file.readText()
            val pkg = packageLine.find(text)?.groupValues?.get(1) ?: return@flatMap emptySequence()
            serviceLine.findAll(text).map { "$pkg.${it.groupValues[1]}" }
        }
        .toList()

    private fun location(type: Class<*>) = type.protectionDomain.codeSource.location.toString()

    @Test
    fun everyServiceHasAClient() {
        assertTrue(services.isNotEmpty())
        services.forEach { Class.forName(it + "Client") }
    }

    @Test
    fun clientsUseProtocolMessages() {
        var calls = 0
        services.map { Class.forName(it + "Client") }.forEach { client ->
            client.methods.filter { it.declaringClass == client }.forEach { method ->
                val types = (method.genericReturnType as ParameterizedType).actualTypeArguments.map { it as Class<*> }
                assertEquals(2, types.size, "$client.${method.name}")
                types.forEach {
                    assertNotEquals(location(client), location(it), "$client.${method.name} has its own ${it.name}")
                }
                calls++
            }
        }
        assertTrue(calls >= services.size)
    }
}
