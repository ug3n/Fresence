package app.fresence.client.identity

import app.fresence.client.crypto.Argon2Cost
import app.fresence.client.crypto.Argon2id
import app.fresence.model.ClientError
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.CreateAccountRequest
import fresence.identity.v1.CreateAccountResponse
import fresence.identity.v1.GetRegistrationChallengeRequest
import fresence.identity.v1.GetRegistrationChallengeResponse
import fresence.identity.v1.PowProof
import fresence.identity.v1.RegistrationProofKind
import fresence.identity.v1.SignedLink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import java.nio.ByteBuffer
import java.security.MessageDigest

private const val REGISTRATION_LABEL = "fresence/registration/v1"
private const val BITS_PER_BYTE = 8
private const val MAX_DIFFICULTY_BITS = 12
private const val MAX_MEMORY_KIB = 64 * 1024
private const val MAX_ITERATIONS = 8
private const val MAX_PARALLELISM = 4
internal const val REASON_COST_UNREASONABLE = "registration_cost_unreasonable"

internal fun registrationHash(genesis: SignedLink): ByteArray = MessageDigest.getInstance("SHA-256").run {
    update(REGISTRATION_LABEL.encodeToByteArray())
    update(genesis.link.toByteArray())
    digest()
}

internal fun GetRegistrationChallengeResponse.asksForPow(): Boolean = RegistrationProofKind.REGISTRATION_PROOF_KIND_POW in accepted_kinds

internal suspend fun AccountServiceClient.createAccountWithProof(genesis: SignedLink, argon2: Argon2id, solver: CoroutineDispatcher): CreateAccountResponse {
    val challenge = GetRegistrationChallenge().execute(GetRegistrationChallengeRequest())
    val pow = if (challenge.asksForPow()) withContext(solver) { solvePow(challenge, genesis, argon2) } else null
    return CreateAccount().execute(CreateAccountRequest(genesis = genesis, pow = pow))
}

internal suspend fun solvePow(challenge: GetRegistrationChallengeResponse, genesis: SignedLink, argon2: Argon2id): PowProof {
    if (!challenge.costIsReasonable()) throw ClientError.Failed(REASON_COST_UNREASONABLE)
    val prefix = challenge.challenge.toByteArray() + registrationHash(genesis)
    val salt = challenge.challenge.toByteArray()
    val cost = Argon2Cost(challenge.memory_kib, challenge.iterations, challenge.parallelism)
    var counter = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val nonce = ByteBuffer.allocate(Long.SIZE_BYTES).putLong(counter++).array()
        if (leadingZeroBits(argon2.hash(prefix + nonce, salt, cost)) >= challenge.difficulty_bits) {
            return PowProof(nonce = nonce.toByteString(), challenge = challenge.challenge)
        }
    }
}

// The server dials the cost; a value beyond these would run out of memory or never finish on a phone. Uint32 fields
// above Int.MAX_VALUE arrive negative and fail the lower bound.
private fun GetRegistrationChallengeResponse.costIsReasonable() = difficulty_bits in 0..MAX_DIFFICULTY_BITS &&
    memory_kib in 1..MAX_MEMORY_KIB &&
    iterations in 1..MAX_ITERATIONS &&
    parallelism in 1..MAX_PARALLELISM

internal fun leadingZeroBits(sum: ByteArray): Int {
    var bits = 0
    for (byte in sum) {
        if (byte.toInt() != 0) return bits + Integer.numberOfLeadingZeros(byte.toInt() and 0xFF) - (Int.SIZE_BITS - BITS_PER_BYTE)
        bits += BITS_PER_BYTE
    }
    return bits
}
