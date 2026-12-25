package app.fresence.platform.collect

import android.app.NotificationManager
import android.content.Context
import fresence.content.v1.Dnd

class DndTracker(private val context: Context) {
    fun read(): Dnd? = dndOf(context.getSystemService(NotificationManager::class.java).currentInterruptionFilter)
}

fun dndOf(interruptionFilter: Int): Dnd? = when (interruptionFilter) {
    NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> null
    else -> Dnd()
}
