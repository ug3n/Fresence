package app.fresence.client.delivery.publish

import app.fresence.client.identity.IdentityState
import app.fresence.model.RoomId
import fresence.content.v1.HideSettings
import fresence.content.v1.SectionContent

internal enum class PublishSeam { Collected, Planned, Sent }

internal fun interface PublishSeams {
    suspend fun reached(seam: PublishSeam)

    companion object {
        val None = PublishSeams { }
    }
}

// Everything a publish pass derives what it sends from: the stored account revision, the shown privacy rules and the
// rooms. A pass planned under one epoch is sent only while it is still the current one.
internal data class PublishEpoch(
    val account: IdentityState.Ready,
    val hide: HideSettings?,
    val incognito: Boolean,
    val hidden: Set<RoomId>,
    val rooms: Set<RoomId>,
)

internal class PlannedPass(
    val epoch: PublishEpoch,
    val sections: Map<RoomId, SectionContent>,
    val scenes: List<SceneWrite>,
    val sectionsServed: Map<RoomId, Long>,
    val scenesServed: Map<RoomId, Long>,
    val firstTryOf: Set<String>,
)
