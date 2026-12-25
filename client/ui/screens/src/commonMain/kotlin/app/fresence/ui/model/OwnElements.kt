package app.fresence.ui.model

import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.Element

internal fun ownElements(model: AppModel, room: RoomId?): Map<DeviceId, Map<ElementId, Element>> {
    val me = checkNotNull(model.me)
    return room?.let { model.cards[it] }?.get(me.account)?.elements?.takeIf { it.isNotEmpty() }
        ?: model.cards.values.firstNotNullOfOrNull { it[me.account]?.elements?.takeIf { e -> e.isNotEmpty() } }
        ?: model.roomlessReadings
}
