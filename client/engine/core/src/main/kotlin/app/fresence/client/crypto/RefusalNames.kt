package app.fresence.client.crypto

import app.fresence.mls.Refusal
import app.fresence.mls.refusalFromName
import app.fresence.mls.refusalName

// The stored and reported name of a refusal reason: the crate's closed list, never the Kotlin enum constant.
object RefusalNames {
    fun of(refusal: Refusal): String = refusalName(refusal)

    fun parse(name: String): Refusal? = refusalFromName(name)
}
