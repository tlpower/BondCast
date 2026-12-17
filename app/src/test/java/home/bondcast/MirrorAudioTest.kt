package home.bondcast

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class MirrorAudioTest {
    @Test fun partialWriteAndFullTrackPreserveRemainingPcm() {
        val bytes = ByteBuffer.allocate(1928).apply { position(8) }
        val counts = mutableListOf<Int>()
        val accepted = listOf(848, 0, 1072).iterator()
        writePcm(bytes, { true }, { buffer, count ->
            counts.add(count)
            val n = accepted.next()
            buffer.position(buffer.position() + n)
            n
        }) {}
        assertEquals(listOf(1920, 1072, 1072), counts)
        assertFalse(bytes.hasRemaining())
    }

    @Test fun stopCancelsBlockedWriteAndDeviceErrorsAreReported() {
        val bytes = ByteBuffer.allocate(1920)
        var active = true
        writePcm(bytes, { active }, { _, _ -> 0 }) { active = false }
        assertEquals(1920, bytes.remaining())
        assertThrows(IllegalStateException::class.java) {
            writePcm(bytes, { true }, { _, _ -> -6 }) {}
        }
    }
}
