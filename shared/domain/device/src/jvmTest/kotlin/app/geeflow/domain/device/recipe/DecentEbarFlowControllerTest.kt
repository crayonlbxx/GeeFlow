package app.geeflow.domain.device.recipe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DecentEbarFlowControllerTest {
    @Test fun incrementalPStepsPressureAndDampsWhenFlowIsRecovering() {
        val controller = DecentEbarFlowController()
        val first = controller.update(
            MachineFlowController.DecentEbarIncrementalP,
            targetFlow = 2f,
            flowUnit = RecipeUnit.MillilitresPerSecond,
            sample = TimedRecipeValue(3f, 0),
            nowMillis = 0,
            currentPressureBar = 4f,
            pressureCapBar = 9f,
        )
        assertEquals(2f, first.pressureBar, .001f)
        assertEquals("false", first.diagnostic?.fields?.get("moving_toward_target"))

        val recovering = controller.update(
            MachineFlowController.DecentEbarIncrementalP,
            targetFlow = 2f,
            flowUnit = RecipeUnit.MillilitresPerSecond,
            sample = TimedRecipeValue(2.8f, 1_300),
            nowMillis = 1_300,
            currentPressureBar = 4f,
            pressureCapBar = 9f,
        )
        assertEquals(3.4f, recovering.pressureBar, .001f)
        assertEquals("true", recovering.diagnostic?.fields?.get("moving_toward_target"))
        assertEquals(2.4f, recovering.diagnostic?.fields?.get("step_multiplier")?.toFloat() ?: error("Missing multiplier"), .001f)
    }

    @Test fun incrementalPWaitsForIntervalAndAUniqueSensorSample() {
        val controller = DecentEbarFlowController()
        controller.update(
            MachineFlowController.DecentEbarIncrementalP,
            2f,
            RecipeUnit.MillilitresPerSecond,
            TimedRecipeValue(2f, 0),
            0,
            3f,
            9f,
        )
        val tooSoon = controller.update(
            MachineFlowController.DecentEbarIncrementalP,
            2f,
            RecipeUnit.MillilitresPerSecond,
            TimedRecipeValue(0f, 1_000),
            249,
            3f,
            9f,
        )
        assertEquals(3f, tooSoon.pressureBar)
        assertNull(tooSoon.diagnostic)

        val duplicate = controller.update(
            MachineFlowController.DecentEbarIncrementalP,
            2f,
            RecipeUnit.MillilitresPerSecond,
            TimedRecipeValue(2f, 0),
            250,
            3f,
            9f,
        )
        assertEquals(3f, duplicate.pressureBar)
        assertNull(duplicate.diagnostic)
    }

    @Test fun feedForwardAdaptsResistanceAndHoldsLowOnOverspeed() {
        val controller = DecentEbarFlowController()
        val first = controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            2f,
            RecipeUnit.GramsPerSecond,
            TimedRecipeValue(0f, 0),
            0,
            0f,
            9f,
        )
        assertEquals(2f, first.pressureBar, .001f)
        assertEquals(3f, controller.resistanceEstimateBarPerFlowUnit)
        assertEquals("GramsPerSecond", first.diagnostic?.fields?.get("flow_unit"))
        assertEquals("700", first.diagnostic?.fields?.get("controller_interval_ms"))

        val learned = controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            2f,
            RecipeUnit.GramsPerSecond,
            TimedRecipeValue(1f, 1_300),
            1_300,
            2f,
            9f,
        )
        assertEquals(2.6f, controller.resistanceEstimateBarPerFlowUnit!!, .001f)
        assertEquals(2.8f, learned.pressureBar, .001f)

        val overspeed = controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            2f,
            RecipeUnit.GramsPerSecond,
            TimedRecipeValue(3.2f, 2_600),
            2_600,
            learned.pressureBar,
            9f,
        )
        assertEquals(0f, overspeed.pressureBar)
        assertEquals("overspeed_hold", overspeed.diagnostic?.fields?.get("mode"))
        assertEquals("0.0", overspeed.diagnostic?.fields?.get("recovery_pressure_bar"))
        assertEquals("overspeed_timeout", controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            2f,
            RecipeUnit.GramsPerSecond,
            TimedRecipeValue(3.2f, 6_600),
            6_600,
            0f,
            9f,
        ).diagnostic?.fields?.get("mode"))
    }

    @Test fun nativeSignedFlowSampleIsNotClampedBeforeControl() {
        val controller = DecentEbarFlowController()
        val step = controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            targetFlow = 2f,
            flowUnit = RecipeUnit.GramsPerSecond,
            sample = TimedRecipeValue(-0.2f, 0),
            nowMillis = 0,
            currentPressureBar = 0f,
            pressureCapBar = 9f,
        )
        assertEquals("-0.2", step.diagnostic?.fields?.get("measured_flow"))
        assertEquals(2f, step.pressureBar)
    }

    @Test fun feedForwardResistanceCanCarryAcrossAFlowPhaseChange() {
        val controller = DecentEbarFlowController()
        controller.update(
            MachineFlowController.DecentEbarResistanceFeedForward,
            2f,
            RecipeUnit.GramsPerSecond,
            TimedRecipeValue(1f, 0),
            0,
            3f,
            9f,
        )
        val resistance = assertNotNull(controller.resistanceEstimateBarPerFlowUnit)
        controller.reset(3f, preserveResistance = true)
        assertEquals(resistance, controller.resistanceEstimateBarPerFlowUnit)
        controller.reset(3f)
        assertNull(controller.resistanceEstimateBarPerFlowUnit)
    }
}
