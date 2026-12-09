package app.geeflow.domain.device.recipe

import kotlin.math.abs
import kotlin.math.min

/**
 * Pressure feedback laws adapted from DecentEbar. The active flow signal and its unit are
 * supplied by the recipe, so the same law can consume LITA flow or BOOKOO-reported cup flow.
 *
 * Required Notice: Copyright 2026 akiskev <akiskev@gmail.com>. If you use, copy, modify, or share
 * this software, mention akiskev and keep this notice with the software.
 * License: https://polyformproject.org/licenses/noncommercial/1.0.0
 *
 * The DecentEbar test profiles use BOOKOO-reported cup flow in g/s, like the source app. Other
 * machine-flow recipes can still select this law with LITA inlet flow in mL/s.
 */
data class DecentEbarFlowControlStep(
    val pressureBar: Float,
    val diagnostic: RecipeRuntimeEvent?,
)

/** Experimental DecentEbar control laws. One instance belongs to one recipe-engine run. */
class DecentEbarFlowController {
    var resistanceEstimateBarPerFlowUnit: Float? = null
        private set

    private var lastUpdateAtMillis: Long? = null
    private var lastSampleAtMillis: Long? = null
    private var lastFlow: Float? = null
    private var lastTrackingPressureBar: Float? = null
    private var overspeedStartMillis: Long? = null
    private var heldPressureBar = 0f

    fun reset(currentPressureBar: Float, preserveResistance: Boolean = false) {
        require(currentPressureBar.isFinite() && currentPressureBar >= 0f)
        heldPressureBar = currentPressureBar
        val resistance = resistanceEstimateBarPerFlowUnit.takeIf { preserveResistance }
        resistanceEstimateBarPerFlowUnit = resistance
        lastUpdateAtMillis = null
        lastSampleAtMillis = null
        lastFlow = null
        lastTrackingPressureBar = null
        overspeedStartMillis = null
    }

    fun update(
        algorithm: MachineFlowController,
        targetFlow: Float,
        flowUnit: RecipeUnit,
        sample: TimedRecipeValue,
        nowMillis: Long,
        currentPressureBar: Float,
        pressureCapBar: Float,
    ): DecentEbarFlowControlStep {
        require(algorithm != MachineFlowController.GeeFlowPi)
        require(flowUnit == RecipeUnit.MillilitresPerSecond || flowUnit == RecipeUnit.GramsPerSecond)
        require(targetFlow.isFinite() && targetFlow >= 0f)
        // Preserve the scale's native signed flow sample. DecentEbar passes that value through;
        // clamping it here would change the feedback signal during scale jitter or backflow.
        require(sample.value.isFinite())
        require(currentPressureBar.isFinite() && pressureCapBar.isFinite() && pressureCapBar >= 0f)

        val previousUpdate = lastUpdateAtMillis
        val intervalMillis = when (algorithm) {
            MachineFlowController.DecentEbarIncrementalP -> INCREMENTAL_P_INTERVAL_MILLIS
            MachineFlowController.DecentEbarResistanceFeedForward -> RESISTANCE_FEED_FORWARD_INTERVAL_MILLIS
            MachineFlowController.GeeFlowPi -> error("GeeFlow PI must use its existing regulator")
        }
        if (previousUpdate != null && nowMillis - previousUpdate < intervalMillis) {
            return DecentEbarFlowControlStep(heldPressureBar, null)
        }
        if (lastSampleAtMillis?.let { sample.atMillis <= it } == true) {
            return DecentEbarFlowControlStep(heldPressureBar, null)
        }

        val previousFlow = lastFlow
        val sampleDeltaSeconds = previousFlow?.let {
            (sample.atMillis - (lastSampleAtMillis ?: sample.atMillis)).coerceAtLeast(1L).toFloat() / 1_000f
        } ?: 0f
        val flowSlope = if (sampleDeltaSeconds > 0f && previousFlow != null) {
            (sample.value - previousFlow) / sampleDeltaSeconds
        } else 0f
        val error = targetFlow - sample.value

        val result = when (algorithm) {
            MachineFlowController.GeeFlowPi -> error("GeeFlow PI must use its existing regulator")
            MachineFlowController.DecentEbarIncrementalP -> incrementalP(
                targetFlow,
                sample.value,
                previousFlow,
                currentPressureBar,
                pressureCapBar,
                error,
            )
            MachineFlowController.DecentEbarResistanceFeedForward -> resistanceFeedForward(
                targetFlow,
                sample.value,
                flowSlope,
                currentPressureBar,
                pressureCapBar,
                nowMillis,
            )
        }

        lastUpdateAtMillis = nowMillis
        lastSampleAtMillis = sample.atMillis
        lastFlow = sample.value
        heldPressureBar = result.pressureBar
        return DecentEbarFlowControlStep(
            pressureBar = result.pressureBar,
            diagnostic = RecipeRuntimeEvent(
                type = "decentebar_flow_controller",
                fields = result.fields + mapOf(
                    "algorithm" to algorithm.name,
                    "flow_unit" to flowUnit.name,
                    "target_flow" to targetFlow.toString(),
                    "measured_flow" to sample.value.toString(),
                    "flow_error" to error.toString(),
                    "flow_slope_per_second" to flowSlope.toString(),
                    "sample_at_ms" to sample.atMillis.toString(),
                    "controller_interval_ms" to intervalMillis.toString(),
                    "current_pressure_bar" to currentPressureBar.toString(),
                    "pressure_cap_bar" to pressureCapBar.toString(),
                    "proposed_pressure_bar" to result.pressureBar.toString(),
                ),
            ),
        )
    }

