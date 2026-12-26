package home.bondcast

import org.junit.Assert.*
import org.junit.Test

class PlaybackClockTest {
    private val clock = PlaybackClock()
    private val now = 123_000_000_000L
    private val pts = 1_700_000_000_000_000L

    @Test fun alignsVideoToSamplesAheadOfPlaybackHead() {
        assertNull(clock.presentationTime(pts, now))
        clock.update(pts, 4410, now)
        assertEquals(now + 100_000_000, clock.presentationTime(pts, now))
        assertEquals(now + 133_333_000, clock.presentationTime(pts + 33_333, now))
        // The next packet is already available, 10 ms further into the same queue.
        clock.update(pts + 10_000, 4851, now)
        assertEquals(now + 100_000_000, clock.presentationTime(pts, now))
    }

    @Test fun smoothsMixerJitterButFollowsANewSenderTimeline() {
        clock.update(pts, 4410, now)
        clock.update(pts, 4410, now + 16_000_000)
        assertEquals(now + 101_000_000, clock.presentationTime(pts, now))
        clock.update(pts + 5_000_000, 2205, now + 20_000_000)
        assertEquals(now + 70_000_000, clock.presentationTime(pts + 5_000_000, now))
    }

    @Test fun discardsStaleOrInvalidAnchors() {
        clock.update(0, 4410, now)
        clock.update(pts, 4_294_967_295, now)
        assertNull(clock.presentationTime(pts, now))
        clock.update(pts, 4410, now)
        assertNull(clock.presentationTime(pts + 1_000_000, now))
        assertNull(clock.presentationTime(pts + 600_000, now + 600_000_000))
        clock.update(pts, 4410, now)
        clock.reset()
        assertNull(clock.presentationTime(pts, now))
    }

    @Test fun latePictureKeepsTheLiveAudioClockUntilItCatchesUp() {
        clock.update(pts, 4410, now)
        assertEquals(now - 1_500_000_000L, clock.presentationTime(pts - 1_600_000, now))
        assertEquals(now - 250_001_000, clock.presentationTime(pts - 350_001, now))
        assertEquals(now, clock.presentationTime(pts - 100_000, now))
        assertNull(clock.presentationTime(pts - 6_000_000, now))
        assertNull(clock.presentationTime(pts + 150_001, now))
        assertNull(clock.presentationTime(pts - 1_600_000, now + 501_000_000))
    }
}
