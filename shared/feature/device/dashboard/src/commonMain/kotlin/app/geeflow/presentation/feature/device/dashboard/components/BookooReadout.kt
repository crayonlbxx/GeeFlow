package app.geeflow.presentation.feature.device.dashboard.components

import app.geeflow.data.brew.model.BrewScaleSample
import app.geeflow.presentation.feature.device.dashboard.model.oneSecondScaleFlowSeries

/** Prefer the final settled weight in history; a disconnected live scale is not a fresh reading. */
internal fun bookooReadoutWeight(
    history: Boolean,
    scaleConnected: Boolean,
    liveWeight: Float?,
    recordedSamples: List<BrewScaleSample>,
    finalWeight: Float?,
): Float? {
    val recordedWeight = recordedSamples.lastOrNull { it.decoded && it.weightGrams != null }?.weightGrams
    return if (history && recordedWeight != null) finalWeight ?: recordedWeight
    else liveWeight.takeIf { scaleConnected }
}

internal fun latestBookooFlow(samples: List<BrewScaleSample>): Float? =
    samples.lastOrNull { it.decoded && it.smoothedFlowGramsPerSecond != null }?.smoothedFlowGramsPerSecond
        ?: oneSecondScaleFlowSeries(samples).lastOrNull()?.second
        ?: samples.lastOrNull { it.decoded && it.reportedFlowGramsPerSecond != null }?.reportedFlowGramsPerSecond
