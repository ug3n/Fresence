package app.fresence.ui.model

import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.scene.LookValues
import fresence.content.v1.Element

internal class OwnShown(val elements: Map<DeviceId, Map<ElementId, Element>>, val behind: Set<LookValues>)

internal fun ownShown(model: AppModel, room: RoomId?): OwnShown {
    val me = checkNotNull(model.me)
    val card = room?.let { model.cards[it] }?.get(me.account)?.takeIf { it.elements.isNotEmpty() }
        ?: model.cards.values.firstNotNullOfOrNull { cards -> cards[me.account]?.takeIf { it.elements.isNotEmpty() } }
    return if (card != null) OwnShown(card.elements, card.behind) else OwnShown(model.roomlessReadings, model.roomlessBehind)
}

internal fun ownElements(model: AppModel, room: RoomId?): Map<DeviceId, Map<ElementId, Element>> = ownShown(model, room).elements
