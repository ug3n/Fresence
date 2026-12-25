package app.fresence.client.runtime

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.Element

typealias RoomElements = Map<RoomId, Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>>
