package app.geeflow.domain.device.recipe

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TrackingTestRecipesTest {
    @Test fun presetsAreSeededOnceAndSurviveReloadAndDeletion() {
        var persisted: String? = null
        val store = LocalLiveRecipeStore(read = { persisted }, write = { persisted = it }, initialRecipes = TrackingTestRecipes.documents)
        assertEquals(3, store.recipes.value.size)
        store.delete(TrackingTestRecipes.FLOW_ID)
        val reloaded = LocalLiveRecipeStore(read = { persisted }, write = { persisted = it })
        assertEquals(2, reloaded.recipes.value.size)
        assertTrue(reloaded.recipes.value.none { it.id == TrackingTestRecipes.FLOW_ID })
    }

    @Test fun threeProgramsTrackTheirGoalsOnASyntheticPlant() {
        for (recipe in TrackingTestRecipes.documents) {
            val engine = LiveRecipeEngine(LiveRecipeCompiler.compile(recipe), useWeight = false)
            var pressure = 0f
            var sent = 0f
            var volume = 0f
            var feedbackAt = 0L
            var observedFlow = 0f
            var reason: String? = null
            val samples = mutableListOf<Triple<Long, Float, Float>>()
            for (now in 0L..21_000L step 50) {
                pressure += (sent - pressure) * .05f / .35f
                val actualFlow = pressure * if (recipe.id == TrackingTestRecipes.PRESSURE_ID) .15f else .5f
                volume += actualFlow * .05f
                if (now % 250L == 0L) { feedbackAt = now; observedFlow = actualFlow }
                val output = engine.tick(now, RecipeMeasurements(mapOf(
                    RecipeMetric.Pressure to TimedRecipeValue(pressure, now),
                    RecipeMetric.MachineFlow to TimedRecipeValue(observedFlow, feedbackAt),
                    RecipeMetric.Volume to TimedRecipeValue(volume + 12f, now),
                )))
                if (output.finish != null) { reason = output.finish; break }
                val expectedTarget = when (recipe.id) {
                    TrackingTestRecipes.PRESSURE_ID -> 9f
                    TrackingTestRecipes.STEP_ID -> if (now < 10_000L) 2f else 3f
                    else -> 2f
                }
                assertEquals(expectedTarget, output.requestedTarget, recipe.id)
                val requestedPressure = assertNotNull(output.appliedPressureBar)
                assertTrue(requestedPressure in 0f..9f)
                if (now % 250L == 0L) { sent = requestedPressure; engine.pressureSent(sent, now) }
                samples += Triple(now, pressure, actualFlow)
            }
            assertEquals("program_complete", reason, recipe.id)
            assertEquals(null, engine.tick(21_050, RecipeMeasurements(emptyMap())).appliedPressureBar)
            val lastWindow = samples.filter { it.first >= 17_000L }
            val averagePressure = lastWindow.map { it.second }.average()
            val averageFlow = lastWindow.map { it.third }.average()
            val expectedFlow = if (recipe.id == TrackingTestRecipes.STEP_ID) 3.0 else 2.0
            if (recipe.id == TrackingTestRecipes.PRESSURE_ID) assertTrue(abs(averagePressure - 9.0) < .3)
            else assertTrue(abs(averageFlow - expectedFlow) < .55, "${recipe.id}: $averageFlow")
            println("${recipe.id}: last 3 s average pressure=$averagePressure bar flow=$averageFlow mL/s; finish=$reason")
        }
    }

    @Test fun testStopsAtTenBarAndCountsVolumeFromTheShotStart() {
        val recipe = TrackingTestRecipes.documents.first()
        fun frame(pressure: Float, volume: Float) = RecipeMeasurements(mapOf(
            RecipeMetric.Pressure to TimedRecipeValue(pressure, 0),
            RecipeMetric.Volume to TimedRecipeValue(volume, 0),
        ))
        assertEquals("pressure_limit", LiveRecipeEngine(LiveRecipeCompiler.compile(recipe), false).tick(0, frame(10f, 12f)).finish)
        val engine = LiveRecipeEngine(LiveRecipeCompiler.compile(recipe), false)
        assertNotNull(engine.tick(0, frame(0f, 12f)).appliedPressureBar)
        assertEquals("global_volume", engine.tick(0, frame(0f, 72f)).finish)
    }
}
