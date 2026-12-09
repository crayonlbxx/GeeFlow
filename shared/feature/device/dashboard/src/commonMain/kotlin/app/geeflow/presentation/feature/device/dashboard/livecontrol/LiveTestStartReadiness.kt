package app.geeflow.presentation.feature.device.dashboard.livecontrol

import app.geeflow.data.device.model.DeviceState
import app.geeflow.domain.device.LiveTestStartRequirements
import kotlin.math.abs

internal fun liveTestStartBlocker(
    connectionStatus: DeviceState.ConnectionStatus,
    brewStatus: DeviceState.BrewStatus,
    pressureBar: Float?,
    machineFlowMlPerSecond: Float?,
    machineTelemetryAgeMillis: Long?,
    scaleConnected: Boolean,
    scaleWeightGrams: Float?,
    scaleSampleAgeMillis: Long?,
): String? {
    if (connectionStatus != DeviceState.ConnectionStatus.Connected) return "Connect to the machine first."
    if (brewStatus != DeviceState.BrewStatus.Idle) return "Wait until the machine is idle before starting."
    if (pressureBar?.isFinite() != true || machineFlowMlPerSecond?.isFinite() != true) {
        return "Waiting for valid machine pressure and flow readings."
    }
    if (machineTelemetryAgeMillis == null || machineTelemetryAgeMillis !in 0..LiveTestStartRequirements.TELEMETRY_STALE_MILLIS) {
        return "Waiting for fresh machine telemetry."
    }
    if (!scaleConnected) return "Connect BOOKOO before starting live control."
    val weight = scaleWeightGrams
    if (weight == null || !weight.isFinite() || scaleSampleAgeMillis == null) {
        return "Waiting for a valid BOOKOO reading."
    }
    if (scaleSampleAgeMillis !in 0..LiveTestStartRequirements.SCALE_STALE_MILLIS) {
        return "Waiting for a fresh BOOKOO reading."
    }
    if (abs(weight) > LiveTestStartRequirements.START_WEIGHT_TOLERANCE_GRAMS) {
        return "Empty the cup, place it on BOOKOO, and tare it. Current reading: " +
            weight + " g; live start requires within ±" +
            LiveTestStartRequirements.START_WEIGHT_TOLERANCE_GRAMS + " g."
    }
    return null
}
