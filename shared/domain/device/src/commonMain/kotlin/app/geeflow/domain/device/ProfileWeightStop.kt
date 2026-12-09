package app.geeflow.domain.device

import app.geeflow.data.device.BookooScaleReading

enum class WeightStopSource { MachineScale, Bookoo }

/** Supplies readings for the active shot's dashboard target or profile-owned weight finish. */
data class ProfileWeightStop(
    val targetGrams: Float,
    val source: WeightStopSource,
    val bookooConnected: () -> Boolean,
    val bookooReading: () -> BookooScaleReading?,
)
