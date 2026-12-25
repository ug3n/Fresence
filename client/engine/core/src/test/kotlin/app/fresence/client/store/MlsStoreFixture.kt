package app.fresence.client.store

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.mls.Record
import java.io.File
import javax.crypto.SecretKey

abstract class MlsStoreFixture {
    protected val key = aesKey()

    protected fun cipher(key: SecretKey = this.key) = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }

    protected fun store(file: File, cipher: AesGcmCipher = cipher(), log: RecordingLogger = RecordingLogger()) = MlsStore(file, cipher, log)

    protected fun record(name: String, value: String) = Record(name.encodeToByteArray(), value.encodeToByteArray())
}
