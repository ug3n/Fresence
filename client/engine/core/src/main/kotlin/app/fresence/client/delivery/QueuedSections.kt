package app.fresence.client.delivery

import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private class Call(val row: ContentWrite, val stillMeant: () -> Boolean)

internal class QueuedSections {
    private val rule = MutableStateFlow { _: RoomId, _: SectionContent -> true }
    private val calls = MutableStateFlow(emptyList<Call>())

    fun sendAgainOnlyIf(stands: (RoomId, SectionContent) -> Boolean) {
        rule.value = stands
    }

    fun stands(row: ContentWrite): Boolean = Content.ADAPTER.decode(row.content).section?.let { rule.value(RoomId(row.group), it) } ?: true

    // While the caller of a write waits for it, the caller answers for the row instead of the rule.
    suspend fun <T> called(row: ContentWrite, stillMeant: () -> Boolean, block: suspend () -> T): T {
        val call = Call(row, stillMeant)
        calls.update { it + call }
        try {
            return block()
        } finally {
            calls.update { it - call }
        }
    }

    fun mayLeave(row: ContentWrite): Boolean = calls.value.lastOrNull { it.row == row }?.stillMeant?.invoke() ?: stands(row)
}
