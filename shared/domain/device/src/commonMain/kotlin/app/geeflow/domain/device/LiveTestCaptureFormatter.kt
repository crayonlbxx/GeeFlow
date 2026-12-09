package app.geeflow.domain.device

import app.geeflow.domain.device.recipe.RecipeUnit

/** Stable, versioned text exports for offline timing and controller review. */
object LiveTestCaptureFormatter {
    fun jsonl(state: LiveTestRunState): String = buildString {
        state.captureEvents.forEach { event ->
            append("{\"schema_version\":1,\"event\":")
            append(event.type.jsonString())
            append(",\"recorded_at\":")
            append(event.recordedAt.toString().jsonString())
            append(",\"elapsed_ms\":")
            append(event.elapsedMillis?.toString() ?: "null")
            append(",\"fields\":{")
            event.fields.entries.forEachIndexed { index, (key, value) ->
                if (index > 0) append(',')
                append(key.jsonString()).append(':').append(value.jsonString())
            }
            append("}}\n")
        }
    }

    fun csv(state: LiveTestRunState): String = buildString {
        appendLine("elapsed_ms,machine_telemetry_at,scale_received_at,machine_sample_age_ms,scale_sample_age_ms,phase_id,pressure_bar,machine_flow_ml_per_s,pumped_volume_ml,brew_boiler_temp_c,weight_g,derived_cup_flow_g_per_s,reported_cup_flow_g_per_s,target_pressure_bar,requested_control_value,requested_control_unit,requested_pressure_bar,commanded_pressure_bar,constraints,flow_controller,controller_mode,flow_error,estimated_resistance_bar_per_flow_unit,flow_slope_per_second,controller_proposed_pressure_bar,control_flow_value,control_flow_unit,control_flow_source")
        state.samples.forEach { sample ->
            append(sample.elapsedMillis).append(',')
            append(csvValue(sample.machineTelemetryAt?.toString())).append(',')
            append(csvValue(sample.scaleReceivedAt?.toString())).append(',')
            append(sample.machineSampleAgeMillis?.toString().orEmpty()).append(',')
            append(sample.scaleSampleAgeMillis?.toString().orEmpty()).append(',')
            append(csvValue(sample.phaseId))
            append(',').append(sample.pressureBar?.toString().orEmpty())
            append(',').append(sample.machineFlowMlPerSecond?.toString().orEmpty())
            append(',').append(sample.pumpedVolumeMl?.toString().orEmpty())
            append(',').append(sample.brewBoilerTempC?.toString().orEmpty())
            append(',').append(sample.weightGrams?.toString().orEmpty())
            append(',').append(sample.derivedCupFlowGramsPerSecond?.toString().orEmpty())
            append(',').append(sample.reportedCupFlowGramsPerSecond?.toString().orEmpty())
            append(',').append(sample.targetPressureBar?.toString().orEmpty())
            append(',').append(sample.requestedControlValue?.toString().orEmpty())
            append(',').append(csvValue(sample.requestedControlUnit))
            append(',').append(sample.requestedPressureBar?.toString().orEmpty())
            append(',').append(sample.commandedPressureBar?.toString().orEmpty())
            append(',').append(csvValue(sample.constraints))
            append(',').append(csvValue(sample.controllerDiagnostics["algorithm"]))
            append(',').append(csvValue(sample.controllerDiagnostics["mode"]))
            append(',').append(sample.controllerDiagnostics["flow_error"].orEmpty())
            append(',').append(sample.controllerDiagnostics["estimated_resistance_bar_per_flow_unit"].orEmpty())
            append(',').append(sample.controllerDiagnostics["flow_slope_per_second"].orEmpty())
            append(',').append(sample.controllerDiagnostics["proposed_pressure_bar"].orEmpty())
            append(',').append(sample.controlFlowValue?.toString().orEmpty())
            append(',').append(csvValue(sample.controlFlowUnit))
            append(',').append(csvValue(sample.controlFlowSource))
            appendLine()
        }
    }

