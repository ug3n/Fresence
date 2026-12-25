package app.fresence.client

import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.mutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map

fun <A> Flow<A>.unmuted(model: StateFlow<AppModel>, room: (A) -> RoomId): Flow<Pair<AppModel, A>> =
    map { model.value to it }.filterNot { (snapshot, arrival) -> snapshot.config.mutes(room(arrival)) }
