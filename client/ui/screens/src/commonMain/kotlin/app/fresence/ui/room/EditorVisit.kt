package app.fresence.ui.room

import app.fresence.model.RoomId

/** Where the editor is opened from: the room whose card was on screen, null for the main card, and the tile pressed there. */
class EditorVisit(val room: RoomId? = null, val tile: String? = null)
