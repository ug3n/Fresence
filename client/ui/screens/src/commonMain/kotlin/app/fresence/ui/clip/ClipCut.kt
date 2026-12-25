package app.fresence.ui.clip

import kotlin.time.Duration

data class ClipCut(val start: Duration, val end: Duration, val muted: Boolean = false)
