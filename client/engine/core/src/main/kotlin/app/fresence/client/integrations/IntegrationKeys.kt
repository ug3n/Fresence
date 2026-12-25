package app.fresence.client.integrations

interface IntegrationKeys {
    fun has(provider: String): Boolean

    suspend fun <T : Any> call(provider: String, request: suspend (key: String) -> KeyAnswer<T>): T?
}

sealed interface KeyAnswer<out T> {
    data class Ok<T>(val value: T) : KeyAnswer<T>

    data object RateLimited : KeyAnswer<Nothing>

    data object Rejected : KeyAnswer<Nothing>

    data class Failed(val error: Throwable) : KeyAnswer<Nothing>
}
