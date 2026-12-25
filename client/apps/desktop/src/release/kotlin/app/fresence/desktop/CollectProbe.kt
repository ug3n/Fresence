package app.fresence.desktop

import app.fresence.client.collect.Collector
import app.fresence.client.runtime.Logger
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope

internal const val DEBUG_LINES = false

internal fun CoroutineScope.startCollectProbeIfEnabled(collector: Collector, config: () -> Config, log: Logger) = Unit
