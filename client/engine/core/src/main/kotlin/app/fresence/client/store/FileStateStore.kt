package app.fresence.client.store

import app.fresence.client.runtime.Logger
import java.io.File
import javax.crypto.AEADBadTagException

class FileStateStore(private val file: File, private val cipher: AesGcmCipher, private val log: Logger) {
    private val atomic = AtomicFile(file)

    fun load(): ByteArray? {
        val sealed = atomic.read() ?: return null
        return try {
            cipher.open(sealed)
        } catch (e: AEADBadTagException) {
            log.error("store_decrypt_failed", "file" to file.name, cause = e)
            setAside()
            null
        } catch (e: IllegalArgumentException) {
            log.error("store_decrypt_failed", "file" to file.name, cause = e)
            setAside()
            null
        }
    }

    fun save(data: ByteArray) {
        atomic.write(cipher.seal(data))
    }

    fun setAside() {
        setAside(file, log)
    }
}

internal fun setAside(file: File, log: Logger) {
    val aside = generateSequence(0) { it + 1 }
        .map { File(file.path + if (it == 0) ".broken" else ".broken-$it") }
        .first { !it.exists() }
    if (!file.renameTo(aside)) {
        log.error("store_set_aside_failed", "file" to file.name)
    }
}