    fun verificationReport(state: LiveTestRunState): String {
        val commands = state.captureEvents.filter { it.type == "command_enqueued" }
        val probeTargets = state.captureEvents.filter { it.type == "probe_target_write_requested" }
        val completedProbeTargets = state.captureEvents.filter { it.type == "probe_target_write_completed" }
        val probeModeChanges = state.captureEvents.filter { it.type == "probe_mode_switch_completed" }
        val modeProbeConfig = state.captureEvents.firstOrNull {
            it.type in setOf("command_probe_configuration", "mode_switch_probe_configuration", "native_priority_probe_configuration")
        }
        val modeProbeStages = state.captureEvents.filter { it.type == "probe_stage_summary" }
        val modbusRequests = state.captureEvents.count { it.type == "modbus_tx" || it.type == "machine_frame_modbus_tx" }
        val validatedModbusResponses = state.captureEvents.count {
            it.type == "modbus_response_validated" || it.type == "machine_frame_modbus_response_validated"
        }
        val acknowledgements = state.captureEvents.mapNotNull { event ->
            if (event.type == "command_acknowledged") event.fields["acknowledgement_latency_ms"]?.toLongOrNull() else null
        }
        val lastEnd = state.captureEvents.indexOfLast { it.type == "run_ended" }
        val postStopCommands = if (lastEnd < 0) 0 else state.captureEvents.drop(lastEnd + 1).count { it.type == "command_enqueued" }
        return buildString {
            appendLine("Live brew capture verification")
            appendLine("Mode: ${state.mode ?: "unknown"}")
            state.captureEvents.firstOrNull { it.type == "demo_grind" }?.fields?.get("scenario")?.let {
                appendLine("Simulated grind · $it")
            }
            appendLine("Full local recipe snapshot included: ${state.recipeSnapshot != null}")
            appendLine("Captured samples: ${state.samples.size}")
            state.captureEvents.firstOrNull { it.type == "configuration" }?.let { configuration ->
                appendLine("Flow-control algorithm: ${configuration.fields["flow_control_algorithm"]
                    ?: configuration.fields["machine_flow_controller"] ?: "not recorded"}")
                configuration.fields["controller_feedback_source"]?.takeIf(String::isNotEmpty)?.let {
                    appendLine("Controller feedback source: $it")
                }
                configuration.fields["controller_update_interval_ms"]?.takeIf(String::isNotEmpty)?.let {
                    appendLine("Controller update interval: $it ms")
                }
                configuration.fields["yield_stop_enabled"]?.let {
                    appendLine("Profile yield stop: ${if (it == "true") "enabled" else "disabled"}")
                }
                configuration.fields["profile_volume_stop_ml"]?.let {
                    appendLine("Profile pumped-volume stop: ${it.ifEmpty { "none" }}${if (it.isNotEmpty()) " mL" else ""}")
                }
                configuration.fields["profile_measured_pressure_stop_bar"]?.let {
                    appendLine("Profile measured-pressure stop: ${it.ifEmpty { "none" }}${if (it.isNotEmpty()) " bar" else ""}")
                }
                configuration.fields["test_run_notes"]?.takeIf(String::isNotEmpty)?.let {
                    appendLine("Shot and setup notes: $it")
                }
                configuration.fields.filterKeys {
                    it.startsWith("incremental_") || it.startsWith("resistance_") ||
                        it.startsWith("stable_flow_") || it.startsWith("trim_gain_") ||
                        it.startsWith("prediction_") || it.startsWith("overspeed_") ||
                        it.startsWith("recovery_") || it.startsWith("normal_pressure_") ||
                        it.startsWith("max_pressure_rise_")
                }.forEach { (key, value) -> appendLine("$key: $value") }
            }
            if (state.mode == LiveTestMode.CommandEncodingProbe) {
                appendLine("Probe path: ${modeProbeConfig?.fields?.get("test_path") ?: "legacy encoding matrix"}")
                appendLine("Target writes requested/completed: ${probeTargets.size}/${completedProbeTargets.size}")
                appendLine("Live mode-register changes completed: ${probeModeChanges.size}")
                appendLine("Raw Modbus requests captured: $modbusRequests")
                appendLine("Validated Modbus responses captured: $validatedModbusResponses")
                appendLine("Scale packets captured: ${state.captureEvents.count { it.type == "scale_packet" }}")
                appendLine("Decoded scale packets: ${state.captureEvents.count { it.type == "scale_packet" && it.fields["decoded"] == "true" }}")
                if (modeProbeConfig != null) {
                    appendLine("Expected stages: ${modeProbeConfig.fields["expected_stages"] ?: modeProbeConfig.fields["stages"].orEmpty()}")
                    appendLine("Per-stage sensor summaries:")
                    modeProbeStages.forEach { event ->
                        appendLine(
                            "  ${event.fields["stage_id"]} ${event.fields["control"]} target=${event.fields["target"]} ${event.fields["unit"]}; " +
                                "samples=${event.fields["sensor_samples"]}, pressure=${event.fields["pressure_min_bar"]}..${event.fields["pressure_max_bar"]} bar " +
                                "(end ${event.fields["pressure_end_bar"]}), pump flow=${event.fields["machine_flow_min_ml_s"]}..${event.fields["machine_flow_max_ml_s"]} mL/s " +
                                "(end ${event.fields["machine_flow_end_ml_s"]}), volume Δ=${event.fields["machine_volume_delta_ml"]} mL, " +
                                "scale Δ=${event.fields["scale_weight_delta_g"]} g",
                        )
                    }
                    if (modeProbeConfig.fields["test_path"] == LiveModeProbePath.NativeStagePriority.id) {
                        appendLine("Native mode priority is preloaded per stage; the expected stage window is time-derived because firmware stage-index readback is unavailable.")
                    }
                    appendLine("A Modbus write acknowledgement confirms the frame exchange, not that the active machine regulator followed the target.")
                } else {
                    appendLine("Pressure/flow readings are sensor telemetry; they do not by themselves validate the device's internal target register.")
                }
            }
            appendLine("Command attempts: ${commands.size}")
            appendLine("Acknowledged commands: ${acknowledgements.size}")
            appendLine("Maximum command acknowledgement latency: ${acknowledgements.maxOrNull()?.let { "$it ms" } ?: "not measured"}")
            appendLine("Scale packets captured: ${state.captureEvents.count { it.type == "scale_packet" }}")
            if (state.captureEvents.any { it.type.startsWith("bookoo_") }) {
                appendLine("BOOKOO smoothing setup commands: ${state.captureEvents.count { it.type == "bookoo_flow_smoothing_command" }}")
                appendLine("BOOKOO tare commands: ${state.captureEvents.count { it.type == "bookoo_tare_command" }}")
                appendLine("BOOKOO timer start commands: ${state.captureEvents.count { it.type == "bookoo_timer_start_command" }}")
                appendLine("Native-flow readiness confirmations: ${state.captureEvents.count { it.type == "bookoo_native_flow_ready" }}")
                appendLine("BOOKOO smoothing restore result: ${state.captureEvents.lastOrNull { it.type.startsWith("bookoo_flow_smoothing_restore") }?.type ?: "not needed"}")
            }
            appendLine("Machine diagnostic frames captured: ${state.captureEvents.count { it.type.startsWith("machine_frame_") }}")
            appendLine("Maximum machine sample age: ${state.samples.mapNotNull { it.machineSampleAgeMillis }.maxOrNull()?.let { "$it ms" } ?: "unavailable"}")
            appendLine("Maximum scale sample age: ${state.samples.mapNotNull { it.scaleSampleAgeMillis }.maxOrNull()?.let { "$it ms" } ?: "unavailable"}")
            appendLine("Fallback status: ${state.fallbackStatus ?: "none"}")
            appendLine("Commands after run end: $postStopCommands")
            state.captureEvents.lastOrNull { it.type == "run_ended" }?.fields?.get("reason")?.let {
                appendLine("Stop reason: $it")
            }
            appendMachineFlowEvaluation(state.samples, state.captureEvents)
            appendControllerFlowEvaluation(state.samples, state.captureEvents)
            appendLine("LITA machine flow is inlet telemetry. The controller input is recorded separately as control_flow_value with its unit and source.")
            appendLine("Hydraulic response validated: no, requires an attended physical capture")
            appendLine("Controller settings are marked unvalidated for physical control.")
        }
    }

