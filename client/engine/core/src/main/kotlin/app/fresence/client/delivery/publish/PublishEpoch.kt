package app.fresence.client.delivery.publish

import app.fresence.client.delivery.holdingBack
import app.fresence.client.identity.IdentityState
import app.fresence.model.RoomId
import fresence.content.v1.Content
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
    val ofUnreadPosts: Boolean = false,
) {
    val isEmpty: Boolean get() = sections.isEmpty() && scenes.isEmpty()

    // What goes out now, and what waits until the rooms of `posts` were read. Each part is held by its own refusals.
    fun splitAt(posts: Set<String>, logged: Map<RoomId, SectionContent>, held: (SceneWrite) -> Boolean): Pair<PlannedPass, PlannedPass> {
        val sure = sections.holdingBack(posts, logged, sectionsServed.keys)
        val waiting = sections.filter { (room, content) -> sure[room] != content }
        val served = sectionsServed - (waiting.keys - sure.keys)
        return PlannedPass(epoch, sure.withoutRefused(held), scenes, served, scenesServed, firstTryOf) to
            PlannedPass(epoch, waiting.withoutRefused(held), emptyList(), emptyMap(), emptyMap(), emptySet(), ofUnreadPosts = true)
    }
}

// A post that changed waits until its rooms were read, on a pause of its own: readings, cards and owed sections go on
// without the change. The key of every other pass is Unit, whose pause holds the whole queue.
internal data object UnreadPostsKey

internal fun Map<RoomId, SectionContent>.withoutRefused(held: (SceneWrite) -> Boolean): Map<RoomId, SectionContent> =
    filterNot { (room, content) -> held(SceneWrite(room, Content(section = content))) }
