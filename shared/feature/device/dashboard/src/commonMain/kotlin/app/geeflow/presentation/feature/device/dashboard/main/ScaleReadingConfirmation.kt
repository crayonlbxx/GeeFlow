package app.geeflow.presentation.feature.device.dashboard.main

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import geeflow.shared.feature.device.dashboard.generated.resources.Res
import geeflow.shared.feature.device.dashboard.generated.resources.dashboard_adaptive_scale_disconnected
import geeflow.shared.feature.device.dashboard.generated.resources.dashboard_adaptive_scale_proceed
import geeflow.shared.feature.device.dashboard.generated.resources.dashboard_adaptive_scale_cancel
import geeflow.shared.feature.device.dashboard.generated.resources.dashboard_adaptive_scale_without_weight
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.compose.resources.stringResource

internal class ScaleReadingConfirmation {
    data class Request(val pumpOnly: Boolean, val result: CompletableDeferred<Boolean> = CompletableDeferred())

    var pending by mutableStateOf<Request?>(null)
        private set

    suspend fun confirm(pumpOnly: Boolean = false): Boolean {
        if (pending != null) return false
        val request = Request(pumpOnly)
        pending = request
        return try { request.result.await() } finally { if (pending === request) pending = null }
    }

    fun answer(value: Boolean) { pending?.result?.complete(value) }
}

@Composable
internal fun rememberScaleReadingConfirmation(): ScaleReadingConfirmation {
    val confirmation = remember { ScaleReadingConfirmation() }
    DisposableEffect(confirmation) { onDispose { confirmation.answer(false) } }
    confirmation.pending?.let { request ->
        AlertDialog(
            onDismissRequest = { confirmation.answer(false) },
            title = { Text(if (request.pumpOnly) stringResource(Res.string.dashboard_adaptive_scale_disconnected) else "No scale reading") },
            text = {
                Text(if (request.pumpOnly) stringResource(Res.string.dashboard_adaptive_scale_without_weight)
                    else "The coffee scale has no current reading. Start the shot anyway?")
            },
            confirmButton = {
                TextButton(onClick = { confirmation.answer(true) }) {
                    Text(if (request.pumpOnly) stringResource(Res.string.dashboard_adaptive_scale_proceed) else "Proceed")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmation.answer(false) }) {
                    Text(if (request.pumpOnly) stringResource(Res.string.dashboard_adaptive_scale_cancel) else "Cancel")
                }
            },
        )
    }
    return confirmation
}
