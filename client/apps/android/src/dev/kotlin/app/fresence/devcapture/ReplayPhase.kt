package app.fresence.devcapture

internal enum class ReplayEvent { ASK, GRANTED, DENIED, STOPPED }

internal enum class ReplayPhase {
    IDLE,
    ASKING,
    RECORDING,
    REFUSED,
    STOPPED,
    ;

    fun on(event: ReplayEvent): ReplayPhase = when (this to event) {
        IDLE to ReplayEvent.ASK -> ASKING
        ASKING to ReplayEvent.GRANTED -> RECORDING
        ASKING to ReplayEvent.DENIED -> REFUSED
        RECORDING to ReplayEvent.STOPPED -> STOPPED
        else -> this
    }
}
