package app.fresence.client.runtime

fun interface RandomSource {
    fun bytes(size: Int): ByteArray
}
