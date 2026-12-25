package app.fresence.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.PowerMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.filters.LargeTest
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

private const val ITERATIONS = 10

@OptIn(ExperimentalMetricApi::class)
@LargeTest
class AppBenchmarks {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupWithoutProfile() = startup(CompilationMode.None())

    @Test
    fun startupWithProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun demoJourneyFrames() = demoJourney(FrameTimingMetric())

    @Test
    fun demoJourneyPower() {
        // Power rails exist only on devices with ODPM hardware; emulators skip here.
        assumeTrue(PowerMetric.deviceSupportsHighPrecisionTracking())
        demoJourney(PowerMetric(PowerMetric.Type.Energy()))
    }

    private fun startup(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = targetAppId(),
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode,
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        startActivityAndWait()
    }

    private fun demoJourney(metric: Metric) = benchmarkRule.measureRepeated(
        packageName = targetAppId(),
        metrics = listOf(metric),
        compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            enterDemoMode()
        },
    ) {
        browseDemoRoom()
    }
}
