package app.geeflow.presentation.feature.device.dashboard.components

import app.geeflow.data.brew.model.BrewScaleSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookooReadoutTest {
    private fun sample(weight: Float?, flow: Float? = null, decoded: Boolean = true) = BrewScaleSample(
        elapsedMillis = 100, receivedAtEpochMillis = 100, weightGrams = weight,
        smoothedFlowGramsPerSecond = flow, rawPacketHex = "", decoded = decoded,
    )

    @Test fun liveAndHistoricalReadingsUseTheAppropriateScale() {
        val samples = listOf(sample(25f), sample(null), sample(99f, decoded = false))
        assertEquals(26f, bookooReadoutWeight(false, true, 26f, samples, 27f))
        assertNull(bookooReadoutWeight(false, false, 26f, samples, 27f))
        assertEquals(27f, bookooReadoutWeight(true, false, null, samples, 27f))
        assertEquals(25f, bookooReadoutWeight(true, false, null, samples, null))
        assertNull(bookooReadoutWeight(true, false, null, emptyList(), 27f))
    }

    @Test fun flowUsesTheLatestValidScaleEstimate() {
        assertEquals(2.2f, latestBookooFlow(listOf(sample(2f, 2.2f), sample(3f), sample(4f, 9f, false))))
        assertNull(latestBookooFlow(listOf(sample(2f))))
    }
}
