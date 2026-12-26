package app.fresence.client.rpc

import app.fresence.client.runtime.Logger
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.random.Random

const val TRACEPARENT = "traceparent"

private val currentTrace = ThreadLocal<TraceId?>()

internal class TraceId(val value: String)

internal fun currentTraceId(): String? = currentTrace.get()?.value

suspend fun <T> traced(block: suspend () -> T): T =
    if (currentTrace.get() != null) block() else withContext(currentTrace.asContextElement(TraceId(newTraceId()))) { block() }

class TracedLogger(private val sink: Logger) : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.debug(event, *traced(fields), cause = cause)

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.info(event, *traced(fields), cause = cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.warn(event, *traced(fields), cause = cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.error(event, *traced(fields), cause = cause)

    private fun traced(fields: Array<out Pair<String, Any?>>): Array<out Pair<String, Any?>> {
        val traceId = currentTraceId() ?: return fields
        return arrayOf(*fields, "trace_id" to traceId)
    }
}

internal fun newTraceId(): String = Random.nextBytes(16).toHexString()

internal fun traceparent(traceId: String): String = "00-$traceId-${Random.nextBytes(8).toHexString()}-01"

// Wire creates the OkHttp call on the caller's thread before it suspends, the interceptor runs on another one.
internal class TracingCallFactory(http: OkHttpClient) : Call.Factory {
    private val http = http.newBuilder().eventListenerFactory { SendTracker() }.build()

    override fun newCall(request: Request): Call =
        this.http.newCall(currentTrace.get()?.let { request.newBuilder().tag(TraceId::class.java, it).build() } ?: request)
}

// OkHttp retries a call over other routes and connections, so a call never reached the server only when none of its
// attempts began writing a request. The exception itself cannot tell: a connect timeout is the same
// SocketTimeoutException as a read timeout after the request left.
private class SendTracker : EventListener() {
    private val started = MutableStateFlow(false)

    override fun requestHeadersStart(call: Call) {
        started.value = true
    }

    override fun callFailed(call: Call, ioe: IOException) {
        if (!started.value) ioe.addSuppressed(RequestNotSent())
    }
}

internal class RequestNotSent : Exception("request_not_sent", null, false, false)

// Coroutines may resume with a copy of the exception that carries the original as its cause.
internal fun Throwable.requestNotSent(): Boolean = generateSequence(this) { it.cause }.any { cause -> cause.suppressed.any { it is RequestNotSent } }
