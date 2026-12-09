package app.geeflow.domain.device.recipe

/** Repeatable app-pressure tests; machine flow remains an inlet telemetry estimate, in mL/s. */
object TrackingTestRecipes {
    const val PRESSURE_ID = "app-control-test-pressure-9bar-20s"
    const val FLOW_ID = "app-control-test-flow-2mls-20s"
    const val STEP_ID = "app-control-test-flow-2-to-3mls"
    val ids = setOf(PRESSURE_ID, FLOW_ID, STEP_ID)
    const val measuredPressureStopBar = 10f

    private val settings = RecipeShotSettings(
        targetWeightGrams = 100f,
        deadlineMillis = 30_000,
        maximumVolumeMl = 60f,
        pressureCeilingBar = 9f,
        pressureSlewBarPerSecond = 1f,
        commandIntervalMillis = 250,
        machineFlowGains = FlowControllerGains(.8f, .5f),
    )
    private fun pressure(id: String, name: String, value: Float, duration: Long) =
        RecipePhase(id, name, RecipeControl.Pressure, RecipeValue(value = value), maximumDurationMillis = duration)
    private fun flow(id: String, name: String, value: Float, duration: Long) =
        RecipePhase(id, name, RecipeControl.MachineFlow, RecipeValue(value = value), maximumDurationMillis = duration)

    val documents = listOf(
        LiveRecipeDocument(id = PRESSURE_ID, name = "Test 1 · App pressure 9 bar · 20 s",
            phases = listOf(pressure("pressure", "9 bar", 9f, 20_000)), settings = settings),
        LiveRecipeDocument(id = FLOW_ID, name = "Test 2 · App flow 2 mL/s · 20 s",
            phases = listOf(flow("flow-2", "2 mL/s", 2f, 20_000)), settings = settings),
        LiveRecipeDocument(id = STEP_ID, name = "Test 3 · App flow 2 → 3 mL/s",
            phases = listOf(flow("flow-2", "2 mL/s", 2f, 10_000), flow("flow-3", "3 mL/s", 3f, 10_000)), settings = settings),
    )
}

val LiveRecipeDocument.isTrackingTest: Boolean get() = id in TrackingTestRecipes.ids
