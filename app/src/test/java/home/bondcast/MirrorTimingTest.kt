package home.bondcast

import org.junit.Assert.*
import org.junit.Test

class MirrorTimingTest {
    @Test fun separatesArrivalDelayFromDecoderBacklogAndClearsOnDisconnect() {
        val timing = MirrorTiming()
        val ms = 1_000_000L
        timing.input(2_000 * ms, 500 * ms, 2_050 * ms)
        timing.output(2_080 * ms, 500 * ms)
        timing.input(2_033 * ms, 2_100 * ms, 2_080 * ms)
        timing.output(2_090 * ms, 2_100 * ms)
        assertTrue(timing.summary().contains("gapMs=33 queueMs=50 inputLateMs=1500 outputLateMs=1580"))
        assertFalse(timing.due(4_999 * ms))
        assertTrue(timing.due(5_000 * ms))
        timing.reset(5_000 * ms)
        assertEquals(1580L, timing.peakLateMs)
        timing.output(5_100 * ms, 5_200 * ms)
        timing.reset(8_000 * ms)
        assertEquals(0L, timing.peakLateMs)
        timing.reset()
        assertNull(timing.peakLateMs)
    }

    @Test fun silenceDoesNotReportPerfectSync() {
        val timing = MirrorTiming()
        timing.input(1, null, 2)
        timing.output(3, null)
        timing.reset(4)
        assertNull(timing.peakLateMs)
    }
}
