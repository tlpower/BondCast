package home.bondcast

/** Window maxima on the video handler. All timestamps are monotonic nanoseconds. */
internal class MirrorTiming {
    private var start = 0L
    private var previous = 0L
    private var gap = 0L
    private var queue = 0L
    private var inputLate: Long? = null
    private var outputLate: Long? = null
    @Volatile var peakLateMs: Long? = null
        private set
    var skipped = 0

    fun input(arrival: Long, target: Long?, dequeued: Long) {
        if (start == 0L) start = arrival
        if (previous != 0L) gap = maxOf(gap, arrival - previous)
        previous = arrival
        queue = maxOf(queue, dequeued - arrival)
        if (target != null) inputLate = maxOf(inputLate ?: 0, arrival - target)
    }

    fun output(now: Long, target: Long?) {
        if (target != null) outputLate = maxOf(outputLate ?: 0, now - target)
    }

    fun due(now: Long) = now - start >= 3_000_000_000L

    fun summary() = "gapMs=${gap / 1_000_000} queueMs=${queue / 1_000_000} " +
        "inputLateMs=${inputLate?.div(1_000_000)} outputLateMs=${outputLate?.div(1_000_000)} skipped=$skipped"

    fun reset(now: Long = 0L) {
        peakLateMs = if (now == 0L) null else outputLate?.div(1_000_000)
        start = now
        if (now == 0L) previous = 0
        gap = 0
        queue = 0
        inputLate = null
        outputLate = null
        skipped = 0
    }
}
