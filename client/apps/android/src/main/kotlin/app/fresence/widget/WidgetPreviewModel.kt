package app.fresence.widget

import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.Me
import app.fresence.model.MemberCard
import app.fresence.model.MemberView
import app.fresence.model.PersonView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.SessionState
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.local.v1.Config
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun key(seed: Int) = ByteArray(32) { (seed + it).toByte() }.toByteString()

private fun phone(seed: Int) = Device(device_id = key(seed), name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE)

private class Friend(val seed: Int, val name: String) {
    val account = AccountId(key(seed))
    val device = DeviceId(key(seed + 1))
}

internal fun previewModel(now: Instant): AppModel {
    val mine = AccountId(key(1))
    val myDevice = DeviceId(key(2))
    val friends = listOf(
        Friend(10, "Theo"),
        Friend(20, "Maya"),
    )
    val room = RoomId(key(100))
    val content = AccountContent(main_card = Card(name = "Nika"), devices = listOf(phone(2)))
    val cards = friends.associate { friend ->
        val card = Card(
            name = friend.name,
            devices = listOf(phone(friend.seed + 1)),
            layout = Layout(),
        )
        friend.account to MemberCard(card, 1, emptyMap())
    }
    return AppModel.initial(Config()).copy(
        session = SessionState.Online,
        me = Me(mine, myDevice, listOf(DeviceView(myDevice, DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE)), content, 1, null),
        rooms = listOf(
            RoomView(
                room,
                RoomName("Friends"),
                listOf(MemberView(mine, false)) + friends.map { MemberView(it.account, false) },
                emptyList(),
                false,
                false,
            ),
        ),
        people = friends.associate { friend ->
            val phone = DeviceView(friend.device, DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE)
            friend.account to PersonView(friend.account, true, now - 5.seconds, 1, listOf(phone))
        },
        cards = mapOf(room to cards),
    )
}
