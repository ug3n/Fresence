package app.fresence.client.rpc

import app.fresence.model.ClientError
import app.fresence.model.SERVER_LIMITS

typealias LimitPasses = app.fresence.model.LimitPasses

typealias LimitOwner = app.fresence.model.LimitOwner

typealias LimitKind = app.fresence.model.LimitKind

// Null when the error is no limit. An unknown limit waits only as long as the server said, and is final without that.
fun ClientError.limitKind(): LimitKind? = when (this) {
    is ClientError.Limit -> SERVER_LIMITS[reason] ?: LimitKind(if (retryAfter != null) LimitPasses.AfterWait else LimitPasses.Never, owner = null)
    is ClientError.NotAllowed -> SERVER_LIMITS[reason]
    else -> null
}

fun ClientError.Limit.clears(): Boolean = retryAfter != null || SERVER_LIMITS[reason]?.resentAsIs == true
