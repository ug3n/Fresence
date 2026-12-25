package app.fresence.ui.app

import app.fresence.media.Live

enum class LeaseOptOut(val reason: String, val stillOpen: Map<Live, Int>) {
    ;

    companion object {
        const val CEILING = 0
    }
}

private var leftOpenOnPurpose: LeaseOptOut? = null

fun leavingOpen(optOut: LeaseOptOut) {
    leftOpenOnPurpose = optOut
}

internal fun takeLeaseOptOut(): LeaseOptOut? = leftOpenOnPurpose.also { leftOpenOnPurpose = null }