    private fun StringBuilder.appendMachineFlowEvaluation(
        samples: List<LiveTestSample>,
        captureEvents: List<LiveTestCaptureEvent>,
    ) {
        val targetSamples = samples.filter {
            it.requestedControlUnit == RecipeUnit.MillilitresPerSecond.name &&
                it.requestedControlValue != null && it.machineFlowMlPerSecond != null
        }
        if (targetSamples.isEmpty()) return
        appendLine("Machine-flow tracking by phase:")
        targetSamples.groupBy { it.phaseId ?: "unknown" }.forEach { (phaseId, phaseSamples) ->
            val errors = phaseSamples.mapNotNull { sample ->
                val target = sample.requestedControlValue ?: return@mapNotNull null
                val flow = sample.machineFlowMlPerSecond ?: return@mapNotNull null
                target - flow
            }
            if (errors.isEmpty()) return@forEach
            val mae = errors.map { kotlin.math.abs(it) }.average()
            val rmse = kotlin.math.sqrt(errors.map { it.toDouble() * it }.average())
            val target = phaseSamples.mapNotNull { it.requestedControlValue }.average()
            val overshoot = phaseSamples.maxOfOrNull { sample ->
                ((sample.machineFlowMlPerSecond ?: 0f) - (sample.requestedControlValue ?: 0f)).coerceAtLeast(0f)
            } ?: 0f
            val firstInBand = phaseSamples.firstOrNull { sample ->
                val flow = sample.machineFlowMlPerSecond ?: return@firstOrNull false
                val requested = sample.requestedControlValue ?: return@firstOrNull false
                kotlin.math.abs(requested - flow) <= 0.2f
            }?.elapsedMillis
            val phaseStart = captureEvents.firstOrNull {
                it.type == "phase_entered" && it.fields["phase_id"] == phaseId
            }?.elapsedMillis ?: 0L
            val firstInBandAfterStart = firstInBand?.minus(phaseStart)?.coerceAtLeast(0L)
            val pressures = phaseSamples.mapNotNull { it.commandedPressureBar ?: it.targetPressureBar }
            val reversals = pressureReversalCount(pressures)
            val volumeDifferences = volumeFlowDifferences(phaseSamples)
            val volumeMae = volumeDifferences.takeIf { it.isNotEmpty() }?.map { it.toDouble() }?.average()
            val measuredPressures = phaseSamples.mapNotNull { it.pressureBar }
            val volumes = phaseSamples.mapNotNull { it.pumpedVolumeMl }
            val derivedCupFlow = phaseSamples.mapNotNull { it.derivedCupFlowGramsPerSecond }.takeIf { it.isNotEmpty() }?.average()
            val reportedCupFlow = phaseSamples.mapNotNull { it.reportedCupFlowGramsPerSecond }.takeIf { it.isNotEmpty() }?.average()
            appendLine(
                "  $phaseId: target=${format(target)} mL/s, n=${errors.size}, flow MAE=${format(mae)} mL/s, " +
                    "RMSE=${format(rmse)} mL/s, peak overshoot=${format(overshoot.toDouble())} mL/s, " +
                    "first within ±0.2=${firstInBandAfterStart?.let { "$it ms after phase start" } ?: "not reached"}, " +
                    "pressure reversals=$reversals, pressure=${measuredPressures.minOrNull()?.let(::formatFloat) ?: "unavailable"}..${measuredPressures.maxOrNull()?.let(::formatFloat) ?: "unavailable"} bar, " +
                    "pumped volume Δ=${if (volumes.size > 1) formatFloat(volumes.last() - volumes.first()) else "unavailable"} mL, " +
                    "reported-vs-volume flow MAE=${volumeMae?.let(::format) ?: "unavailable"} mL/s, " +
                    "BOOKOO derived/reported mean=${derivedCupFlow?.let(::format) ?: "unavailable"}/${reportedCupFlow?.let(::format) ?: "unavailable"} g/s",
            )
        }
    }

