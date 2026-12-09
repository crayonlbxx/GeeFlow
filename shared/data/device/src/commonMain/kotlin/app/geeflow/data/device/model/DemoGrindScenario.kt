package app.geeflow.data.device.model

/** Puck resistance scenarios for the Demo device. */
enum class DemoGrindScenario(internal val resistanceMultiplier: Float) {
    TooCoarse(.55f),
    JustRight(1f),
    TooFine(2.15f),
}
