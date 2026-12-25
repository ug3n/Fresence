package app.fresence.client.crypto

import app.fresence.client.runtime.RandomSource
import java.security.SecureRandom

class SecureRandomSource : RandomSource {
    private val random = SecureRandom()

    override fun bytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
}
