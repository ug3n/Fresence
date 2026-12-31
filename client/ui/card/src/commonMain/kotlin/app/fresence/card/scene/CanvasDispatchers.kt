package app.fresence.card.scene

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal object CanvasDispatchers {
    /** One replay at a time: the layers of several at once would not fit a weak phone. */
    val replay: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)

    val digest: CoroutineDispatcher = Dispatchers.Default

    val disk: CoroutineDispatcher = Dispatchers.Default
}
