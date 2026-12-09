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
import kotlinx.coroutines.CompletableDeferred

internal class ScaleReadingConfirmation {
    var pending by mutableStateOf<CompletableDeferred<Boolean>?>(null)

    suspend fun confirm(): Boolean {
        if (pending != null) return false
        val result = CompletableDeferred<Boolean>()
        pending = result
        return try { result.await() } finally { if (pending === result) pending = null }
    }

    fun answer(value: Boolean) { pending?.complete(value) }
}

@Composable
internal fun rememberScaleReadingConfirmation(): ScaleReadingConfirmation {
    val confirmation = remember { ScaleReadingConfirmation() }
    DisposableEffect(confirmation) { onDispose { confirmation.answer(false) } }
    if (confirmation.pending != null) {
        AlertDialog(
            onDismissRequest = { confirmation.answer(false) },
            title = { Text("No scale reading") },
            text = { Text("The coffee scale has no current reading. Start the shot anyway?") },
            confirmButton = { TextButton(onClick = { confirmation.answer(true) }) { Text("Proceed") } },
            dismissButton = { TextButton(onClick = { confirmation.answer(false) }) { Text("Cancel") } },
        )
    }
    return confirmation
}
