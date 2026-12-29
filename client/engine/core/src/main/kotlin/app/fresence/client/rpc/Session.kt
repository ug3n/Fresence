package app.fresence.client.rpc

import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.KeyStore
import app.fresence.model.ClientError
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AuthProof
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import okio.Buffer
import okio.ByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val AUTH_CONTEXT = "fresence/auth/v1"
private val tokenMargin = 5.minutes

interface DeviceSigner {
    val deviceId: ByteString

    fun sign(message: ByteString): ByteString
}

// A token is served until five minutes before it expires. The lifetime is the server's own expiry minus the server's
// issue time, counted on the monotonic clock, so a device wall clock that is off or jumps does not age the token.
class TokenCache(private val clock: CoreClock) {
    private class Token(val value: String, val deadline: Duration)

    private val token = MutableStateFlow<Token?>(null)

    fun current(): String? = token.value?.takeIf { clock.monotonic() < it.deadline - tokenMargin }?.value

    fun set(value: String, expiresAt: Instant, issuedAt: Instant = clock.now()) {
        token.update { Token(value, clock.monotonic() + (expiresAt - issuedAt)) }
    }

    fun clear() {
        token.update { null }
    }
}

// Signs in with Challenge and SignIn, shares one sign-in between concurrent callers and signs in once more
// when a call comes back unauthenticated. UpgradeRequired and Gone halt it: later calls fail at once with the
// same error. UpgradeRequired is final; Gone is lifted once signInAgain succeeds, or by forgetRefusal before the
// identity is ready, when nothing watches the chain to check the refusal against.
class Session(
    private val env: CoreEnv,
    private val sessions: SessionServiceClient,
    private val keys: KeyStore,
    private val origin: String,
    private val signer: DeviceSigner,
    private val tokens: TokenCache,
) {
    private val pending = MutableStateFlow<CompletableDeferred<Unit>?>(null)
    private val network = MutableStateFlow(0)
    private val mutableHalted = MutableStateFlow<ClientError?>(null)

    val halted: StateFlow<ClientError?> = mutableHalted.asStateFlow()

    suspend fun <T> call(block: suspend () -> T): T = signedIn(ClientError.Offline, { it.toClientError(env.log) }, block = block)

    // A write that may have reached the server fails with Offline; one whose request never left, NotSent.
    suspend fun <T> write(block: suspend () -> T): T = signedIn(ClientError.NotSent, { it.toWriteError(env.log) }, block = block)

    // As call, but a request that never left fails with NotSent. `inDoubt` is called when the server may have taken an earlier
    // copy of the request, past an unauthenticated answer or when OkHttp sent it again: no later failure proves then that it
    // did not.
    suspend fun <T> callOrNotSent(inDoubt: () -> Unit, block: suspend () -> T): T = signedIn(
        ClientError.NotSent,
        { e -> e.toWriteError(env.log).takeIf { it == ClientError.NotSent } ?: e.toClientError() },
        inDoubt,
    ) { tellingResent(inDoubt, block) }

    // An unauthenticated answer may be for a copy OkHttp sent again after the server took the first one, so past it
    // nothing proves NotSent.
    private suspend fun <T> signedIn(unsent: ClientError, map: (Throwable) -> ClientError, inDoubt: () -> Unit = {}, block: suspend () -> T): T =
        halting({ true }) {
            signIn(unsent)
            catchNonCancel({ e ->
                if (e is GrpcException && e.grpcStatus == GrpcStatus.UNAUTHENTICATED) {
                    inDoubt()
                    tokens.clear()
                    signIn(ClientError.Offline)
                    catchNonCancel({
                        noteServerAnswer(it)
                        throw map(it).let { mapped -> if (mapped == ClientError.NotSent) ClientError.Offline else mapped }
                    }) { block() }
                } else {
                    noteServerAnswer(e)
                    throw map(e)
                }
            }) { block() }
        }

    private suspend fun signIn(unsent: ClientError) {
        try {
            ensure()
        } catch (_: ClientError.Offline) {
            currentCoroutineContext()[ServerAnswers]?.note(false)
            throw unsent
        }
    }

    // A call that needs no token: only an upgrade stops it, a revoked device may still read chains.
    suspend fun <T> callPublic(block: suspend () -> T): T = halting({ it is ClientError.UpgradeRequired }) { mapErrors(env.log) { block() } }

    suspend fun <T> writePublic(block: suspend () -> T): T = halting({ it is ClientError.UpgradeRequired }) {
        catchNonCancel({ throw it.toWriteError(env.log) }) { block() }
    }

    // A failure that reached a stream instead of a call: an upgrade halts, an unauthenticated one signs in again and a
    // device that is really revoked fails here with Gone and halts.
    suspend fun streamFailed(error: ClientError) {
        halting({ true }) {
            when (error) {
                is ClientError.UpgradeRequired -> throw error
                is ClientError.Gone -> {
                    tokens.clear()
                    ensure()
                }
                else -> Unit
            }
        }
    }

    fun forgetRefusal() {
        tokens.clear()
        mutableHalted.update { held -> held.takeUnless { it is ClientError.Gone } }
    }

    // A sign-in under way would wait for the network it began on, and every call and the stream with it.
    internal fun networkChanged() = network.update { it + 1 }

    suspend fun signInAgain() {
        tokens.clear()
        try {
            halting({ it is ClientError.UpgradeRequired }) { ensure() }
            mutableHalted.update { held -> held.takeUnless { it is ClientError.Gone } }
        } catch (e: ClientError) {
            env.log.info("session_sign_in_refused", cause = e)
        }
    }

    private suspend fun <T> halting(stops: (ClientError) -> Boolean, block: suspend () -> T): T {
        mutableHalted.value?.takeIf(stops)?.let { throw it }
        return try {
            traced(block)
        } catch (e: ClientError) {
            if (e is ClientError.UpgradeRequired || e is ClientError.Gone) {
                mutableHalted.update { held -> held as? ClientError.UpgradeRequired ?: e }
            }
            throw e
        }
    }

    private suspend fun ensure() {
        if (tokens.current() != null) return
        val mine = CompletableDeferred<Unit>()
        val current = pending.updateAndGet { it ?: mine } ?: mine
        if (current === mine) {
            env.scope.launch(env.dispatchers.default) {
                try {
                    catchNonCancel({ mine.completeExceptionally(it) }) {
                        signIn()
                        mine.complete(Unit)
                    }
                } finally {
                    pending.update { null }
                    mine.cancel()
                }
            }
        }
        current.await()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun signIn() {
        traced { mapErrors(env.log) { network.mapLatest { if (tokens.current() == null) exchange(keys.state.value.account_id) }.first() } }
    }

    private suspend fun exchange(account: ByteString): SignInResponse {
        val nonce = sessions.Challenge().execute(ChallengeRequest()).nonce
        val proof = AuthProof(device_id = signer.deviceId, nonce = nonce, server_origin = origin, account_id = account).encodeByteString()
        val signature = signer.sign(Buffer().writeUtf8(AUTH_CONTEXT).writeByte(0).write(proof).readByteString())
        val response = sessions.SignIn().execute(SignInRequest(device_id = signer.deviceId, proof = proof, sig = signature))
        val expiresAt = response.expires_at ?: throw ClientError.Failed("sign_in_without_expiry")
        val issuedAt = response.server_time?.let { Instant.fromEpochSeconds(it.epochSecond, it.nano) }
        tokens.set(response.token, Instant.fromEpochSeconds(expiresAt.epochSecond, expiresAt.nano), issuedAt ?: env.clock.now())
        return response
    }
}
