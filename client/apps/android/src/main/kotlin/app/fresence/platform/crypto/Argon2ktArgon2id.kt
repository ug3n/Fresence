package app.fresence.platform.crypto

import app.fresence.client.crypto.ARGON2_HASH_BYTES
import app.fresence.client.crypto.Argon2Cost
import app.fresence.client.crypto.Argon2id
import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode

class Argon2ktArgon2id : Argon2id {
    private val argon2 = Argon2Kt()

    override fun hash(password: ByteArray, salt: ByteArray, cost: Argon2Cost): ByteArray = argon2.hash(
        mode = Argon2Mode.ARGON2_ID,
        password = password,
        salt = salt,
        tCostInIterations = cost.iterations,
        mCostInKibibyte = cost.memoryKib,
        parallelism = cost.parallelism,
        hashLengthInBytes = ARGON2_HASH_BYTES,
    ).rawHashAsByteArray()
}
