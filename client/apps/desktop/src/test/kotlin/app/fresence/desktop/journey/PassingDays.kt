package app.fresence.desktop.journey

import app.fresence.model.toInstant
import app.fresence.model.toWire
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.Heartbeat
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Instant

internal class PassingDays {
    private val ahead = MutableStateFlow(Duration.ZERO)

    @Volatile
    private var heard: Instant? = null

    fun pass(time: Duration) = ahead.update { it + time }

    fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> = later(real.Subscribe())
    }

    private fun later(call: GrpcStreamingCall<SubscribeRequest, SubscribeResponse>) = object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
        override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
            val (requests, answers) = call.executeIn(scope)
            return requests to scope.produce {
                val jumps = launch {
                    ahead.drop(1).collect { time ->
                        heard?.let { send(SubscribeResponse(heartbeat = Heartbeat(server_time = (it + time).toWire()))) }
                    }
                }
                for (answer in answers) send(answer.later())
                jumps.cancel()
            }
        }
    }

    private fun SubscribeResponse.later(): SubscribeResponse {
        val beat = heartbeat ?: return this
        val time = beat.server_time?.toInstant()?.also { heard = it } ?: return this
        return copy(heartbeat = beat.copy(server_time = (time + ahead.value).toWire()))
    }
}
