@file:OptIn(ExperimentalComposeRuntimeApi::class, InternalComposeApi::class, InternalComposeTracingApi::class, ComposeToolingApi::class)

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ExperimentalComposeRuntimeApi
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.runtime.tooling.CompositionObserver
import androidx.compose.runtime.tooling.ObservableComposition
import androidx.compose.runtime.tooling.setObserver
import java.io.File

class Recompositions {
    private var counting = false
    private val perScope = HashMap<String, Int>()
    private val perCause = HashMap<String, Int>()

    var passes = 0
        private set

    val scopeRuns: Int get() = perScope.values.sum()

    val functionRuns: Int get() = perFunction.values.sum()

    val busiest: List<Pair<String, Int>> get() = perScope.entries.sortedByDescending { it.value }.map { it.key to it.value }

    private val perWrite = HashMap<String, Int>()
    private var writes: ObserverHandle? = null
    private val perFunction = HashMap<String, Int>()

    fun start() {
        perScope.clear()
        perCause.clear()
        perWrite.clear()
        perFunction.clear()
        passes = 0
        counting = true
        writes = Snapshot.registerApplyObserver { changed, _ ->
            if (counting) changed.forEach { perWrite.merge(plain(it), 1, Int::plus) }
        }
        Composer.setTracer(OwnFunctions())
    }

    fun stop() {
        counting = false
        writes?.dispose()
        Composer.setTracer(null)
    }

    fun composed(function: String): Int = perFunction.entries.sumOf { (source, runs) -> if (source.substringBefore(" (") == function) runs else 0 }

    fun line(label: String, budget: Int? = null): String {
        val top = busiest.take(TOP_SCOPES).joinToString(", ") { "${it.first}=${it.second}" }
        val verdict = budget?.let { if (scopeRuns <= it) " within budget $it" else " over budget $it" }.orEmpty()
        val causes = perCause.entries.sortedByDescending { it.value }.take(TOP_SCOPES).joinToString(", ") { "${it.key}=${it.value}" }
        val written = perWrite.entries.sortedByDescending { it.value }.take(TOP_SCOPES).joinToString(", ") { "${it.key}=${it.value}" }
        val functions = perFunction.entries.sortedByDescending { it.value }.take(TOP_FUNCTIONS).joinToString(", ") { "${it.key}=${it.value}" }
        return "$label: passes=$passes scopeRuns=$scopeRuns$verdict composed=[$functions] top=[$top] causes=[$causes] writes=[$written]"
    }

    fun report(label: String, file: String, budget: Int? = null) {
        val text = line(label, budget)
        println("recomposition_count $text")
        File(REPORT_DIR, file).apply { parentFile.mkdirs() }.writeText(text + "\n")
    }

    private inner class OwnFunctions : CompositionTracer {
        override fun isTraceInProgress() = true

        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            if (info.startsWith(OWN_PACKAGE)) perFunction.merge(info.removePrefix(OWN_PACKAGE), 1, Int::plus)
        }

        override fun traceEventEnd() = Unit
    }

    @Composable
    fun Observe() {
        val composition = currentComposer.composition
        DisposableEffect(composition) {
            val handle = composition.setObserver(Counter())
            onDispose { handle?.dispose() }
        }
    }

    private inner class Counter : CompositionObserver {
        override fun onBeginComposition(composition: ObservableComposition) {
            if (counting) passes++
        }

        override fun onScopeEnter(scope: RecomposeScope) {
            if (!counting) return
            perScope.merge(scopeName(scope), 1, Int::plus)
        }

        override fun onReadInScope(scope: RecomposeScope, value: Any) = Unit

        override fun onScopeExit(scope: RecomposeScope) = Unit

        override fun onEndComposition(composition: ObservableComposition) = Unit

        override fun onScopeInvalidated(scope: RecomposeScope, value: Any?) {
            if (!counting) return
            perCause.merge("${scopeName(scope)}<-${causeText(value)}", 1, Int::plus)
        }

        override fun onScopeDisposed(scope: RecomposeScope) = Unit
    }

    private fun scopeName(scope: RecomposeScope): String {
        val block = fieldOf(scope, "block") ?: return scope.javaClass.simpleName
        val wrapped = block.javaClass.declaredFields.firstNotNullOfOrNull { fieldOf(block, it.name)?.takeIf(::isComposableLambda) }
        return shortName(wrapped?.let { fieldOf(it, "_block") } ?: block)
    }

    private fun causeText(value: Any?): String {
        val inputs = derivedInputs(value) ?: return plain(value)
        return "Derived[${inputs.take(CAUSE_INPUTS).joinToString("|") { plain(it) }}]"
    }

    private fun derivedInputs(value: Any?): List<Any>? = runCatching {
        if (value == null || !value.javaClass.name.endsWith("DerivedSnapshotState")) return null
        val record = call(value, "getCurrentRecord")!!
        val dependencies = call(record, "getDependencies")!!
        (
            generateSequence<Class<*>>(dependencies.javaClass) { it.superclass }.firstNotNullOf { runCatching { it.getDeclaredField("keys") }.getOrNull() }
                .apply { isAccessible = true }.get(dependencies) as Array<*>
            ).filterNotNull().filter { it.javaClass.name.contains("State") }
    }.getOrNull()

    private fun call(owner: Any, name: String): Any? =
        owner.javaClass.methods.first { it.name == name && it.parameterCount == 0 }.apply { isAccessible = true }.invoke(owner)

    private fun plain(value: Any?) = "${value?.javaClass?.simpleName}:${value.toString().take(CAUSE_TEXT)}"

    private fun isComposableLambda(value: Any) = value.javaClass.simpleName == "ComposableLambdaImpl"

    private fun fieldOf(owner: Any, name: String): Any? =
        runCatching { owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) }.getOrNull()

    private fun shortName(value: Any) = value.javaClass.name.substringAfterLast('.').substringBefore('/').replace(Regex("""\$\d+$"""), "")

    private companion object {
        const val OWN_PACKAGE = "app.fresence."
        const val TOP_SCOPES = 12
        const val TOP_FUNCTIONS = 30
        const val CAUSE_TEXT = 110
        const val CAUSE_INPUTS = 3
        const val REPORT_DIR = "../../../unsynced/refactor/recomposition"
    }
}
