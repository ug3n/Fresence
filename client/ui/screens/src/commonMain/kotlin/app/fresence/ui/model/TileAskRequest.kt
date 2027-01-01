package app.fresence.ui.model

import app.fresence.model.scene.KnobValue

/** A tap on an `ask` act made outside the app. */
data class TileAskRequest(val tile: String, val act: String, val knob: KnobValue?)
