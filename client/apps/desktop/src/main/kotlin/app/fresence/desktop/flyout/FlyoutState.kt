package app.fresence.desktop.flyout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.LocalFile
import app.fresence.model.MAX_POSTS
import app.fresence.model.MediaKind
import app.fresence.model.SessionState
import app.fresence.model.avatarIn
import app.fresence.model.resolveCard
import app.fresence.ui.media.postCount
import app.fresence.ui.model.Presence
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_full
import app.fresence.ui.room.Lifetime
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.status.StatusState
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.resources.loadString
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

enum class FlyoutMode { Connecting, UpdateRequired, Ready, SignedOut }

data class FlyoutPerson(val account: AccountId, val name: String?, val presence: Presence, val dnd: Boolean, val avatar: Avatar? = null)

data class FlyoutView(val mode: FlyoutMode, val people: List<FlyoutPerson>, val online: Int, val photoLifetime: Lifetime, val canPost: Boolean)

class FlyoutState(private val agent: Agent, private val clock: Clock, zone: TimeZone) : UiViewModel() {
    val status = own(StatusState(agent, clock, zone))

    var model by mutableStateOf(agent.model.value)
        private set

    init {
        work.launch { agent.model.collect { model = it } }
    }

    fun view(now: Instant): FlyoutView = flyoutView(model, now)

    suspend fun postPhoto(path: String): FlyoutPanel {
        val model = agent.model.value
        if (model.postCount(clock.now()) >= MAX_POSTS) return FlyoutPanel.Preview(path, notice = loadString(Res.string.capture_full))
        agent.post(LocalFile(path), MediaKind.KIND_PHOTO, readyRooms(model), photoLifetime(model).duration, notify = true)
        return FlyoutPanel.Sent
    }
}

private fun photoLifetime(model: AppModel) = lifetimeOf(model.me?.content?.settings, MediaKind.KIND_PHOTO)

private fun readyRooms(model: AppModel) = model.rooms.filter { !it.joining && !it.updateNeeded }.mapTo(mutableSetOf()) { it.id }

fun flyoutView(model: AppModel, now: Instant): FlyoutView {
    val me = model.me
    val mode = when {
        me != null -> FlyoutMode.Ready
        model.session is SessionState.Starting -> FlyoutMode.Connecting
        model.session is SessionState.UpgradeRequired -> FlyoutMode.UpdateRequired
        else -> FlyoutMode.SignedOut
    }
    val others = model.rooms.flatMap { room -> room.members.filter { !it.gone && it.account != me?.account } }.distinctBy { it.account }
    val people = others.map { member ->
        val shown = model.cards.entries.firstNotNullOfOrNull { (room, cards) ->
            cards[member.account]?.takeUnless { it.sealed }?.let { room to it.card }
        }
        val card = shown?.second
        val resolved = shown?.let { (room, card) -> resolveCard(card, emptySet(), emptyMap(), now, avatar = model.avatarIn(room, member.account)) }
        val person = model.people[member.account]
        val seen = person?.lastSeen
        val presence = when {
            resolved?.sealed != null -> Presence.Incognito(resolved.sealed?.note, resolved.sealed?.until)
            person?.online == true -> Presence.Online
            seen != null -> Presence.Offline(seen)
            else -> Presence.Unknown
        }
        FlyoutPerson(member.account, card?.name?.ifBlank { null }, presence, resolved?.dnd == true, resolved?.avatar)
    }.sortedWith(compareBy({ it.presence == Presence.Unknown || it.presence is Presence.Offline }, { it.name.orEmpty().lowercase() }))
    return FlyoutView(
        mode = mode,
        people = people,
        online = people.count { it.presence == Presence.Online } + 1,
        photoLifetime = photoLifetime(model),
        canPost = readyRooms(model).isNotEmpty(),
    )
}
