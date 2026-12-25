package app.fresence.desktop

import app.fresence.client.collect.COMMAND_PREFIX
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.runtime.Logger
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

private const val PROBE_PROPERTY = "fresence.log-collected"
private val PROBE_PERIOD = 5.seconds
private const val NOTHING = "none"
private val PROBE_IDS = SYSTEM_VALUES + setOf("app", "media", "game", "time_zone")
internal const val DEBUG_LINES = true

internal fun CoroutineScope.startCollectProbeIfEnabled(collector: Collector, config: () -> Config, log: Logger) {
    if (System.getProperty(PROBE_PROPERTY) == "true") startCollectProbe(collector, config, log)
}

private fun CoroutineScope.startCollectProbe(collector: Collector, config: () -> Config, log: Logger): Job = launch {
    while (true) {
        val own = config()
        val wanted = PROBE_IDS + own.commands.map { COMMAND_PREFIX + it.id }
        val readings = collector.collect(CollectRequest(own, null, present = true, wanted = wanted))
        log.info("desktop_collected", *collectedFields(readings))
        delay(PROBE_PERIOD)
    }
}

internal fun collectedFields(readings: Readings): Array<Pair<String, Any?>> =
    arrayOf("elements" to readings.bodies.values.joinToString("; ").ifEmpty { NOTHING })
