package app.geeflow.presentation.feature.device.dashboard.model

import app.geeflow.data.brew.model.BrewScaleSample
import app.geeflow.domain.device.CupFlowEstimator

/** Reconstruct a one-second scale-flow series for older shots without stored estimates. */
internal fun oneSecondScaleFlowSeries(samples: List<BrewScaleSample>): List<Pair<BrewScaleSample, Float>> {
    val estimator = CupFlowEstimator(windowMillis = 1_000L, minimumWindowMillis = 500L)
    return samples.filter { it.decoded }.sortedBy { it.elapsedMillis }.mapNotNull { sample ->
        val calculated = sample.weightGrams?.let { estimator.add(sample.elapsedMillis, it) }
        (sample.smoothedFlowGramsPerSecond ?: calculated)?.let { sample to it }
    }
}
