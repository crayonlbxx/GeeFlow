package app.geeflow.domain.device.recipe

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class TrackingTestRecipesTest {
    @Test fun presetsAreSeededOnceAndSurviveReloadAndDeletion() {
        var persisted: String? = null
        val store = LocalLiveRecipeStore(read = { persisted }, write = { persisted = it }, initialRecipes = TrackingTestRecipes.documents)
        assertEquals(5, store.recipes.value.size)
        store.delete(TrackingTestRecipes.FLOW_ID)
        val reloaded = LocalLiveRecipeStore(read = { persisted }, write = { persisted = it })
        assertEquals(4, reloaded.recipes.value.size)
        assertTrue(reloaded.recipes.value.none { it.id == TrackingTestRecipes.FLOW_ID })
        assertTrue(TrackingTestRecipes.decentEbarIds.all { id -> reloaded.recipes.value.any { it.id == id } })
    }

    @Test fun decentEbarProfilesUseBookooReportedCupFlowAndRequestedSchedules() {
        val constant = TrackingTestRecipes.documents.single { it.id == TrackingTestRecipes.DECENT_FLOW_ID }
        assertEquals(RecipeControl.CupFlow, constant.phases.single().control)
        assertEquals(RecipeUnit.GramsPerSecond, constant.phases.single().control.unit)
        assertEquals(listOf(2f to 15_000L), constant.phases.map { it.target.value to it.maximumDurationMillis })
        assertEquals(CupFlowFeedbackSource.BookooReported, constant.cupFlowFeedbackSource)
        assertTrue(constant.requiresScaleFeedback)
        assertEquals(
            listOf(2f to 10_000L, 3f to 10_000L),
            TrackingTestRecipes.documents.single { it.id == TrackingTestRecipes.DECENT_STEP_ID }
                .phases.map { it.target.value to it.maximumDurationMillis },
        )
        assertTrue(TrackingTestRecipes.documents.single { it.id == TrackingTestRecipes.DECENT_STEP_ID }
            .phases.all { it.control == RecipeControl.CupFlow && it.control.unit == RecipeUnit.GramsPerSecond })
        assertTrue(TrackingTestRecipes.decentEbarDocuments.all {
            it.machineFlowController == MachineFlowController.DecentEbarResistanceFeedForward &&
                it.cupFlowFeedbackSource == CupFlowFeedbackSource.BookooReported
        })
    }

    @Test fun trackingTestStopsAreOwnedByEachProfile() {
        TrackingTestRecipes.documents.forEach { recipe ->
            assertTrue(!recipe.settings.yieldStopEnabled, recipe.id)
            assertEquals(null, recipe.settings.maximumVolumeMl, recipe.id)
            val expectedPressureStop = if (recipe.id == TrackingTestRecipes.PRESSURE_ID) 10f else null
            assertEquals(expectedPressureStop, recipe.settings.measuredPressureStopBar, recipe.id)
            assertEquals(12f, recipe.settings.pressureCeilingBar, recipe.id)
            assertEquals(recipe.phases.sumOf { it.maximumDurationMillis } + 5_000L, recipe.settings.deadlineMillis, recipe.id)
        }
    }

    @Test fun controllerSelectionSerializesAndOlderRecipesKeepThePiDefault() {
        val newRecipe = TrackingTestRecipes.decentEbarDocuments.first().copy(testRunNotes = "18 g dose")
        val decoded = LiveRecipeJson.decode(LiveRecipeJson.encode(newRecipe))
        assertEquals(MachineFlowController.DecentEbarResistanceFeedForward, decoded.machineFlowController)
        assertEquals("18 g dose", decoded.testRunNotes)

        val oldObject = Json.parseToJsonElement(LiveRecipeJson.encode(TrackingTestRecipes.legacyDocuments.first()))
            .jsonObject.toMutableMap()
            .apply {
                remove("machineFlowController")
                remove("cupFlowFeedbackSource")
                remove("testRunNotes")
            }
        val oldJson = JsonObject(oldObject).toString()
        assertEquals(MachineFlowController.GeeFlowPi, LiveRecipeJson.decode(oldJson).machineFlowController)
        assertEquals(CupFlowFeedbackSource.DerivedFromWeight, LiveRecipeJson.decode(oldJson).cupFlowFeedbackSource)
    }

    @Test fun decentEbarProfilesSelectRawBookooFlowInsteadOfWeightDerivedFlow() {
        val decent = TrackingTestRecipes.decentEbarDocuments.first()
        assertEquals(1.7f, decent.cupFlowFeedbackValue(1.7f, 1.2f))
        val regular = TrackingTestRecipes.legacyDocuments.first()
        assertEquals(1.2f, regular.cupFlowFeedbackValue(1.7f, 1.2f))

        val engine = LiveRecipeEngine(LiveRecipeCompiler.compile(decent))
        val output = engine.tick(0, RecipeMeasurements(mapOf(
            RecipeMetric.Pressure to TimedRecipeValue(0f, 0),
            RecipeMetric.CupFlow to TimedRecipeValue(1.7f, 0),
            RecipeMetric.MachineFlow to TimedRecipeValue(.8f, 0),
            RecipeMetric.Weight to TimedRecipeValue(0f, 0),
            RecipeMetric.Volume to TimedRecipeValue(0f, 0),
        )))
        val control = output.events.single { it.type == "decentebar_flow_controller" }
        assertEquals("1.7", control.fields["measured_flow"])
        assertEquals(RecipeUnit.GramsPerSecond.name, control.fields["flow_unit"])
    }

    @Test fun previousSeededDecentEbarProfilesMigrateWithoutOverwritingRunNotesOrSettings() {
        val current = TrackingTestRecipes.decentEbarDocuments.first()
        val previous = current.copy(
            name = "Test 4 · DecentEbar flow 2 mL/s · 15 s",
            phases = current.phases.map { it.copy(
                name = "2 mL/s",
                control = RecipeControl.MachineFlow,
            ) },
            cupFlowFeedbackSource = CupFlowFeedbackSource.DerivedFromWeight,
            favorite = true,
            testRunNotes = "keep this note",
            settings = current.settings.copy(pressureSlewBarPerSecond = .8f),
        )
        val migrated = assertNotNull(TrackingTestRecipes.migratePriorDecentEbarProfile(previous))
        assertEquals(current.name, migrated.name)
        assertEquals(RecipeControl.CupFlow, migrated.phases.single().control)
        assertEquals(CupFlowFeedbackSource.BookooReported, migrated.cupFlowFeedbackSource)
        assertEquals("keep this note", migrated.testRunNotes)
        assertTrue(migrated.favorite)
        assertEquals(.8f, migrated.settings.pressureSlewBarPerSecond)

        assertEquals(null, TrackingTestRecipes.migratePriorDecentEbarProfile(previous.copy(
            phases = previous.phases.map { it.copy(target = RecipeValue(value = 2.5f)) },
        )))
    }

    @Test fun previousTrackingProfilesDropOnlyTheFormerSharedStops() {
        val current = TrackingTestRecipes.decentEbarDocuments.first()
        val old = current.copy(settings = current.settings.copy(
            targetWeightGrams = 100f,
            yieldStopEnabled = true,
            maximumVolumeMl = 60f,
            deadlineMillis = 30_000L,
            pressureCeilingBar = 9f,
            measuredPressureStopBar = 10f,
        ))
        val migrated = assertNotNull(TrackingTestRecipes.migratePriorTrackingProfile(old))
        assertEquals(36f, migrated.settings.targetWeightGrams)
        assertTrue(!migrated.settings.yieldStopEnabled)
        assertEquals(null, migrated.settings.maximumVolumeMl)
        assertEquals(20_000L, migrated.settings.deadlineMillis)
        assertEquals(12f, migrated.settings.pressureCeilingBar)
        assertEquals(null, migrated.settings.measuredPressureStopBar)

        val customized = old.copy(settings = old.settings.copy(targetWeightGrams = 72f, maximumVolumeMl = 85f, deadlineMillis = 40_000L))
        val customMigration = assertNotNull(TrackingTestRecipes.migratePriorTrackingProfile(customized))
        assertTrue(customMigration.settings.yieldStopEnabled)
        assertEquals(85f, customMigration.settings.maximumVolumeMl)
        assertEquals(40_000L, customMigration.settings.deadlineMillis)
    }

    @Test fun fiveProgramsTrackTheirGoalsOnASyntheticPlant() {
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
                    RecipeMetric.CupFlow to TimedRecipeValue(observedFlow, feedbackAt),
                    RecipeMetric.Volume to TimedRecipeValue(volume + 12f, now),
                )))
                if (output.finish != null) { reason = output.finish; break }
                val expectedTarget = when (recipe.id) {
                    TrackingTestRecipes.PRESSURE_ID -> 9f
                    TrackingTestRecipes.STEP_ID, TrackingTestRecipes.DECENT_STEP_ID -> if (now < 10_000L) 2f else 3f
                    else -> 2f
                }
                assertEquals(expectedTarget, output.requestedTarget, recipe.id)
                val requestedPressure = assertNotNull(output.appliedPressureBar)
                assertTrue(requestedPressure in 0f..12f)
                if (now % 250L == 0L) { sent = requestedPressure; engine.pressureSent(sent, now) }
                samples += Triple(now, pressure, actualFlow)
            }
            assertEquals("program_complete", reason, recipe.id)
            assertEquals(null, engine.tick(21_050, RecipeMeasurements(emptyMap())).appliedPressureBar)
            val lastSampleAt = samples.last().first
            val lastWindow = samples.filter { it.first >= lastSampleAt - 3_000L }
            val averagePressure = lastWindow.map { it.second }.average()
            val averageFlow = lastWindow.map { it.third }.average()
            val expectedFlow = if (recipe.id in setOf(TrackingTestRecipes.STEP_ID, TrackingTestRecipes.DECENT_STEP_ID)) 3.0 else 2.0
            if (recipe.id == TrackingTestRecipes.PRESSURE_ID) assertTrue(abs(averagePressure - 9.0) < .3)
            else assertTrue(abs(averageFlow - expectedFlow) < .55, "${recipe.id}: $averageFlow")
            val flowUnit = if (recipe.id in TrackingTestRecipes.decentEbarIds) "g/s" else "mL/s"
            println("${recipe.id}: last 3 s average pressure=$averagePressure bar flow=$averageFlow $flowUnit; finish=$reason")
        }
    }

    @Test fun profilePressureStopStillWorksWithoutSharedWeightOrVolumeStops() {
        val recipe = TrackingTestRecipes.documents.first()
        fun frame(now: Long, pressure: Float, weight: Float, volume: Float) = RecipeMeasurements(mapOf(
            RecipeMetric.Pressure to TimedRecipeValue(pressure, now),
            RecipeMetric.Weight to TimedRecipeValue(weight, now),
            RecipeMetric.Volume to TimedRecipeValue(volume, now),
        ))
        assertEquals("pressure_limit", LiveRecipeEngine(LiveRecipeCompiler.compile(recipe)).tick(0, frame(0, 10f, 0f, 12f)).finish)
        val engine = LiveRecipeEngine(LiveRecipeCompiler.compile(recipe))
        assertNotNull(engine.tick(0, frame(0, 0f, 150f, 12f)).appliedPressureBar)
        assertNotNull(engine.tick(10, frame(10, 0f, 250f, 5_000f)).appliedPressureBar)
        assertEquals("program_complete", engine.tick(20_000, frame(20_000, 0f, 500f, 10_000f)).finish)
    }
}