    private fun StringBuilder.appendControllerFlowEvaluation(
        samples: List<LiveTestSample>,
        captureEvents: List<LiveTestCaptureEvent>,
    ) {
        val targetSamples = samples.filter {
            it.requestedControlValue != null && it.controlFlowValue != null &&
                it.controlFlowUnit == it.requestedControlUnit
        }
        if (targetSamples.isEmpty()) return
        appendLine("Controller-flow tracking by phase:")
        targetSamples.groupBy { it.phaseId ?: "unknown" }.forEach { (phaseId, phaseSamples) ->
            val errors = phaseSamples.mapNotNull { sample ->
                val target = sample.requestedControlValue ?: return@mapNotNull null
                val flow = sample.controlFlowValue ?: return@mapNotNull null
                target - flow
            }
            if (errors.isEmpty()) return@forEach
            val mae = errors.map { kotlin.math.abs(it) }.average()
            val rmse = kotlin.math.sqrt(errors.map { it.toDouble() * it }.average())
            val target = phaseSamples.mapNotNull { it.requestedControlValue }.average()
            val overshoot = phaseSamples.maxOfOrNull { sample ->
                ((sample.controlFlowValue ?: 0f) - (sample.requestedControlValue ?: 0f)).coerceAtLeast(0f)
            } ?: 0f
            val firstInBand = phaseSamples.firstOrNull { sample ->
                val flow = sample.controlFlowValue ?: return@firstOrNull false
                val requested = sample.requestedControlValue ?: return@firstOrNull false
                kotlin.math.abs(requested - flow) <= 0.2f
            }?.elapsedMillis
            val phaseStart = captureEvents.firstOrNull {
                it.type == "phase_entered" && it.fields["phase_id"] == phaseId
            }?.elapsedMillis ?: 0L
            val unit = when (phaseSamples.firstOrNull()?.controlFlowUnit) {
                RecipeUnit.GramsPerSecond.name -> "g/s"
                RecipeUnit.MillilitresPerSecond.name -> "mL/s"
                else -> phaseSamples.firstOrNull()?.controlFlowUnit ?: "flow units/s"
            }
            val source = phaseSamples.mapNotNull { it.controlFlowSource }.distinct().joinToString("/").ifEmpty { "unknown" }
            val firstInBandAfterStart = firstInBand?.minus(phaseStart)?.coerceAtLeast(0L)
            appendLine(
                "  $phaseId: target=${format(target)} $unit, source=$source, n=${errors.size}, " +
                    "flow MAE=${format(mae)} $unit, RMSE=${format(rmse)} $unit, " +
                    "peak overshoot=${format(overshoot.toDouble())} $unit, " +
                    "first within ±0.2=${firstInBandAfterStart?.let { "$it ms after phase start" } ?: "not reached"}",
            )
        }
    }

