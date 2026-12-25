package app.fresence.client.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

class Argon2Cost(val memoryKib: Int, val iterations: Int, val parallelism: Int)

fun interface Argon2id {
    fun hash(password: ByteArray, salt: ByteArray, cost: Argon2Cost): ByteArray
}

const val ARGON2_HASH_BYTES = 32

class BouncyCastleArgon2id : Argon2id {
    override fun hash(password: ByteArray, salt: ByteArray, cost: Argon2Cost): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(cost.iterations)
            .withMemoryAsKB(cost.memoryKib)
            .withParallelism(cost.parallelism)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator().apply { init(parameters) }
        return ByteArray(ARGON2_HASH_BYTES).also { generator.generateBytes(password, it) }
    }
}
