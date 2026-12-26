package home.bondcast

/** Advertised limits. The sender chooses its actual image size and frame rate. */
data class MirrorMode(val height: Int = DEFAULT_HEIGHT, val fps: Int = DEFAULT_FPS) {
    init {
        require(height == 720 || height == 1080 || height == 1440 || height == 2160)
        require(fps == 30 || fps == 60 || fps == 120)
    }
    val width get() = height * 16 / 9
    val highResolution get() = height > 1080
    val highFrameRate get() = fps == 120
    val experimentalResolution get() = height == 2160
    val experimental get() = experimentalResolution || highFrameRate
    val resolution get() = when (height) {
        1440 -> "2K（1440p）"
        2160 -> "4K"
        else -> "${height}p"
    }
    fun nextFps() = copy(fps = when (fps) {
        60 -> 120
        120 -> 30
        else -> 60
    })
    fun nextSize() = copy(height = when (height) {
        1080 -> 1440
        1440 -> 2160
        else -> 1080
    })

    companion object {
        const val DEFAULT_HEIGHT = 1440
        const val DEFAULT_FPS = 60

        // Keep the lighter AVC preset confined to this Android 9 BRAVIA firmware.
        fun defaults(sdk: Int, product: String) =
            if (sdk == 28 && product.equals("BRAVIA_ATV3_4K_CN", ignoreCase = true))
                MirrorMode(1080, 30) else MirrorMode()

        fun standard(height: Int, fps: Int) = MirrorMode(
            if (height == 1080 || height == 1440 || height == 2160) height else DEFAULT_HEIGHT,
            if (fps == 30 || fps == 60 || fps == 120) fps else DEFAULT_FPS
        )
        fun legacy(fullHd: Boolean) = MirrorMode(if (fullHd) 1080 else 720, 30)
    }
}

/** Count frames over the last second, including idle time on a still screen. */
internal class FrameRate {
    private val arrivals = LongArray(240)
    private var next = 0
    private var count = 0
    private var first = 0L

    @Synchronized fun record(now: Long) {
        if (count == 0) first = now
        arrivals[next] = now
        next = (next + 1) % arrivals.size
        if (count < arrivals.size) count++
    }

    @Synchronized fun fps(now: Long): Int? {
        if (count == 0 || now - first < 1_000_000_000L) return null
        return (0 until count).count { now - arrivals[it] < 1_000_000_000L }
    }

    @Synchronized fun reset() {
        count = 0
        next = 0
    }
}
