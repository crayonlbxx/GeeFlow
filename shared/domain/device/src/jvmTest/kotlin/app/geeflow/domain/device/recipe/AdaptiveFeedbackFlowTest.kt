package app.geeflow.domain.device.recipe

import app.geeflow.data.brew.model.PressureLocation
import app.geeflow.data.device.model.ProfilingCapabilities
import app.geeflow.data.device.model.TargetRange
import app.geeflow.domain.device.CupFlowEstimator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdaptiveFeedbackFlowTest {
    private val capabilities = ProfilingCapabilities(livePressure = mapOf(PressureLocation.Pump to TargetRange(0f, 12f, .1f)))

    @Test fun summaryStartsAtProbeImmediatelyAfterSoak() {
        assertEquals("probe", AdaptiveFeedbackRecipe.document.summaryExtractionPhaseId())
    }

    @Test fun existingAdaptivePresetDropsLegacyFortySecondCutoff() {
        var stored: String? = null
        val old = AdaptiveFeedbackRecipe.document.let { recipe ->
            recipe.copy(settings = recipe.settings.copy(deadlineMillis = 40_000L), phases = recipe.phases.map {
                if (it.id == "extraction") it.copy(maximumDurationMillis = 40_000L) else it
            })
        }
        LocalLiveRecipeStore(read = { stored }, write = { stored = it }).save(old)
        val migrated = LocalLiveRecipeStore(read = { stored }, write = { stored = it }).recipes.value.single()
        assertEquals(AdaptiveFeedbackRecipe.deadlineMillis, migrated.settings.deadlineMillis)
        assertEquals(AdaptiveFeedbackRecipe.deadlineMillis, migrated.phases.last().maximumDurationMillis)
        assertEquals(old.settings.maximumVolumeMl, migrated.settings.maximumVolumeMl)
        assertEquals(old.settings.pressureCeilingBar, migrated.settings.pressureCeilingBar)
    }

    @Test fun lateScaleHandoffPreservesTheLearnedErrorAtTheSameOperatingPoint() {
        val flow = AdaptiveFeedbackFlow()
        for (at in 0L..500L step 250) {
            val pump = TimedRecipeValue(1f, at)
            val estimate = flow.estimate(pump, TimedRecipeValue(2f, at), .5f)
            assertEquals(0f, estimate.cupWeight)
            flow.observe(pump, estimate, belowPressureLimit = true)
        }
        assertEquals(1f, flow.finishProbe(3.5f))
        for (at in 750L..2_000L step 250) {
            val pump = TimedRecipeValue(1f, at)
            val estimate = flow.estimate(pump, TimedRecipeValue(2f, at), 4f)
            assertEquals(0f, flow.holdTarget(estimate) - estimate.sample.value, .001f)
            if (at <= 1_000L) assertEquals(0f, estimate.cupWeight)
            if (at == 2_000L) assertEquals(.8f, estimate.cupWeight)
        }
    }

    @Test fun probeChoosesSustainedBlendedFlowOverAQuantizedPumpReading() {
        val flow = AdaptiveFeedbackFlow()
        for (at in 0L..2_000L step 125) {
            val pump = TimedRecipeValue(1f, at)
            val cup = TimedRecipeValue(if (at == 1_750L) 6f else 2f, at)
            flow.observe(pump, flow.estimate(pump, cup, 4f), belowPressureLimit = true)
        }
        assertEquals(1.8f, assertNotNull(flow.finishProbe(3.5f)), .01f)
    }

    @Test fun probeRejectsRepeatedStampsAndFlowAtThePressureLimit() {
        val flow = AdaptiveFeedbackFlow()
        repeat(10) {
            val pump = TimedRecipeValue(2f, 0L)
            flow.observe(pump, flow.estimate(pump, null, 0f), belowPressureLimit = true)
        }
        val high = TimedRecipeValue(3f, 250L)
        flow.observe(high, flow.estimate(high, null, 0f), belowPressureLimit = false)
        assertNull(flow.finishProbe(3.5f))
    }

    @Test fun threePuckResistancesLearnOrderedFlowsWithPressureOnlyCommands() {
        val fine = simulate(resistance = 5f, useWeight = true)
        val middle = simulate(resistance = 3f, useWeight = true)
        val coarse = simulate(resistance = 1.6f, useWeight = true)
        assertTrue(coarse.learned > middle.learned + .15f && middle.learned > fine.learned + .15f,
            "coarse=${coarse.learned}, just right=${middle.learned}, fine=${fine.learned}")
        assertTrue(listOf(coarse, middle, fine).all { it.usedCup && it.extracted })
        assertTrue(simulate(resistance = 1.4f, useWeight = false).let {
            !it.usedCup && it.extracted && it.finish in setOf("profile_volume_stop", "shot_deadline")
        })
    }

    @Test fun measuredPressureFreezesAndReducesTheTargetWithoutAnImplicitNineBarStop() {
        val engine = engine(useWeight = false)
        engine.tick(0, frame(0, .5f, 1f, 0f))
        engine.pressureSent(2f, 250)
        val frozen = engine.tick(500, frame(500, 7.5f, 1f, 1f))
        assertTrue(assertNotNull(frozen.appliedPressureBar) <= 2f)
        assertTrue("measured_pressure_freeze" in frozen.constraints)
        val reduced = engine.tick(750, frame(750, 8f, 1f, 2f))
        assertTrue(assertNotNull(reduced.appliedPressureBar) <= 1.5f)
        val atNineBar = engine.tick(1_000, frame(1_000, 9f, 1f, 3f))
        assertNull(atNineBar.finish)
        assertNotNull(atNineBar.appliedPressureBar)
        assertNotNull(engine.tick(1_250, frame(1_250, 0f, 0f, 3f)).appliedPressureBar)
    }

    @Test fun volumeLimitCountsThisShotAndScaleYieldCanEndItEarlier() {
        val engine = engine(useWeight = false)
        assertNull(engine.tick(0, frame(0, 0f, 0f, 12f)).finish)
        assertEquals("profile_volume_stop", engine.tick(300, frame(300, 2f, 2f, 72f)).finish)
        val scaled = engine(useWeight = true)
        assertEquals("profile_weight_stop", scaled.tick(0, frame(0, 0f, 0f, 0f, 36f)).finish)
    }

    @Test fun historicalTelemetryReplaysWithFinitePressureAndQualifiedCupFeedback() {
        for (name in listOf("adaptive-replay-cup-flow.csv", "adaptive-replay-native-flow.csv")) {
            val engine = engine(useWeight = true)
            val estimator = CupFlowEstimator(windowMillis = 1_000, minimumWindowMillis = 500)
            var flow: Float? = null
            var priorScaleStamp = Long.MIN_VALUE
            var usedCup = false
            val rows = requireNotNull(javaClass.getResourceAsStream("/live_recipes/$name"))
                .bufferedReader().use { it.readLines().drop(1) }
            for (row in rows) {
                val (now, pumpAt, cupAt, pressure, pump) = row.split(',')
                val weight = row.substringAfterLast(',').toFloat()
                if (cupAt.toLong() > priorScaleStamp) {
                    flow = estimator.add(cupAt.toLong(), weight)
                    priorScaleStamp = cupAt.toLong()
                }
                val output = engine.tick(now.toLong(), frame(
                    now.toLong(), pressure.toFloat(), pump.toFloat(), 0f, weight, flow, pumpAt.toLong(), priorScaleStamp,
                ))
                output.appliedPressureBar?.let { assertTrue(it.isFinite() && it in 0f..8f) }
                usedCup = usedCup || output.hasCupFeedback
            }
            assertTrue(usedCup, name)
        }
    }

    private data class Result(val learned: Float, val usedCup: Boolean, val extracted: Boolean, val finish: String?)

    /** Deterministic delayed plant. Pressure changes do not alter cup mass immediately. */
    private fun simulate(resistance: Float, useWeight: Boolean): Result {
        val engine = engine(useWeight)
        val estimator = CupFlowEstimator(windowMillis = 1_000, minimumWindowMillis = 500)
        var command = 0f
        var sentAt = 0L
        var pressure = 0f
        var weight = 0f
        var volume = 0f
        var learned = 0f
        var usedCup = false
        var extracted = false
        var finish: String? = null
        val delayed = ArrayDeque<Float>()
        for (now in 0L..40_000L step 50) {
            pressure += (command - pressure) * .15f
            val pump = pressure / resistance
            volume += pump * .05f
            delayed.addLast(pump)
            if (delayed.size > 12 && volume >= 3f) weight += delayed.removeFirst() * .05f
            else if (delayed.size > 12) delayed.removeFirst()
            val flow = estimator.add(now, weight)
            val output = engine.tick(now, frame(now, pressure, pump, volume, weight.takeIf { useWeight }, flow.takeIf { useWeight }))
            if (output.finish != null) {
                finish = output.finish
                break
            }
            output.events.firstOrNull { it.type == "adaptive_flow_learned" }?.let {
                learned = it.fields.getValue("flow_ml_equivalent_per_s").toFloat()
            }
            usedCup = usedCup || output.hasCupFeedback
            extracted = extracted || output.phaseId == "extraction"
            val wanted = assertNotNull(output.appliedPressureBar)
            if (now - sentAt >= 250) {
                val next = AdaptiveFeedbackRecipe.upwardTarget(wanted, command, now - sentAt, capabilities)
                assertTrue(next in 0f..8f && next - command <= (now - sentAt) / 1_000f + .0001f)
                if (abs(next - command) > .0001f) {
                    command = next
                    sentAt = now
                    engine.pressureSent(command, now)
                }
            }
        }
        return Result(learned, usedCup, extracted, finish)
    }

    private val RecipeEngineOutput.hasCupFeedback: Boolean
        get() = events.any { it.fields["cup_blend_weight"]?.toFloatOrNull()?.let { weight -> weight > 0f } == true }

    private fun engine(useWeight: Boolean) = LiveRecipeEngine(LiveRecipeCompiler.compile(AdaptiveFeedbackRecipe.document), useWeight)

    private fun frame(
        now: Long, pressure: Float, pump: Float, volume: Float, weight: Float? = null, cup: Float? = null,
        machineAt: Long = now, scaleAt: Long = now,
    ) = RecipeMeasurements(buildMap {
        put(RecipeMetric.Pressure, TimedRecipeValue(pressure, machineAt))
        put(RecipeMetric.MachineFlow, TimedRecipeValue(pump, machineAt))
        put(RecipeMetric.Volume, TimedRecipeValue(volume, machineAt))
        weight?.let { put(RecipeMetric.Weight, TimedRecipeValue(it, scaleAt)) }
        cup?.let { put(RecipeMetric.CupFlow, TimedRecipeValue(it, scaleAt)) }
    })
}
