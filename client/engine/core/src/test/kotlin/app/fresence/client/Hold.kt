package app.fresence.client

import com.squareup.wire.GrpcCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

// Keeps the calls it wraps on the device while armed, as a server that does not answer.
class Hold {
    private val gate = AtomicReference<CompletableDeferred<Unit>?>(null)
    private val reached = CompletableDeferred<Unit>()

    fun <Q : Any, R : Any> on(call: GrpcCall<Q, R>): GrpcCall<Q, R> = object : GrpcCall<Q, R> by call {
        override suspend fun execute(request: Q): R {
            gate.get()?.let {
                reached.complete(Unit)
                it.await()
            }
            return call.execute(request)
        }
    }

    // What happens elsewhere between the caller's last read and its write: the server gets the request after `other`.
    suspend fun overtake(action: suspend () -> Unit, other: suspend () -> Unit) = coroutineScope {
        val request = CompletableDeferred<Unit>()
        gate.set(request)
        val caller = launch(start = CoroutineStart.UNDISPATCHED) { action() }
        reached.await()
        gate.set(null)
        try {
            other()
        } finally {
            request.complete(Unit)
        }
    }

    // What Back does to a page: its call is cancelled while the server has not answered.
    suspend fun cancelCaller(action: suspend () -> Unit) = coroutineScope {
        val answer = CompletableDeferred<Unit>()
        gate.set(answer)
        val caller = launch(start = CoroutineStart.UNDISPATCHED) { action() }
        reached.await()
        caller.cancelAndJoin()
        answer.complete(Unit)
    }
}
