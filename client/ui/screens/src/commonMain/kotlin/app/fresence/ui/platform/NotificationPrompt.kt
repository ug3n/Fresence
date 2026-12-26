package app.fresence.ui.platform

interface NotificationPrompt {
    val due: Boolean

    suspend fun ask()
}
