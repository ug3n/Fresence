package app.fresence.ui.model

import app.fresence.model.AccountId
import app.fresence.model.MediaId
import app.fresence.model.RoomId

data class MediaTarget(val room: RoomId, val owner: AccountId, val media: MediaId)
