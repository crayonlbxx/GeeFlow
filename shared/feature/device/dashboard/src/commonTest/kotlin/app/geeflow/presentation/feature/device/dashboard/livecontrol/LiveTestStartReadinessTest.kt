package app.geeflow.presentation.feature.device.dashboard.livecontrol

import app.geeflow.data.device.model.DeviceState
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveTestStartReadinessTest {
    @Test
    fun leftoverDrinkWeightExplainsWhyAnotherLiveRunCannotStart() {
        val blocker = liveTestStartBlocker(
            connectionStatus = DeviceState.ConnectionStatus.Connected,
            brewStatus = DeviceState.BrewStatus.Idle,
            pressureBar = 0f,
            machineFlowMlPerSecond = 0f,
            machineTelemetryAgeMillis = 100,
            scaleConnected = true,
            scaleWeightGrams = 9.5f,
            scaleSampleAgeMillis = 10,
        )

        assertContains(blocker.orEmpty(), "Empty the cup")
        assertContains(blocker.orEmpty(), "9.5 g")
        assertContains(blocker.orEmpty(), "within ±1.0 g")
    }

    @Test
    fun liveRunCanStartWhenCupIsTaredWithinTheCoordinatorThreshold() {
        assertNull(blocker(scaleWeightGrams = 1f))
        assertNull(blocker(scaleWeightGrams = -1f))
    }

    @Test
    fun staleScaleAndBusyMachineExplainTheirOwnPreflightBlockers() {
        assertEquals(
            "Waiting for a fresh BOOKOO reading.",
            blocker(scaleSampleAgeMillis = 1_001),
        )
        assertEquals(
            "Wait until the machine is idle before starting.",
            blocker(brewStatus = DeviceState.BrewStatus.Profile),
        )
    }

    private fun blocker(
        brewStatus: DeviceState.BrewStatus = DeviceState.BrewStatus.Idle,
        scaleWeightGrams: Float? = 0f,
        scaleSampleAgeMillis: Long? = 10,
    ) = liveTestStartBlocker(
        connectionStatus = DeviceState.ConnectionStatus.Connected,
        brewStatus = brewStatus,
        pressureBar = 0f,
        machineFlowMlPerSecond = 0f,
        machineTelemetryAgeMillis = 100,
        scaleConnected = true,
        scaleWeightGrams = scaleWeightGrams,
        scaleSampleAgeMillis = scaleSampleAgeMillis,
    )
}
