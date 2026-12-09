package app.geeflow.presentation.feature.device.dashboard.profiles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryWeightRecoveryTest {
    @Test fun `zero metadata yields to recorded positive weight but genuine zero is retained`() {
        assertEquals(32.8f, recoverHistoryWeight(0f, 32.8f))
        assertEquals(0f, recoverHistoryWeight(0f, null))
        assertEquals(0f, recoverHistoryWeight(0f, 0f))
        assertEquals(33f, recoverHistoryWeight(33f, 32.8f))
        assertNull(recoverHistoryWeight(null, null))
    }
}
