package home.bondcast

import kotlin.math.abs

/** Convert sender timestamps to monotonic time using samples still ahead of the playback head. */
internal class PlaybackClock {
    private class Anchor(val offset: Long, val updated: Long)
    @Volatile private var anchor: Anchor? = null

    fun reset() { anchor = null }

    fun update(ptsUs: Long, framesAhead: Long, now: Long) {
        if (ptsUs <= 0 || framesAhead !in -1024L..44100L) return
        val offset = now + framesAhead * 1_000_000_000L / 44100 - ptsUs * 1000
        val previous = anchor
        // The playback head advances in mixer-sized steps. Smooth that jitter,
        // but acquire a new anchor immediately on a timestamp discontinuity.
        val filtered = if (previous != null && now - previous.updated < 500_000_000 &&
            abs(offset - previous.offset) < 80_000_000) {
            previous.offset + (offset - previous.offset) / 16
        } else offset
        anchor = Anchor(filtered, now)
    }

    fun presentationTime(ptsUs: Long, now: Long): Long? {
        val current = anchor ?: return null
        if (now - current.updated > 500_000_000) return null
        val target = current.offset + ptsUs * 1000
        // A fresh playback head can still be seconds ahead of a stalled TCP stream.
        // Keep that lateness measurable. Never schedule a far-future timestamp or
        // mistake a completely different sender timeline for a recoverable backlog.
        return target.takeIf { it - now in -5_000_000_000L..250_000_000L }
    }
}
