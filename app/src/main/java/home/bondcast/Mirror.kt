package home.bondcast

import android.media.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal interface MirrorSession : AutoCloseable {
    fun open(id: ByteArray, alternate: Boolean, fullHd: Boolean, ready: (Boolean) -> Unit)
}

internal class MirrorEvents(
    val state: (Boolean, String?) -> Unit,
    val resize: (Int, Int) -> Unit,
    val progress: (String?) -> Unit,
    val contact: (Int) -> Unit
) {
    fun local(surface: Surface) = Mirror(surface, state, resize, progress, contact)
}

/** A single decoder thread owns all codec state. RTP callbacks never wait on the UI. */
class Mirror(private val surface: Surface, private val state: (Boolean, String?) -> Unit,
             private val resize: (Int, Int) -> Unit,
             private val progress: (String?) -> Unit = {},
             private val contact: (Int) -> Unit = {}) : MirrorSession {
    private val legacy = BuildConfig.FLAVOR == "legacy"
    private external fun start(id: ByteArray, alternate: Boolean, fullHd: Boolean): Long
    private external fun stop(handle: Long)
    private var handle = 0L
    private val thread = HandlerThread("MirrorDecoder").apply { start() }
    private val handler = Handler(thread.looper)
    // Only the TCP video reader waits for video space. UDP audio and control
    // callbacks must neither consume that space nor block on codec startup.
    private val videoSpace = Semaphore(12)
    private val audioSpace = Semaphore(24)
    private var announcedWidth = 0
    private var announcedHeight = 0
    private var inputFrames = 0
    @Volatile private var outputFrames = 0
    @Volatile private var closed = false
    private var active = false
    private var avc = Avc()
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
    private var audio: MediaCodec? = null
    private var track: AudioTrack? = null
    private var audioType = 0
    private var audioDisabled = false
    private var audioClock = 0L
    private var videoClock = 0L
    private val info = MediaCodec.BufferInfo()

    override fun open(id: ByteArray, alternate: Boolean, fullHd: Boolean, ready: (Boolean) -> Unit) {
        val ok = runCatching {
            System.loadLibrary("bondcast")
            handle = start(id, alternate, fullHd)
            handle != 0L
        }.onFailure { Log.e("BondCast", "Mirror", it) }.getOrDefault(false)
        ready(ok)
    }

    override fun close() {
        closed = true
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
        state(true, null)
        step("A2", "镜像已连接，正在接收画面")
        handler.post(pump)
    }

    // Called on native control and RTP threads. A valid picture can start a
    // session independently of the listener notification on another thread.
    @Suppress("unused")
    fun packet(type: Int, data: ByteArray?, pts: Long) {
        if (closed) return
        val space = when (type) {
            1 -> videoSpace
            4, 8 -> audioSpace
            else -> null
        }
        // Limit outstanding payloads to 12 packets and about 6 MiB combined.
        val units = if (space === videoSpace) {
            val count = 1 + ((data?.size ?: 0) - 1).coerceAtLeast(0) / 524288
            while (!videoSpace.tryAcquire(count, 25, TimeUnit.MILLISECONDS)) if (closed) return
            count
        } else {
            if (space != null && !space.tryAcquire()) return
            1
        }
        val queued = handler.post {
            space?.release(units)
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
                1 -> if (!failed) {
                    begin()
                    if (data == null || data.size < 5 || data[0].toInt() != 0) {
                        // Invalid access unit: freeze the last good frame until an IDR.
                        resetVideo()
                        step("A5", "视频数据无法识别")
                        return@post
                    }
                    val offset = avc.inspect(data)
                    if (avc.changed) resetVideo()
                    if (offset >= 0 && avc.configured && (video != null || avc.key)) {
                        step("A4", "正在解码第一帧")
                        decode(type, data, pts, offset)
                    } else if (video == null) step("A3", "正在等待完整的视频参数和关键帧")
                }
                // Some Android 5 AAC codecs hang on release if AVC fails during startup.
                // Do not allocate an audio decoder until a real picture is available.
                4, 8 -> if (active && (!legacy || shown) && data != null) decode(type, data, pts)
            }
        }
        if (!queued) space?.release(units)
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

    private fun resetAudio() {
        val old = audio
        audio = null
        val output = track
        track = null
        audioClock = 0
        try { output?.release() }
        catch (e: RuntimeException) { Log.w("BondCast", "Audio output release failed", e) }
        releaseDecoder(old)
    }

    private val pump = object : Runnable {
        override fun run() {
            if (closed || !active) return
            try {
                video?.let { drain(it, true) }
                try { audio?.let { drain(it, false) } } catch (e: Exception) { disableAudio(e) }
            } catch (e: Exception) {
                fail(e)
            }
            if (active) handler.postDelayed(this, 8)
        }
    }

    private fun clear() {
        active = false
        handler.removeCallbacks(pump)
        resetVideo()
        if (inputFrames > 0) Log.i("BondCast", "AVC queued=$inputFrames output=$outputFrames")
        inputFrames = 0
        outputFrames = 0
        announcedWidth = 0
        announcedHeight = 0
        resetAudio()
        audioDisabled = false
        handler.removeCallbacks(timeout)
        phase = null
        shown = false
        software = false
        avc = Avc()
    }

    // Some TVs lack an AAC-ELD decoder. Keep the picture available in that case.
    private fun disableAudio(e: Exception) {
        Log.w("BondCast", "Mirror audio unavailable", e)
        audioDisabled = true
        state(true, "当前电视无法解码镜像音频，继续显示画面")
        resetAudio()
    }

    private fun fail(e: Exception) {
        Log.w("BondCast", "Mirror decoder", e)
        failed = true
        state(false, null)
        progress("A6  镜像解码失败，请按确定键刷新")
        clear()
    }

    private fun decoder(format: MediaFormat, output: Surface?): MediaCodec {
        val codec = if (output != null && software) {
            val fallback = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                !it.isEncoder && (it.name.startsWith("OMX.google.") || it.name.startsWith("c2.android.")) &&
                    it.supportedTypes.any { mime -> mime == "video/avc" }
            } ?: error("No software AVC decoder")
            MediaCodec.createByCodecName(fallback.name)
        } else MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, output, null, 0)
            codec.start()
            return codec
        } catch (e: Exception) {
            releaseDecoder(codec)
            throw e
        }
    }

    private fun videoCodec(firstFrameSize: Int): MediaCodec {
        video?.let { return it }
        val (sps,pps) = avc.parameters()
        val format = MediaFormat.createVideoFormat("video/avc", avc.width, avc.height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, if (legacy) maxOf(1048576, firstFrameSize) else 4194304)
            setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            setByteBuffer("csd-1", ByteBuffer.wrap(pps))
        }
        return decoder(format, surface).also {
            video = it
            // Some TV decoders do not send a fresh output-format event on a
            // reused Surface. Always fit the new visible SPS size first.
            resize(avc.width, avc.height)
            Log.i("BondCast","AVC ${avc.width}x${avc.height} display ${announcedWidth}x${announcedHeight} on ${it.name}")
        }
    }

    private fun audioCodec(type: Int): MediaCodec {
        if (type == audioType) audio?.let { return it }
        resetAudio()
        audioType = type
        val asc = if (type == 8) byteArrayOf(-8, -24, 0x50, 0) else byteArrayOf(0x12, 0x10)
        return decoder(MediaFormat.createAudioFormat("audio/mp4a-latm", 44100, 2).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(asc))
        }, null).also { audio = it }
    }

    private fun decode(type: Int, bytes: ByteArray, pts: Long, offset: Int = 0) {
        try {
            val isVideo = type == 1
            if (!isVideo && audioDisabled) return
            val codec = if (isVideo) videoCodec(bytes.size - offset) else audioCodec(type)
            drain(codec, isVideo)
            val sync = isVideo && avc.key
            var index = codec.dequeueInputBuffer(3000)
            if (index < 0 && !isVideo) return
            // A predictive frame may be referenced until the next IDR. Keep
            // draining output to free decoder buffers instead of dropping it.
            val deadline = System.nanoTime() + 1_000_000_000
            while (index < 0) {
                if (closed) return
                drain(codec, true)
                check(System.nanoTime() < deadline) { "AVC input stalled" }
                index = codec.dequeueInputBuffer(5000)
            }
            val input = codec.getInputBuffer(index)!!
            input.clear()
            val size = bytes.size - offset
            check(size <= input.remaining()) { "Codec input too small" }
            input.put(bytes, offset, size)
            codec.queueInputBuffer(index, 0, size, pts, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            if (isVideo) inputFrames++
            drain(codec, isVideo)
        } catch (e: Exception) {
            if (type != 1) disableAudio(e)
            else if (!software && avc.key && surface.isValid) {
                Log.w("BondCast","Retrying keyframe in software",e)
                resetVideo()
                software = true
                decode(type,bytes,pts,offset)
            } else fail(e)
        }
    }

    private fun speaker(): AudioTrack = track ?: AudioTrack(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build(),
        AudioFormat.Builder().setSampleRate(44100)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
        maxOf(12288, AudioTrack.getMinBufferSize(44100,
            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)),
        AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
    ).also { track = it; it.play() }

    private fun drain(codec: MediaCodec, isVideo: Boolean) {
        while (true) {
            val i = codec.dequeueOutputBuffer(info, 0)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (isVideo) codec.outputFormat.let { format ->
                    fun dimension(name: String, a: String, b: String) =
                        if (format.containsKey(a) && format.containsKey(b))
                            format.getInteger(b) - format.getInteger(a) + 1 else format.getInteger(name)
                    val w = dimension("width", "crop-left", "crop-right")
                    val h = dimension("height", "crop-top", "crop-bottom")
                    // Ignore stale or macroblock-padded buffer sizes after a turn.
                    if (w == announcedWidth && h == announcedHeight &&
                        (w > h) == (avc.width > avc.height)) resize(w, h)
                }
                continue
            }
            if (i < 0) return
            if (isVideo) {
                if (info.size <= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    codec.releaseOutputBuffer(i, false)
                    continue
                }
                val pts = info.presentationTimeUs
                val now = System.nanoTime()
                // Use the sender's common timeline, with a short jitter buffer and bounded drift.
                if (videoClock == 0L || kotlin.math.abs(videoClock + pts * 1000 - now) > 250_000_000)
                    videoClock = now - pts * 1000 + 60_000_000
                val target = (if (audioClock != 0L) audioClock else videoClock) + pts * 1000
                // Catch up only after decoding. Always release the final still.
                val ahead = if (videoSpace.availablePermits() <= 6) 0L else 60_000_000L
                codec.releaseOutputBuffer(i, target.coerceIn(now, now + ahead))
                outputFrames++
                if (!shown) {
                    shown = true
                    handler.removeCallbacks(timeout)
                    Log.i("BondCast", "First mirror frame released")
                    progress(null)
                }
            } else {
                val output = codec.getOutputBuffer(i)
                if (output != null && info.size > 0) {
                    val out = speaker()
                    val n = out.write(output, info.size, AudioTrack.WRITE_NON_BLOCKING)
                    if (n > 0 && info.presentationTimeUs > 0)
                        audioClock = System.nanoTime() + 45_000_000 - info.presentationTimeUs * 1000
                }
                codec.releaseOutputBuffer(i, false)
            }
        }
    }
}