    private fun pressureReversalCount(pressures: List<Float>): Int {
        var previousDirection = 0
        var reversals = 0
        pressures.zipWithNext().forEach { (before, after) ->
            val direction = when {
                after > before -> 1
                after < before -> -1
                else -> 0
            }
            if (direction != 0 && previousDirection != 0 && direction != previousDirection) reversals++
            if (direction != 0) previousDirection = direction
        }
        return reversals
    }

    private fun volumeFlowDifferences(samples: List<LiveTestSample>): List<Float> {
        val ordered = samples.sortedBy { it.elapsedMillis }
        val differences = mutableListOf<Float>()
        var baseIndex = 0
        ordered.forEachIndexed { index, current ->
            while (baseIndex + 1 < index && current.elapsedMillis - ordered[baseIndex + 1].elapsedMillis >= 800L) {
                baseIndex++
            }
            if (baseIndex >= index) return@forEachIndexed
            val base = ordered[baseIndex]
            val elapsed = current.elapsedMillis - base.elapsedMillis
            val startVolume = base.pumpedVolumeMl ?: return@forEachIndexed
            val endVolume = current.pumpedVolumeMl ?: return@forEachIndexed
            val reported = current.machineFlowMlPerSecond ?: return@forEachIndexed
            if (elapsed !in 800L..1_250L || endVolume < startVolume) return@forEachIndexed
            val volumeRate = (endVolume - startVolume) * 1_000f / elapsed.toFloat()
            differences += kotlin.math.abs(reported - volumeRate)
        }
        return differences
    }

    private fun format(value: Double): String = (kotlin.math.round(value * 1_000.0) / 1_000.0).toString()

    private fun formatFloat(value: Float): String = format(value.toDouble())

    private fun String.jsonString(): String = buildString {
        append('"')
        this@jsonString.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) {
                    append("\\u")
                    val digits = "0123456789abcdef"
                    for (shift in 12 downTo 0 step 4) append(digits[(char.code shr shift) and 0x0f])
                } else append(char)
            }
        }
        append('"')
    }

    private fun csvValue(value: String?): String {
        val clean = value.orEmpty()
        return "\"${clean.replace("\"", "\"\"")}\""
    }
}
