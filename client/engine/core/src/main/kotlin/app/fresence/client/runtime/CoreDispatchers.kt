package app.fresence.client.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

class CoreDispatchers(val default: CoroutineDispatcher, val io: CoroutineDispatcher) {
    companion object {
        val Default = CoreDispatchers(Dispatchers.Default, Dispatchers.IO)

        fun of(dispatcher: CoroutineDispatcher) = CoreDispatchers(dispatcher, dispatcher)
    }
}
