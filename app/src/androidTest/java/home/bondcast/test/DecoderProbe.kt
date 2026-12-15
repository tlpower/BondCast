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
        val small = legacy && !fullHd && mode != "high"
        val width = if (small) 1280 else 1920
        val height = if (small) 720 else 1080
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
            { w,h -> if (w != width || h != height) failure.set("Unexpected size $w x $h") })
        val extractor = MediaExtractor()
        var native = 0L
        var socket: java.net.Socket? = null
        val result = runCatching {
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
            val wire = if (mode == "wire" || fullHd || tv != null) {
                System.loadLibrary("bondcast")
                val port = IntArray(1)
                native = openStream(mirror, port)
                check(port[0] > 0)
                tv?.connecting()
                socket = java.net.Socket("127.0.0.1",port[0])
                MirrorWire(socket.getOutputStream()).apply { config(csd("csd-0"),csd("csd-1"),width,height) }
            } else {
                if (mode != "noStart") {
                    mirror.packet(3,null,0)
                    mirror.packet(2,null,(width.toLong() shl 16) or height.toLong())
                }
                null
            }
            val buffer = ByteBuffer.allocate(262144)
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
                fun expectFrames(count: Int) {
                    val field = Mirror::class.java.getDeclaredField("outputFrames").apply { isAccessible = true }
                    repeat(120) {
                        if (field.getInt(mirror) == count) return
                        Thread.sleep(50)
                    }
                    error("Expected $count AVC outputs, got ${field.getInt(mirror)}")
                }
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
