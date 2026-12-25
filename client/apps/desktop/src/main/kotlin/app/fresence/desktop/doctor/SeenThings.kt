package app.fresence.desktop.doctor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal enum class SeenKind { WINDOWS, PLAYERS, GAMES }

// The title is held only to apply hide rules again, it is never reported.
internal data class SeenThing(val ids: List<String>, val name: String? = null, val title: String = "")

// things is null until the source was read once.
internal data class SeenSource(
    val label: String? = null,
    val supported: Boolean = false,
    val failing: Boolean = false,
    val things: Map<List<String>, SeenThing>? = null,
)

// What the collect path met since the app started.
internal class SeenThings {
    private val sources = MutableStateFlow(emptyMap<SeenKind, SeenSource>())

    fun source(kind: SeenKind): SeenSource = sources.value[kind] ?: SeenSource()

    fun supports(kind: SeenKind, supported: Boolean, label: String? = null) = change(kind) { it.copy(supported = supported, label = label) }

    fun read(kind: SeenKind, failing: Boolean) = change(kind) { it.copy(failing = failing, things = it.things.orEmpty()) }

    fun see(kind: SeenKind, ids: List<String?>, name: String? = null, title: String = "") {
        val given = ids.filterNotNull().filter { it.isNotEmpty() }.distinct()
        if (given.isEmpty()) return
        change(kind) { it.copy(things = it.things.orEmpty() + (given to SeenThing(given, name?.takeIf(String::isNotEmpty), title))) }
    }

    private fun change(kind: SeenKind, how: (SeenSource) -> SeenSource) {
        sources.update { it + (kind to how(it[kind] ?: SeenSource())) }
    }
}

internal val seenThings = SeenThings()
