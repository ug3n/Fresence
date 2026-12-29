package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv

class ServerStore(env: CoreEnv, private val file: FileStateStore) {
    private val disk = StoreDisk(env)

    fun load(): ByteArray? = file.load()

    fun setAside() = file.setAside()

    suspend fun save(data: ByteArray) = disk.write { file.save(data) }

    suspend fun close() = disk.close()
}
