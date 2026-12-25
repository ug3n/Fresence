package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.crypto.Argon2Cost
import app.fresence.client.crypto.Argon2id
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.CreateAccountRequest
import fresence.identity.v1.CreateAccountResponse
import fresence.identity.v1.GetRegistrationChallengeResponse
import fresence.identity.v1.RegistrationProofKind
import fresence.identity.v1.SignedLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val challenge = GetRegistrationChallengeResponse(
    challenge = ByteArray(32) { it.toByte() }.toByteString(),
    difficulty_bits = 4,
    memory_kib = 4096,
    iterations = 2,
    parallelism = 1,
    accepted_kinds = listOf(RegistrationProofKind.REGISTRATION_PROOF_KIND_POW),
)

private val genesis = SignedLink(link = "genesis".encodeToByteArray().toByteString())

private val sha256Argon = Argon2id { password, salt, _ -> MessageDigest.getInstance("SHA-256").digest(salt + password) }

private fun withoutProof(real: AccountServiceClient) = object : AccountServiceClient by real {
    override fun CreateAccount(): GrpcCall<CreateAccountRequest, CreateAccountResponse> {
        val call = real.CreateAccount()
        return object : GrpcCall<CreateAccountRequest, CreateAccountResponse> by call {
            override suspend fun execute(request: CreateAccountRequest) = call.execute(request.copy(pow = null))
        }
    }
}

private fun holdingCreateAccount(real: AccountServiceClient, reached: CompletableDeferred<Unit>) = object : AccountServiceClient by real {
    override fun CreateAccount(): GrpcCall<CreateAccountRequest, CreateAccountResponse> {
        val call = real.CreateAccount()
        return object : GrpcCall<CreateAccountRequest, CreateAccountResponse> by call {
            override suspend fun execute(request: CreateAccountRequest): CreateAccountResponse {
                reached.complete(Unit)
                awaitCancellation()
            }
        }
    }
}

class RegistrationProofTest {
    @Test
    fun leadingZeroBitsCountsAcrossBytes() {
        assertEquals(0, leadingZeroBits(byteArrayOf(0x80.toByte())))
        assertEquals(4, leadingZeroBits(byteArrayOf(0x0F, 0x00)))
        assertEquals(9, leadingZeroBits(byteArrayOf(0x00, 0x40)))
        assertEquals(16, leadingZeroBits(byteArrayOf(0x00, 0x00)))
    }

    @Test
    fun aSolvedNonceMeetsTheDifficultyOfTheChallenge() = scenario {
        val proof = solvePow(challenge, genesis, sha256Argon)

        assertEquals(challenge.challenge, proof.challenge)
        val password = challenge.challenge.toByteArray() + registrationHash(genesis) + proof.nonce.toByteArray()
        val sum = sha256Argon.hash(password, challenge.challenge.toByteArray(), Argon2Cost(4096, 2, 1))
        assertTrue(leadingZeroBits(sum) >= 4)
    }

    @Test
    fun aChallengeWithAnAbsurdCostIsRefusedBeforeAnythingIsHashed() = scenario {
        val hashed = AtomicInteger()
        val counting = Argon2id { _, _, _ -> hashed.incrementAndGet().let { ByteArray(32) } }
        val absurd = listOf(
            challenge.copy(difficulty_bits = 256),
            challenge.copy(memory_kib = -1),
            challenge.copy(memory_kib = 1_000_000_000),
            challenge.copy(iterations = 1_000_000),
            challenge.copy(parallelism = 0),
        )

        for (c in absurd) {
            val refused = assertFailsWith<ClientError.Failed> { solvePow(c, genesis, counting) }
            assertEquals(REASON_COST_UNREASONABLE, refused.reason)
        }
        assertEquals(0, hashed.get())
        solvePow(challenge, genesis, sha256Argon)
    }

    @Test
    fun theHashBindsTheLabelAndTheGenesisBytes() {
        val expected = MessageDigest.getInstance("SHA-256").digest("fresence/registration/v1".encodeToByteArray() + "genesis".encodeToByteArray())

        assertContentEquals(expected, registrationHash(genesis))
    }

    @Test
    fun aProofIsAskedForOnlyWhenTheServerAcceptsPow() {
        assertTrue(challenge.asksForPow())
        assertFalse(GetRegistrationChallengeResponse().asksForPow())
        assertFalse(challenge.copy(accepted_kinds = listOf(RegistrationProofKind.REGISTRATION_PROOF_KIND_INTEGRITY)).asksForPow())
    }

    @Test
    fun aServerThatRequiresProofRegistersADeviceWithTheRealArgon2() = scenario {
        val device = harness.device("ann")

        device.createAccount("Ann")

        assertNotNull(device.model.value.me)
    }

    @Test
    fun aRegistrationWithoutProofIsRefusedByARequiringServerAndLeavesNoAccount() = scenario {
        val device = harness.device("bob", wrapAccountService = { real -> withoutProof(real) })

        val refused = assertFailsWith<ClientError.Failed> { device.createAccount("Bob") }

        assertEquals("registration_proof_required", refused.reason)
        assertEquals(SessionState.NoAccount, device.model.value.session)
    }

    @Test
    fun aProcessKilledBeforeTheServerAnsweredStartsAgainWithoutAnAccountNotSignedOut() = scenario {
        val reached = CompletableDeferred<Unit>()
        val first = harness.device("dora", wrapAccountService = { real -> holdingCreateAccount(real, reached) })
        val registering = launch { first.createAccount("Dora") }
        reached.await()
        first.kill()

        val second = harness.device("dora", home = first.home)

        assertEquals(SessionState.NoAccount, second.model.value.session)
        second.createAccount("Dora")
        assertNotNull(second.model.value.me)
        registering.cancel()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(
            extraEnv = mapOf("FRESENCE_REGISTRATION_PROOF" to "required", "FRESENCE_REGISTRATION_KEY" to "registration-test-key-0123456789"),
        )
    }
}
