package home.bondcast

import android.media.*
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal interface MirrorSession : AutoCloseable {
    fun inputFps(): Int? = null
    fun decodedFps(): Int? = null
    fun peakLateMs(): Long? = null
    fun open(id: ByteArray, alternate: Boolean, mode: MirrorMode, ready: (Boolean) -> Unit)
}

internal class MirrorEvents(
    val state: (Boolean, String?) -> Unit,
    val resize: (Int, Int) -> Unit,
    val progress: (String?) -> Unit,
    val contact: (Int) -> Unit
) {
    fun local(surface: Surface) = Mirror(surface, state, resize, progress, contact)
}

/** The video handler owns session state. Audio packets bypass its codec waits. */
class Mirror(private val surface: Surface, private val state: (Boolean, String?) -> Unit,
             private val resize: (Int, Int) -> Unit,
             private val progress: (String?) -> Unit = {},
             private val contact: (Int) -> Unit = {},
             initialMode: MirrorMode = MirrorMode()) : MirrorSession {
    private var mode = initialMode
    private val inputRate = FrameRate()
    private val outputRate = FrameRate()
    override fun inputFps() = inputRate.fps(System.nanoTime())
    override fun decodedFps() = outputRate.fps(System.nanoTime())
    override fun peakLateMs() = timing.peakLateMs
    private val legacy = BuildConfig.FLAVOR == "legacy"
    private external fun start(id: ByteArray, alternate: Boolean, height: Int, fps: Int): Long
    private external fun stop(handle: Long)
    private var handle = 0L
    private val thread = HandlerThread("MirrorDecoder").apply { start() }
    private val handler = Handler(thread.looper)
    // Only the TCP video reader waits for video space. UDP audio and control
    // callbacks must neither consume that space nor block on codec startup.
    private val videoSpace = Semaphore(12)
    private var announcedWidth = 0
    private var announcedHeight = 0
    private var inputFrames = 0
    @Volatile private var outputFrames = 0
    @Volatile private var closed = false
    private var active = false
    private var stream = VideoStream(false, mode)
    private var shown = false
    private var failed = false
    private var phase: String? = null
    private var software = false
    private val timeout = Runnable {
        if (!shown && phase != null) {
            val reason = when (phase) {
                "A0" -> "未完成连接协商"
                "A1" -> "没有收到镜像请求"
                "A2" -> "没有收到视频数据"
                "A3" -> "等待有效的关键帧"
                "A4" -> "解码器尚未输出画面"
                else -> "视频数据无法识别"
            }
            progress("$phase  $reason，请停止镜像后重连")
            if (!active) phase = null
        }
    }
    private var video: MediaCodec? = null
    @Volatile private var audio: MirrorAudio? = null
    private var videoClock = 0L
    private val info = MediaCodec.BufferInfo()
    private val timing = MirrorTiming()

    override fun open(id: ByteArray, alternate: Boolean, mode: MirrorMode, ready: (Boolean) -> Unit) {
        val ok = runCatching {
            System.loadLibrary("bondcast")
            this.mode = mode
            stream = VideoStream(false, mode)
            handle = start(id, alternate, mode.height, mode.fps)
            handle != 0L
        }.onFailure { Log.e("BondCast", "Mirror", it) }.getOrDefault(false)
        ready(ok)
    }

    override fun close() {
        closed = true
        audio?.close()
        handler.post { clear(); thread.quitSafely() }
        if (handle != 0L) stop(handle)
    }

    private fun step(next: String, status: String) {
        if (shown || phase == next) return
        phase = next
        Log.i("BondCast", "Mirror $next")
        progress("$next  $status")
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 8000)
    }

    private fun begin() {
        if (active) return
        active = true
        if (!legacy) startAudio()
        state(true, null)
        step("A2", "镜像已连接，正在接收画面")
        handler.post(pump)
    }

    private fun startAudio() {
        audio = MirrorAudio { source, error ->
            handler.post {
                if (!closed && audio === source) {
                    Log.w("BondCast", "Mirror audio unavailable", error)
                    state(true, "当前电视无法解码镜像音频，继续显示画面")
                }
            }
        }
    }

    // Called on native control and RTP threads. A valid picture can start a
    // session independently of the listener notification on another thread.
    @Suppress("unused")
    fun packet(type: Int, data: ByteArray?, pts: Long) {
        if (closed) return
        if (type == 4 || type == 8) {
            if (data != null) audio?.offer(type, data, pts)
            return
        }
        // Bound the TCP backlog by both packet count and payload size.
        val units = if (type == 1 || type == 10) {
            val unitSize = if (type == 10) 1048576 else 524288
            1 + ((data?.size ?: 0) - 1).coerceAtLeast(0) / unitSize
        } else 0
        val arrival = if (units > 0) System.nanoTime() else 0L
        val dueAtInput = if (units > 0) audio?.presentationTime(pts, arrival) else null
        if (units > 0) {
            while (!videoSpace.tryAcquire(units, 25, TimeUnit.MILLISECONDS)) if (closed) return
        }
        val queued = handler.post {
            if (units > 0) videoSpace.release(units)
            if (closed) return@post
            when (type) {
                0 -> {
                    if (active || phase != null) {
                        clear()
                        state(false, null)
                        progress(null)
                    }
                    failed = false
                }
                9 -> if (!shown) contact(pts.toInt())
                6 -> if (!active) step("A0", "正在与设备建立连接")
                5 -> if (!active) {
                    failed = false
                    step("A1", "收到设备连接，正在协商镜像")
                }
                3 -> { failed = false; begin() }
                2 -> if (!failed) {
                    begin()
                    announcedWidth = (pts ushr 16).toInt() and 65535
                    announcedHeight = pts.toInt() and 65535
                    step("A3", "已收到视频参数，正在等待关键帧")
                }
                1, 10 -> if (!failed) {
                    begin()
                    timing.input(arrival, dueAtInput, System.nanoTime())
                    val hevc = type == 10
                    if (hevc != stream.hevc) {
                        resetVideo()
                        stream = VideoStream(hevc, mode)
                        software = false
                    }
                    if (data == null || data.size < 5 || data[0].toInt() != 0) {
                        // Invalid access unit: freeze the last good frame until an IDR.
                        resetVideo()
                        step("A5", "视频数据无法识别")
                        return@post
                    }
                    val offset = stream.inspect(data)
                    if (stream.changed) resetVideo()
                    if (offset >= 0 && stream.configured && (video != null || stream.key)) {
                        inputRate.record(arrival)
                        step("A4", "正在解码第一帧")
                        decode(data, pts, offset)
                    } else if (video == null) step("A3", "正在等待完整的视频参数和关键帧")
                }
            }
        }
        if (!queued && units > 0) videoSpace.release(units)
    }

    private fun releaseDecoder(codec: MediaCodec?) {
        try { codec?.release() }
        catch (e: RuntimeException) { Log.w("BondCast", "Decoder release failed", e) }
    }

    private fun resetVideo() {
        val old = video
        video = null
        videoClock = 0
        releaseDecoder(old)
    }

    private val pump = object : Runnable {
        override fun run() {
            if (closed || !active) return
            try {
                video?.let { drain(it) }
            } catch (e: Exception) {
                fail(e)
            }
            if (active) handler.postDelayed(this, if (mode.highFrameRate) 4L else 8L)
        }
    }

    private fun clear() {
        active = false
        audio?.close()
        audio = null
        handler.removeCallbacks(pump)
        resetVideo()
        if (inputFrames > 0) Log.i("BondCast", "${stream.label} queued=$inputFrames output=$outputFrames")
        inputFrames = 0
        outputFrames = 0
        announcedWidth = 0
        announcedHeight = 0
        handler.removeCallbacks(timeout)
        phase = null
        shown = false
        software = false
        stream = VideoStream(false, mode)
        inputRate.reset()
        outputRate.reset()
        timing.reset()
    }

    private fun fail(e: Exception) {
        Log.w("BondCast", "Mirror decoder", e)
        failed = true
        state(false, null)
        progress("A6  镜像解码失败，请按确定键刷新")
        clear()
    }

    private fun decoder(format: MediaFormat, tryLowLatency: Boolean = true): MediaCodec {
        val codec = if (software) {
            val fallback = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                !it.isEncoder && (it.name.startsWith("OMX.google.") || it.name.startsWith("c2.android.")) &&
                    it.supportedTypes.any { mime -> mime == "video/avc" }
            } ?: error("No software AVC decoder")
            MediaCodec.createByCodecName(fallback.name)
        } else if (stream.hevc || maxOf(stream.width, stream.height) > 1920) {
            // Pick a decoder for the actual SPS dimensions, including a lower
            // resolution chosen by the sender despite a 4K request.
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
                ?: error("No decoder for ${stream.mime} ${stream.width}x${stream.height}")
            MediaCodec.createByCodecName(name)
        } else MediaCodec.createDecoderByType(stream.mime)
        val lowLatency = tryLowLatency && Build.VERSION.SDK_INT >= 30 && runCatching {
            codec.codecInfo.getCapabilitiesForType(stream.mime)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
        }.getOrDefault(false)
        try {
            if (lowLatency) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            codec.configure(format, surface, null, 0)
            codec.start()
            if (lowLatency) Log.i("BondCast", "Mirror low latency enabled")
            return codec
        } catch (e: Exception) {
            releaseDecoder(codec)
            if (lowLatency && Build.VERSION.SDK_INT >= 30) {
                Log.w("BondCast", "Retrying decoder without low latency", e)
                format.removeKey(MediaFormat.KEY_LOW_LATENCY)
                return decoder(format, false)
            }
            throw e
        }
    }

    private fun videoCodec(firstFrameSize: Int): MediaCodec {
        video?.let { return it }
        val format = MediaFormat.createVideoFormat(stream.mime, stream.width, stream.height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(if (legacy) 1048576 else 4194304, firstFrameSize))
            stream.parameters().forEachIndexed { index, nal -> setByteBuffer("csd-$index", ByteBuffer.wrap(nal)) }
        }
        return decoder(format).also {
            video = it
            // Some TV decoders do not send a fresh output-format event on a
            // reused Surface. Always fit the new visible SPS size first.
            resize(stream.width, stream.height)
            Log.i("BondCast","${stream.label} ${stream.width}x${stream.height} display ${announcedWidth}x${announcedHeight} on ${it.name}")
        }
    }

    private fun decode(bytes: ByteArray, pts: Long, offset: Int) {
        try {
            val codec = videoCodec(bytes.size - offset)
            drain(codec)
            val sync = stream.key
            var index = codec.dequeueInputBuffer(3000)
            // A predictive frame may be referenced until the next IDR. Keep
            // draining output to free decoder buffers instead of dropping it.
            val deadline = System.nanoTime() + 1_000_000_000
            while (index < 0) {
                if (closed) return
                drain(codec)
                check(System.nanoTime() < deadline) { "${stream.label} input stalled" }
                index = codec.dequeueInputBuffer(5000)
            }
            val input = codec.getInputBuffer(index)!!
            input.clear()
            val size = bytes.size - offset
            check(size <= input.remaining()) { "Codec input too small" }
            input.put(bytes, offset, size)
            codec.queueInputBuffer(index, 0, size, pts, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            inputFrames++
            drain(codec)
        } catch (e: Exception) {
            if (!software && !stream.hevc && maxOf(stream.width, stream.height) <= 1920 && stream.key && surface.isValid) {
                Log.w("BondCast","Retrying keyframe in software",e)
                resetVideo()
                software = true
                decode(bytes, pts, offset)
            } else fail(e)
        }
    }

    private fun drain(codec: MediaCodec) {
        // At most one late output is held, and only within this non-blocking drain.
        // A newer compressed packet alone doesn't guarantee a displayable image.
        var pending = -1
        var pendingPts = 0L
        while (true) {
            val i = codec.dequeueOutputBuffer(info, 0)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                codec.outputFormat.let { format ->
                    fun dimension(name: String, a: String, b: String) =
                        if (format.containsKey(a) && format.containsKey(b))
                            format.getInteger(b) - format.getInteger(a) + 1 else format.getInteger(name)
                    val w = dimension("width", "crop-left", "crop-right")
                    val h = dimension("height", "crop-top", "crop-bottom")
                    // Ignore stale or macroblock-padded buffer sizes after a turn.
                    if (w == announcedWidth && h == announcedHeight &&
                        (w > h) == (stream.width > stream.height)) resize(w, h)
                }
                continue
            }
            if (i < 0) {
                if (pending >= 0) codec.releaseOutputBuffer(pending, System.nanoTime())
                return
            }
            if (info.size <= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                codec.releaseOutputBuffer(i, false)
                continue
            }
            val pts = info.presentationTimeUs
            val now = System.nanoTime()
            // Use the sender's common timeline, with a short jitter buffer and bounded drift.
            if (videoClock == 0L || kotlin.math.abs(videoClock + pts * 1000 - now) > 250_000_000)
                videoClock = now - pts * 1000 + 60_000_000
            val audioTarget = audio?.presentationTime(pts, now)
            val target = audioTarget ?: (videoClock + pts * 1000)
            if (pending >= 0) {
                if (pts > pendingPts && target <= now) {
                    codec.releaseOutputBuffer(pending, false)
                    timing.skipped++
                } else codec.releaseOutputBuffer(pending, now)
                pending = -1
            }
            // Catch up only after decoding. Always release the final still.
            val ahead = when {
                videoSpace.availablePermits() <= 6 -> 0L
                audioTarget != null -> 180_000_000L
                else -> 60_000_000L
            }
            if (shown && audioTarget != null && now - audioTarget > 80_000_000L) {
                pending = i
                pendingPts = pts
            } else codec.releaseOutputBuffer(i, target.coerceIn(now, now + ahead))
            outputFrames++
            outputRate.record(now)
            timing.output(now, audioTarget)
            if (timing.due(now)) {
                Log.i("BondCast", "Mirror ${stream.label} in=${inputFps()} decoded=${decodedFps()} " +
                    "${timing.summary()} ${audio?.stats().orEmpty()}")
                timing.reset(now)
            }
            if (!shown) {
                shown = true
                // On Android 5 an AAC codec can hang on release if AVC startup fails.
                if (legacy) startAudio()
                handler.removeCallbacks(timeout)
                Log.i("BondCast", "First mirror frame released")
                progress(null)
            }
        }
    }
}
