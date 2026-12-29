package app.fresence.ui.media.capture

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal object ShotFileDispatchers {
    val io: CoroutineDispatcher = Dispatchers.IO
}
