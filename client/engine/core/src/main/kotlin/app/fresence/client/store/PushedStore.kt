package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.model.ClientError
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

// pushed.pb: the values local programs pushed, by name. In each element id is the name, observed_at the time of the
// push and valid_for the whole lifetime, absent when the value never expires. Neither names nor values are logged.
class PushedStore(private val env: CoreEnv, private val file: FileStateStore) {
    private val disk = env.dispatchers.io.limitedParallelism(1)
    private val mutableState = MutableStateFlow(load())

    val state: StateFlow<Map<String, Element>> = mutableState.asStateFlow()

    suspend fun edit(transform: (Map<String, Element>) -> Map<String, Element>) = withContext(disk) {
        val current = mutableState.value
        val next = transform(current)
        if (next != current) {
            try {
                file.save(SectionContent.ADAPTER.encode(SectionContent(elements = next.values.toList())))
            } catch (e: IOException) {
                env.log.error("store_pushed_write_failed", cause = e)
                throw ClientError.Failed("pushed_write_failed")
            }
            mutableState.value = next
        }
    }

    private fun load(): Map<String, Element> {
        val bytes = file.load() ?: return emptyMap()
        return try {
            SectionContent.ADAPTER.decode(bytes).elements.associateBy { it.id }
        } catch (e: IOException) {
            env.log.error("store_pushed_unreadable", cause = e)
            file.setAside()
            emptyMap()
        }
    }
}
