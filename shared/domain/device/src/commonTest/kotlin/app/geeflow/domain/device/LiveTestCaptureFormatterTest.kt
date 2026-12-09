package app.geeflow.domain.device

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Clock

class LiveTestCaptureFormatterTest {
    @Test fun exportsVersionedJsonlCsvAndVerificationReport() {
        val state = LiveTestRunState(
            mode = LiveTestMode.ShadowControl,
            captureEvents = listOf(
                LiveTestCaptureEvent("configuration", Clock.System.now(), 0, mapOf(
                    "settings_validated_for_physical_control" to "false",
                    "flow_control_algorithm" to "DecentEbarResistanceFeedForward",
                    "controller_feedback_source" to "bookoo_reported_flow_g_per_s",
                    "controller_update_interval_ms" to "700",
                    "yield_stop_enabled" to "false",
                    "profile_volume_stop_ml" to "",
                    "profile_measured_pressure_stop_bar" to "10.0",
                    "test_run_notes" to "18 g dose, light roast",
                )),
                LiveTestCaptureEvent("scale_packet", Clock.System.now(), null, mapOf("packet_hex" to "030B\"00")),
                LiveTestCaptureEvent("bookoo_flow_smoothing_command", Clock.System.now(), 0, emptyMap()),
                LiveTestCaptureEvent("bookoo_tare_command", Clock.System.now(), 0, emptyMap()),
                LiveTestCaptureEvent("bookoo_timer_start_command", Clock.System.now(), 0, emptyMap()),
                LiveTestCaptureEvent("bookoo_native_flow_ready", Clock.System.now(), 0, emptyMap()),
                LiveTestCaptureEvent("bookoo_flow_smoothing_restored", Clock.System.now(), null, emptyMap()),
                LiveTestCaptureEvent("machine_frame_modbus_tx", Clock.System.now(), null, emptyMap()),
                LiveTestCaptureEvent("command_enqueued", Clock.System.now(), 100, mapOf("command_id" to "1")),
                LiveTestCaptureEvent("command_acknowledged", Clock.System.now(), 110, mapOf("acknowledgement_latency_ms" to "18")),
                LiveTestCaptureEvent("stop_confirmation", Clock.System.now(), null, mapOf("confirmed" to "true")),
                LiveTestCaptureEvent("run_ended", Clock.System.now(), null, mapOf("reason" to "user_stop")),
            ),
            samples = listOf(
                LiveTestSample(
                    elapsedMillis = 500,
                    machineTelemetryAt = Clock.System.now(),
                    scaleReceivedAt = null,
                    machineSampleAgeMillis = 10,
                    scaleSampleAgeMillis = null,
                    phaseId = "flow-2",
                    pressureBar = 4f,
                    machineFlowMlPerSecond = 1.8f,
                    weightGrams = 2f,
                    derivedCupFlowGramsPerSecond = 1.7f,
                    reportedCupFlowGramsPerSecond = 1.6f,
                    targetPressureBar = 4f,
                    requestedControlValue = 2f,
                    requestedControlUnit = "GramsPerSecond",
                    requestedPressureBar = 4f,
                    commandedPressureBar = 4f,
                    pumpedVolumeMl = 0.9f,
                    brewBoilerTempC = 93f,
                    controlFlowValue = 1.6f,
                    controlFlowUnit = "GramsPerSecond",
                    controlFlowSource = "bookoo_reported_flow",
                    controllerDiagnostics = mapOf(
                        "algorithm" to "DecentEbarResistanceFeedForward",
                        "mode" to "tracking",
                        "flow_error" to "0.4",
                        "estimated_resistance_bar_per_flow_unit" to "2.2",
                        "flow_slope_per_second" to "0.1",
                        "proposed_pressure_bar" to "4.4",
                    ),
                ),
            ),
        )

        val jsonl = LiveTestCaptureFormatter.jsonl(state)
        assertEquals(12, jsonl.lineSequence().filter(String::isNotEmpty).count())
        assertContains(jsonl, "\"schema_version\":1")
        assertContains(jsonl, "030B\\\"00")
        val csv = LiveTestCaptureFormatter.csv(state)
        assertContains(csv, "elapsed_ms,machine_telemetry_at")
        assertContains(csv, "estimated_resistance_bar_per_flow_unit")
        assertContains(csv, "control_flow_value,control_flow_unit,control_flow_source")
        assertContains(csv, "1.6,\"GramsPerSecond\",\"bookoo_reported_flow\"")
        assertContains(csv, "0.9,93.0")
        val report = LiveTestCaptureFormatter.verificationReport(state)
        assertContains(report, "Maximum command acknowledgement latency: 18 ms")
        assertContains(report, "Flow-control algorithm: DecentEbarResistanceFeedForward")
        assertContains(report, "Controller feedback source: bookoo_reported_flow_g_per_s")
        assertContains(report, "Profile yield stop: disabled")
        assertContains(report, "Profile pumped-volume stop: none")
        assertContains(report, "Profile measured-pressure stop: 10.0 bar")
        assertContains(report, "Native-flow readiness confirmations: 1")
        assertContains(report, "BOOKOO smoothing restore result: bookoo_flow_smoothing_restored")
        assertContains(report, "Controller-flow tracking by phase:")
        assertContains(report, "source=bookoo_reported_flow")
        assertContains(report, "Shot and setup notes: 18 g dose, light roast")
        assertContains(report, "flow MAE=")
        assertContains(report, "Machine diagnostic frames captured: 1")
        assertContains(report, "Hydraulic response validated: no")
    }
}
