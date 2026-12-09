package app.geeflow.domain.device.recipe

/** Repeatable app-pressure tests; DecentEbar profiles use BOOKOO-reported cup flow, in g/s. */
object TrackingTestRecipes {
    const val PRESSURE_ID = "app-control-test-pressure-9bar-20s"
    const val FLOW_ID = "app-control-test-flow-2mls-20s"
    const val STEP_ID = "app-control-test-flow-2-to-3mls"
    const val DECENT_FLOW_ID = "app-control-test-decent-flow-2mls-15s"
    const val DECENT_STEP_ID = "app-control-test-decent-flow-2-to-3mls"
    val decentEbarIds = setOf(DECENT_FLOW_ID, DECENT_STEP_ID)
    val legacyIds = setOf(PRESSURE_ID, FLOW_ID, STEP_ID)
    val ids = legacyIds + decentEbarIds

    private fun settings(phases: List<RecipePhase>) = RecipeShotSettings(
        targetWeightGrams = 36f,
        deadlineMillis = (phases.sumOf { it.maximumDurationMillis } + PROFILE_DEADLINE_GRACE_MILLIS)
            .coerceIn(1L, MAX_PROFILE_DEADLINE_MILLIS),
        pressureCeilingBar = 12f,
        commandIntervalMillis = 250,
        machineFlowGains = FlowControllerGains(.8f, .5f),
        maximumVolumeMl = null,
        yieldStopEnabled = false,
        measuredPressureStopBar = null,
    )

    private fun profile(
        id: String,
        name: String,
        phases: List<RecipePhase>,
        decentEbar: Boolean = false,
        measuredPressureStopBar: Float? = null,
    ) = LiveRecipeDocument(
        id = id,
        name = name,
        phases = phases,
        settings = settings(phases).copy(measuredPressureStopBar = measuredPressureStopBar),
        machineFlowController = if (decentEbar) MachineFlowController.DecentEbarResistanceFeedForward else MachineFlowController.GeeFlowPi,
        cupFlowFeedbackSource = if (decentEbar) CupFlowFeedbackSource.BookooReported else CupFlowFeedbackSource.DerivedFromWeight,
    )
    private fun pressure(id: String, name: String, value: Float, duration: Long) =
        RecipePhase(id, name, RecipeControl.Pressure, RecipeValue(value = value), maximumDurationMillis = duration)
    private fun flow(id: String, name: String, value: Float, duration: Long) =
        RecipePhase(id, name, RecipeControl.MachineFlow, RecipeValue(value = value), maximumDurationMillis = duration)
    private fun cupFlow(id: String, name: String, value: Float, duration: Long) =
        RecipePhase(id, name, RecipeControl.CupFlow, RecipeValue(value = value), maximumDurationMillis = duration)

    val legacyDocuments = listOf(
        profile(
            PRESSURE_ID,
            "Test 1 · App pressure 9 bar · 20 s",
            listOf(pressure("pressure", "9 bar", 9f, 20_000)),
            measuredPressureStopBar = 10f,
        ),
        profile(FLOW_ID, "Test 2 · App flow 2 mL/s · 20 s", listOf(flow("flow-2", "2 mL/s", 2f, 20_000))),
        profile(STEP_ID, "Test 3 · App flow 2 → 3 mL/s", listOf(flow("flow-2", "2 mL/s", 2f, 10_000), flow("flow-3", "3 mL/s", 3f, 10_000))),
    )

    val decentEbarDocuments = listOf(
        profile(DECENT_FLOW_ID, "Test 4 · DecentEbar cup flow 2 g/s · 15 s", listOf(cupFlow("flow-2", "2 g/s", 2f, 15_000)), decentEbar = true),
        profile(DECENT_STEP_ID, "Test 5 · DecentEbar cup flow 2 → 3 g/s · 10 s each", listOf(cupFlow("flow-2", "2 g/s", 2f, 10_000), cupFlow("flow-3", "3 g/s", 3f, 10_000)), decentEbar = true),
    )

    private const val PROFILE_DEADLINE_GRACE_MILLIS = 5_000L
    private const val MAX_PROFILE_DEADLINE_MILLIS = 86_400_000L

    /** Upgrades only the previous shipped DecentEbar test shapes; edited targets remain untouched. */
    fun migratePriorDecentEbarProfile(document: LiveRecipeDocument): LiveRecipeDocument? {
        val current = decentEbarDocuments.singleOrNull { it.id == document.id } ?: return null
        if (document.cupFlowFeedbackSource != CupFlowFeedbackSource.DerivedFromWeight) return null
        val previousShape = current.phases.map { phase ->
            Triple(phase.id, RecipeControl.MachineFlow, phase.target.value) to phase.maximumDurationMillis
        }
        val savedShape = document.phases.map { phase ->
            Triple(phase.id, phase.control, phase.target.value) to phase.maximumDurationMillis
        }
        if (savedShape != previousShape) return null
        val previousName = when (document.id) {
            DECENT_FLOW_ID -> "Test 4 · DecentEbar flow 2 mL/s · 15 s"
            DECENT_STEP_ID -> "Test 5 · DecentEbar flow 2 → 3 mL/s · 10 s each"
            else -> return null
        }
        return document.copy(
            name = if (document.name == previousName) current.name else document.name,
            phases = current.phases,
            cupFlowFeedbackSource = CupFlowFeedbackSource.BookooReported,
        )
    }

    /** Removes the former shared tracking-test stops while preserving custom profile settings. */
    fun migratePriorTrackingProfile(document: LiveRecipeDocument): LiveRecipeDocument? {
        val flowMigrated = migratePriorDecentEbarProfile(document) ?: document
        val template = documents.singleOrNull { it.id == flowMigrated.id }
            ?: return flowMigrated.takeIf { it != document }
        val old = flowMigrated.settings
        val migratedSettings = old.copy(
            targetWeightGrams = if (old.targetWeightGrams == LEGACY_YIELD_GRAMS) template.settings.targetWeightGrams else old.targetWeightGrams,
            yieldStopEnabled = if (old.targetWeightGrams == LEGACY_YIELD_GRAMS) false else old.yieldStopEnabled,
            maximumVolumeMl = if (old.maximumVolumeMl == LEGACY_VOLUME_STOP_ML) null else old.maximumVolumeMl,
            deadlineMillis = if (old.deadlineMillis == LEGACY_SHARED_DEADLINE_MILLIS) template.settings.deadlineMillis else old.deadlineMillis,
            pressureCeilingBar = if (old.pressureCeilingBar == LEGACY_PRESSURE_CEILING_BAR) template.settings.pressureCeilingBar else old.pressureCeilingBar,
            measuredPressureStopBar = if (old.measuredPressureStopBar == LEGACY_PRESSURE_STOP_BAR) {
                template.settings.measuredPressureStopBar
            } else old.measuredPressureStopBar,
        )
        val migrated = flowMigrated.copy(settings = migratedSettings)
        return migrated.takeIf { it != document }
    }

    val documents = legacyDocuments + decentEbarDocuments

    private const val LEGACY_YIELD_GRAMS = 100f
    private const val LEGACY_VOLUME_STOP_ML = 60f
    private const val LEGACY_SHARED_DEADLINE_MILLIS = 30_000L
    private const val LEGACY_PRESSURE_CEILING_BAR = 9f
    private const val LEGACY_PRESSURE_STOP_BAR = 10f
}

val LiveRecipeDocument.isTrackingTest: Boolean get() = id in TrackingTestRecipes.ids
