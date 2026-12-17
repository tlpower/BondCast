package home.bondcast.test

import android.app.Activity
import android.app.Instrumentation
import android.graphics.SurfaceTexture
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Surface
import home.bondcast.BuildConfig
import home.bondcast.Mirror
import home.bondcast.MirrorMode
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Synthetic sample playback tests the decoder boundary without pairing a real phone. */
class DecoderProbe : Instrumentation() {
    private external fun openStream(target: Mirror, port: IntArray): Long
    private external fun closeStream(handle: Long)
    private var mode = "direct"
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("mode") ?: mode
        start()
    }
    override fun onStart() {
        val legacy = BuildConfig.FLAVOR == "legacy"
        if (mode == "tv" && (legacy || Build.VERSION.SDK_INT < 24)) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("decoder", "TV pixel test requires the standard APK and API 24") })
            return
        }
        val fullHd = legacy && mode == "fullHd"
        val testFps = when (mode) {
            "fps" -> 60
            "fps120" -> 120
            else -> 0
        }
        val small = legacy && !fullHd && mode != "high"
        val height = when {
            small -> 720
            !legacy && mode == "qhd" -> 1440
            !legacy && mode == "uhd" -> 2160
            else -> 1080
        }
        val width = height * 16 / 9
        val texture = if (Build.VERSION.SDK_INT >= 26) SurfaceTexture(false) else SurfaceTexture(0)
        val surface = Surface(texture)
        val frame = CountDownLatch(1)
        val failure = AtomicReference<String>()
        texture.setOnFrameAvailableListener { frame.countDown() }
        val started = CountDownLatch(1)
        val tv = if (mode == "tv") TvScreen(this) else null
        val mirror = tv?.receiver() ?: Mirror(surface, { running, error ->
            if (running) started.countDown()
            if (error != null) failure.set(error)
        },
            { w,h -> if (w != width || h != height) failure.set("Unexpected size $w x $h") },
            initialMode = MirrorMode(height, if (testFps > 0) testFps else 30))
        val extractor = MediaExtractor()
        var native = 0L
        var socket: java.net.Socket? = null
        fun connect(): MirrorWire {
            System.loadLibrary("bondcast")
            val port = IntArray(1)
            native = openStream(mirror, port)
            check(port[0] > 0)
            tv?.connecting()
            val connection = java.net.Socket("127.0.0.1", port[0])
            socket = connection
            return MirrorWire(connection.getOutputStream())
        }
        fun expectFrames(count: Int) {
            val field = Mirror::class.java.getDeclaredField("outputFrames").apply { isAccessible = true }
            repeat(120) {
                if (field.getInt(mirror) == count) return
                Thread.sleep(50)
            }
            error("Expected $count video outputs, got ${field.getInt(mirror)}")
        }
        val result = runCatching {
            if (height > 1080) {
                val bytes = context.assets.open("$height.hevc").use { it.readBytes() }
                connect().hevc(bytes, width, height)
                expectFrames(6)
                check(frame.await(3, TimeUnit.SECONDS)) { "No HEVC frame" }
                check(failure.get() == null) { failure.get() }
                return@runCatching
            }
            val sample = when {
                small -> "legacy.mp4"
                fullHd -> "legacy1080.mp4"
                else -> "probe.mp4"
            }
            context.assets.openFd(sample).use {
                extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            val video = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val fmt = extractor.getTrackFormat(video)
            fun csd(key: String): ByteArray = fmt.getByteBuffer(key)!!.duplicate().let { ByteArray(it.remaining()).apply { it.get(this) } }
            val prefix = csd("csd-0") + csd("csd-1")
            for (i in 0 until extractor.trackCount) extractor.selectTrack(i)
            val wire = if (mode == "wire" || testFps > 0 || fullHd || tv != null) {
                connect().apply { config(csd("csd-0"), csd("csd-1"), width, height) }
            } else {
                if (mode != "noStart") {
                    mirror.packet(3,null,0)
                    mirror.packet(2,null,(width.toLong() shl 16) or height.toLong())
                }
                null
            }
            val buffer = ByteBuffer.allocate(262144)
            if (testFps > 0) {
                val frames = mutableListOf<ByteArray>()
                do {
                    if (extractor.sampleTrackIndex != video) continue
                    buffer.clear()
                    val len = extractor.readSampleData(buffer, 0)
                    frames.add(ByteArray(len).apply { buffer.get(this) })
                } while (extractor.advance())
                val start = System.nanoTime()
                repeat(2 * testFps) { i ->
                    val pts = i * 1_000_000L / testFps
                    val delay = (pts * 1000 + start - System.nanoTime()) / 1_000_000
                    if (delay > 0) Thread.sleep(delay)
                    checkNotNull(wire).video(frames[i % frames.size].copyOf(), pts)
                }
                val fps = mirror.inputFps()
                val decoded = mirror.decodedFps()
                val margin = testFps / 12
                val range = (testFps - margin)..(testFps + margin)
                android.util.Log.i("BondCast", "Target $testFps fps, input $fps, decoded $decoded")
                check(fps != null && fps in range) { "Measured $fps input fps" }
                check(decoded != null && decoded in range) { "Measured $decoded decoded fps" }
                expectFrames(2 * testFps)
                check(frame.await(3, TimeUnit.SECONDS)) { "No video frame" }
                check(failure.get() == null) { failure.get() }
                return@runCatching
            }
            val start = System.nanoTime()
            do {
                buffer.clear()
                val len = extractor.readSampleData(buffer,0)
                if (len < 0) break
                val pts = extractor.sampleTime
                val delay = pts / 1000 - (System.nanoTime()-start)/1000000
                if (delay > 0) Thread.sleep(delay)
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                val bytes = ByteArray(len).apply { buffer.get(this) }
                if (extractor.sampleTrackIndex == video) {
                    if (wire != null) wire.video(bytes,pts)
                    else mirror.packet(1, if (key) prefix + bytes else bytes,pts)
                } else if (wire == null) mirror.packet(4,bytes,pts)
            } while (extractor.advance())
            if (tv != null) {
                expectFrames(30)
                tv.verifyPicture()
                // A single connection, no pacing on either burst. Each section
                // has just one IDR, so dropping predicted frames is observable.
                burst(checkNotNull(wire), "portrait.mp4", 1_000_000)
                expectFrames(111)
                tv.verifyPortrait()
                burst(wire, "probe.mp4", 3_700_000)
                expectFrames(141)
                tv.verifyPicture()
            } else {
                check(started.await(1,TimeUnit.SECONDS)) { "Session not started" }
                check(frame.await(3,TimeUnit.SECONDS)) { "No video frame" }
                check(failure.get() == null) { failure.get() }
            }
        }
        if (native != 0L) closeStream(native)
        socket?.close()
        if (tv != null) tv.verifyIdle() else {
            mirror.packet(0,null,0)
            mirror.close()
        }
        extractor.release()
        surface.release()
        texture.release()
        finish(if(result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("decoder",result.exceptionOrNull()?.stackTraceToString() ?: "$mode ${height}p OK") })
    }

    private fun burst(wire: MirrorWire, asset: String, base: Long) {
        val clip = MediaExtractor()
        try {
            context.assets.openFd(asset).use { clip.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            val video = (0 until clip.trackCount).first {
                clip.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            clip.selectTrack(video)
            val fmt = clip.getTrackFormat(video)
            fun csd(key: String) = fmt.getByteBuffer(key)!!.duplicate().let {
                ByteArray(it.remaining()).apply { it.get(this) }
            }
            wire.config(csd("csd-0"), csd("csd-1"), fmt.getInteger("width"), fmt.getInteger("height"))
            val buffer = ByteBuffer.allocate(262144)
            do {
                buffer.clear()
                val len = clip.readSampleData(buffer, 0)
                if (len < 0) break
                wire.video(ByteArray(len).apply { buffer.get(this) }, base + clip.sampleTime)
            } while (clip.advance())
        } finally { clip.release() }
    }
}
