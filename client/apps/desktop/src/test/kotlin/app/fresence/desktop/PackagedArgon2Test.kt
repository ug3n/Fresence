package app.fresence.desktop

import app.fresence.client.crypto.Argon2Cost
import app.fresence.client.crypto.BouncyCastleArgon2id
import java.io.File
import java.net.URLClassLoader
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class PackagedArgon2Test {
    private val jar = File(System.getProperty("fresence.argon2Jar"))
    private val password = "password".encodeToByteArray()
    private val salt = "0123456789abcdef".encodeToByteArray()

    @Test
    fun argon2FindsEveryClassItNeedsInTheShippedJar() {
        val classpath = listOf(jar, codeOf(BouncyCastleArgon2id::class.java), codeOf(Unit::class.java))
        val shipped = URLClassLoader(classpath.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use {
            val costType = it.loadClass(Argon2Cost::class.java.name)
            val cost = costType.getConstructor(Int::class.java, Int::class.java, Int::class.java).newInstance(64, 2, 1)
            val argon2 = it.loadClass(BouncyCastleArgon2id::class.java.name)
            val hash = argon2.getMethod("hash", ByteArray::class.java, ByteArray::class.java, costType)
            hash.invoke(argon2.getConstructor().newInstance(), password, salt, cost) as ByteArray
        }

        assertContentEquals(BouncyCastleArgon2id().hash(password, salt, Argon2Cost(64, 2, 1)), shipped)
    }

    @Test
    fun theShippedJarDeclaresNoSecurityProvider() {
        JarFile(jar).use { assertNull(it.getEntry("META-INF/services/java.security.Provider")) }
    }

    private fun codeOf(type: Class<*>) = File(type.protectionDomain.codeSource.location.toURI())
}
