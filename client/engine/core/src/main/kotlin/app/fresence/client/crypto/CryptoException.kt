package app.fresence.client.crypto

enum class CryptoError { SIGNATURE, MALFORMED, DECRYPT }

class CryptoException(val error: CryptoError, detail: String? = null, cause: Throwable? = null) :
    Exception(listOfNotNull("crypto_" + error.name.lowercase(), detail).joinToString(": "), cause)

internal fun malformed(detail: String, cause: Throwable? = null): Nothing = throw CryptoException(CryptoError.MALFORMED, detail, cause)