    private fun incrementalP(
        target: Float,
        flow: Float,
        previousFlow: Float?,
        currentPressure: Float,
        cap: Float,
        error: Float,
    ): LawResult {
        val movingTowardTarget = when {
            error < -INCREMENTAL_DEADBAND && previousFlow != null -> flow < previousFlow
            error > INCREMENTAL_DEADBAND && previousFlow != null -> flow > previousFlow
            else -> false
        }
        val rawMultiplier = (abs(error) / INCREMENTAL_DEADBAND).coerceAtMost(INCREMENTAL_MAX_MULTIPLIER)
        val multiplier = if (movingTowardTarget) rawMultiplier * 0.3f else rawMultiplier
        val step = INCREMENTAL_STEP_BAR * multiplier
        val pressure = when {
            flow > target + INCREMENTAL_DEADBAND -> currentPressure - step
            flow < target - INCREMENTAL_DEADBAND -> currentPressure + step
            else -> currentPressure
        }.coerceIn(0f, cap)
        return LawResult(
            pressure,
            mapOf(
                "mode" to if (abs(error) <= INCREMENTAL_DEADBAND) "deadband" else "tracking",
                "deadband_flow_units_per_s" to INCREMENTAL_DEADBAND.toString(),
                "step_bar" to step.toString(),
                "step_multiplier" to multiplier.toString(),
                "moving_toward_target" to movingTowardTarget.toString(),
            ),
        )
    }

