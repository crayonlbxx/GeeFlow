package app.geeflow.data.device

import kotlin.test.Test
import kotlin.test.assertEquals

class BookooScaleCommandsTest {
    @Test fun nativeFlowSetupCommandsUseValidBookooXorChecksums() {
        val commands = listOf(
            BookooScaleCommands.tare,
            BookooScaleCommands.flowSmoothing(true),
            BookooScaleCommands.startTimer,
        )
        commands.forEach { command ->
            val checksum = command.dropLast(1).fold(0) { value, byte -> value xor (byte.toInt() and 0xff) }
            assertEquals(checksum, command.last().toInt() and 0xff)
        }
        assertEquals(0x0D, BookooScaleCommands.startTimer.last().toInt() and 0xff)
    }
}
