package app.fresence.uikit

import kotlin.random.Random
import kotlin.reflect.KClass

fun <T> ddmin(items: List<T>, fails: (List<T>) -> Boolean): List<T> {
    var kept = items
    var chunk = kept.size / 2
    while (chunk >= 1) {
        var start = 0
        while (start < kept.size) {
            val candidate = kept.take(start) + kept.drop(start + chunk)
            if (candidate.isNotEmpty() && fails(candidate)) kept = candidate else start += chunk
        }
        chunk /= 2
    }
    return kept
}

class PhaseFound<E>(val events: List<E>, val message: String, val runs: Int) {
    override fun toString(): String = "after $runs runs, shrunk to $events: $message"
}

class PhaseProperty<P : Any, E : Any>(
    private val start: P,
    val eventKinds: List<KClass<out E>>,
    private val event: (KClass<out E>, Random) -> E,
    private val phaseKey: (P) -> Any = { it::class },
    private val violation: (step: (P, E) -> P, before: P, event: E) -> String?,
) {
    fun replay(step: (P, E) -> P, events: List<E>): String? {
        var phase = start
        for (next in events) {
            violation(step, phase, next)?.let { return it }
            phase = step(phase, next)
        }
        return null
    }

    fun hunt(step: (P, E) -> P, seed: Int, runs: Int, runLength: Int, visited: MutableSet<Pair<Any, KClass<*>>> = mutableSetOf()): PhaseFound<E>? {
        val random = Random(seed)
        repeat(runs) { run ->
            var phase = start
            val events = mutableListOf<E>()
            repeat(random.nextInt(1, runLength)) {
                val key = phaseKey(phase)
                val unvisited = eventKinds.filter { key to it !in visited }
                val kind = if (unvisited.isNotEmpty() && random.nextInt(10) < 7) unvisited.random(random) else eventKinds.random(random)
                val next = event(kind, random)
                visited += key to kind
                events += next
                if (violation(step, phase, next) != null) {
                    val shrunk = ddmin(events) { replay(step, it) != null }
                    return PhaseFound(shrunk, checkNotNull(replay(step, shrunk)), run + 1)
                }
                phase = step(phase, next)
            }
        }
        return null
    }
}