    private fun resistanceFeedForward(
        target: Float,
        flow: Float,
        flowSlope: Float,
        currentPressure: Float,
        cap: Float,
        nowMillis: Long,
    ): LawResult {
        var resistance = resistanceEstimateBarPerFlowUnit ?: COLD_START_RESISTANCE
        resistance = resistance.coerceIn(MIN_RESISTANCE, MAX_RESISTANCE)

        val overspeed = flow > target + OVERSPEED_BAND
        if (!overspeed) lastTrackingPressureBar = currentPressure
        val pushingPressure = if (overspeed) lastTrackingPressureBar ?: currentPressure else currentPressure
        val observedResistance = if (flow > FLOW_FLOOR && pushingPressure > PRESSURE_FLOOR) {
            pushingPressure / flow
        } else null
        if (observedResistance != null) {
            val loosening = observedResistance < resistance
            if (loosening || abs(flowSlope) <= STABLE_FLOW_SLOPE) {
                val rate = if (loosening) ADAPT_DOWN_RATE else ADAPT_UP_RATE
                resistance = ((1f - rate) * resistance + rate * observedResistance).coerceIn(MIN_RESISTANCE, MAX_RESISTANCE)
                resistanceEstimateBarPerFlowUnit = resistance
            }
        } else if (resistanceEstimateBarPerFlowUnit == null) {
            resistanceEstimateBarPerFlowUnit = resistance
        }

        val mode: String
        val rawPressure: Float
        if (overspeed) {
            val started = overspeedStartMillis ?: nowMillis.also { overspeedStartMillis = it }
            mode = if (nowMillis - started >= OVERSPEED_TIMEOUT_MILLIS) "overspeed_timeout" else "overspeed_hold"
            rawPressure = RECOVERY_PRESSURE_BAR
        } else {
            overspeedStartMillis = null
            mode = "tracking"
            val predictedFlow = flow // Prediction horizon is 0 s for this test profile.
            val trim = TRIM_GAIN * (target - predictedFlow)
            rawPressure = target * resistance + trim
        }

        val riseLimited = min(rawPressure, currentPressure + MAX_RISE_PER_UPDATE_BAR)
        val floor = if (flow > target) 0f else min(min(PRESSURE_FLOOR_BAR, target * resistance), cap)
        val pressure = riseLimited.coerceIn(floor, cap)
        return LawResult(
            pressure,
            mapOf(
                "mode" to mode,
                "observed_resistance_bar_per_flow_unit" to observedResistance?.toString().orEmpty(),
                "estimated_resistance_bar_per_flow_unit" to resistance.toString(),
                "feed_forward_pressure_bar" to (target * resistance).toString(),
                "feedback_trim_bar" to if (overspeed) "0.0" else (TRIM_GAIN * (target - flow)).toString(),
                "raw_pressure_bar" to rawPressure.toString(),
                "overspeed_band_flow_units_per_s" to OVERSPEED_BAND.toString(),
                "recovery_pressure_bar" to RECOVERY_PRESSURE_BAR.toString(),
                "pressure_floor_bar" to floor.toString(),
                "max_rise_per_update_bar" to MAX_RISE_PER_UPDATE_BAR.toString(),
                "overspeed_timeout_ms" to OVERSPEED_TIMEOUT_MILLIS.toString(),
            ),
        )
    }

    private data class LawResult(val pressureBar: Float, val fields: Map<String, String>)

    companion object {
        const val INCREMENTAL_P_INTERVAL_MILLIS = 250L
        const val RESISTANCE_FEED_FORWARD_INTERVAL_MILLIS = 700L
        const val INCREMENTAL_DEADBAND = 0.1f
        const val INCREMENTAL_STEP_BAR = 0.25f
        const val INCREMENTAL_MAX_MULTIPLIER = 8f
        const val COLD_START_RESISTANCE = 3f
        const val MIN_RESISTANCE = 0.5f
        const val MAX_RESISTANCE = 12f
        const val ADAPT_DOWN_RATE = 0.4f
        const val ADAPT_UP_RATE = 0.1f
        const val STABLE_FLOW_SLOPE = 0.6f
        const val TRIM_GAIN = 0.8f
        const val OVERSPEED_BAND = 1f
        const val RECOVERY_PRESSURE_BAR = 0f
        const val OVERSPEED_TIMEOUT_MILLIS = 4_000L
        const val PRESSURE_FLOOR_BAR = 2f
        const val MAX_RISE_PER_UPDATE_BAR = 0.8f
        private const val FLOW_FLOOR = 0.3f
        private const val PRESSURE_FLOOR = 0.3f
    }
}
