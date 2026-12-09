package app.geeflow.domain.device.recipe

import app.geeflow.data.brew.model.PressureLocation
import app.geeflow.data.device.model.ProfilingCapabilities

enum class LiveRecipeScaleInput { None, Bookoo, Demo }

object AdaptiveFeedbackRecipe {
    const val id = "adaptive-v2-app-feedback"
    const val ceilingBar = 8f
    const val freezeBar = 7.5f
    const val stopBar = 9f
    const val volumeMl = 60f
    const val deadlineMillis = 86_400_000L
    const val commandIntervalMillis = 250L
    const val slewBarPerSecond = 1f
    const val maximumFlow = 3.5f

    val document = LiveRecipeDocument(
        id = id,
        name = "Adaptive v2 · App feedback loop",
        phases = listOf(
            RecipePhase("prefill", "Pre-infusion", RecipeControl.MachineFlow, RecipeValue(value = 4f),
                maximumDurationMillis = 8_000, pressureLimitBar = 3f,
                exits = listOf(RecipeExit(RecipeMetric.Pressure, threshold = 2.8f))),
            RecipePhase("soak", "Soak", RecipeControl.Pressure, RecipeValue(value = .1f),
                maximumDurationMillis = 3_000),
            RecipePhase("probe", "Probe", RecipeControl.FeedbackFlow, RecipeValue(value = maximumFlow),
                maximumDurationMillis = 7_000, rampMillis = 7_000, rampStart = RecipeValue(value = 1f),
                flowProbe = RecipeFlowProbe(7_000, ceilingBar)),
            RecipePhase("extraction", "Extraction", RecipeControl.FeedbackFlow,
                maximumDurationMillis = deadlineMillis),
        ),
        settings = RecipeShotSettings(pressureCeilingBar = ceilingBar, maximumVolumeMl = volumeMl,
            deadlineMillis = deadlineMillis, commandIntervalMillis = commandIntervalMillis,
            pressureSlewBarPerSecond = slewBarPerSecond, machineFlowGains = FlowControllerGains(.8f, .5f)),
        sourceIdentity = "https://decentespresso.com/first_decent_espresso",
    )

    fun upwardTarget(wanted: Float, lastSent: Float, elapsedMillis: Long, capabilities: ProfilingCapabilities): Float {
        val range = capabilities.livePressure.getValue(PressureLocation.Pump)
        val limit = lastSent + slewBarPerSecond * elapsedMillis.coerceAtLeast(0) / 1_000f
        val requested = minOf(wanted, limit)
        val quantized = range.quantize(requested)
        // Rounding up at the rate boundary would increase pressure faster than the configured slew.
        return if (quantized > limit + .0001f) range.quantize(quantized - range.resolution) else quantized
    }
}

internal data class AdaptiveFlowEstimate(
    val sample: TimedRecipeValue,
    val cupWeight: Float,
    val sourceOffset: Float,
)

internal class AdaptiveFeedbackFlow {
    private var firstQualifyingAt: Long? = null
    private var blendStartedAt: Long? = null
    private var basisOffset = 0f
    private val pumpWindow = ProbeWindow()
    private val blendedWindow = ProbeWindow()
    private var pumpPeak: Float? = null
    private var blendedPeak: Float? = null
    var learned: Float? = null
        private set
    private var learnedWithScale = false

    fun estimate(pump: TimedRecipeValue, cup: TimedRecipeValue?, cupGain: Float): AdaptiveFlowEstimate {
        if (cup == null) {
            if (blendStartedAt == null) firstQualifyingAt = null
            return AdaptiveFlowEstimate(pump, 0f, 0f)
        }
        // 1 g/mL is an approximation for the combined control signal. Raw readings
        // are still recorded separately as inlet mL/s and beverage g/s.
        val cupEquivalentFlow = cup.value
        if (blendStartedAt == null) {
            if (cupGain < 2f || cup.value <= .3f) firstQualifyingAt = null
            else {
                val first = firstQualifyingAt ?: cup.atMillis.also { firstQualifyingAt = it }
                if (cup.atMillis - first >= 250) {
                    blendStartedAt = cup.atMillis
                    basisOffset = cupEquivalentFlow - pump.value
                }
            }
        }
        val start = blendStartedAt ?: return AdaptiveFlowEstimate(pump, 0f, 0f)
        val weight = .8f * ((cup.atMillis - start) / 1_000f).coerceIn(0f, 1f)
        val combined = pump.value * (1f - weight) + cupEquivalentFlow * weight
        return AdaptiveFlowEstimate(TimedRecipeValue(combined, maxOf(pump.atMillis, cup.atMillis)), weight, basisOffset * weight)
    }

    fun observe(pump: TimedRecipeValue, estimate: AdaptiveFlowEstimate, belowPressureLimit: Boolean) {
        if (!belowPressureLimit) {
            pumpWindow.clear()
            blendedWindow.clear()
            return
        }
        pumpWindow.add(pump)?.let { pumpPeak = maxOf(pumpPeak ?: 0f, it) }
        if (estimate.cupWeight >= .8f) {
            blendedWindow.add(estimate.sample)?.let { blendedPeak = maxOf(blendedPeak ?: 0f, it) }
        } else blendedWindow.clear()
    }

    fun finishProbe(maximumFlow: Float): Float? {
        learnedWithScale = blendedPeak != null
        learned = (blendedPeak ?: pumpPeak)?.coerceAtMost(maximumFlow)
        return learned
    }

    fun holdTarget(estimate: AdaptiveFlowEstimate): Float =
        (requireNotNull(learned) + if (learnedWithScale) 0f else estimate.sourceOffset)
            .coerceIn(0f, AdaptiveFeedbackRecipe.maximumFlow)

    private class ProbeWindow {
        private val samples = ArrayDeque<TimedRecipeValue>()
        private var lastStamp = Long.MIN_VALUE

        fun clear() = samples.clear()

        fun add(sample: TimedRecipeValue): Float? {
            if (sample.atMillis <= lastStamp) return null
            lastStamp = sample.atMillis
            samples.addLast(sample)
            while (sample.atMillis - samples.first().atMillis > 500) samples.removeFirst()
            if (samples.size < 2 || sample.atMillis - samples.first().atMillis < 200) return null
            val sorted = samples.map { it.value }.sorted()
            val middle = sorted.size / 2
            val median = (sorted[middle] + sorted[(sorted.size - 1) / 2]) / 2
            return median.takeIf { it >= .3f }
        }
    }
}
