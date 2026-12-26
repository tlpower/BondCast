package home.bondcast

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val RATE = 44100
private const val FRAME_BYTES = 4 // stereo PCM16
private const val PRIME_FRAMES = RATE * 150 / 1000

/** One bounded queue and one owner for both AAC and PCM per mirroring session. */
internal class MirrorAudio(private val unavailable: (MirrorAudio, Exception) -> Unit) : AutoCloseable {
    private class Packet(val type: Int, val data: ByteArray, val pts: Long)
    private val packets = ArrayBlockingQueue<Packet>(24)
    private val dropped = AtomicInteger()
    private val info = MediaCodec.BufferInfo()
    private val clock = PlaybackClock()
    private var codec: MediaCodec? = null
    private var audioType = 0
    private var track: AudioTrack? = null
    private var framesWritten = 0L
    private var playDeadline = 0L
    private var lastWrite = 0L
    private var retries = 0
    private var trimmed = 0
    @Volatile private var underruns: Int? = null
    private var nextStats = 0L
    @Volatile private var latestPts = 0L
    @Volatile private var closed = false
    private val worker = Thread({ run() }, "MirrorAudio").apply { start() }

    fun offer(type: Int, data: ByteArray, pts: Long) {
        if (closed) return
        latestPts = pts
        val packet = Packet(type, data, pts)
        if (!packets.offer(packet)) {
            // Keep the live end when hardware startup outlasts the entire queue.
            if (packets.poll() != null) dropped.incrementAndGet()
            if (!packets.offer(packet)) dropped.incrementAndGet()
        }
    }

    fun presentationTime(pts: Long, now: Long) = clock.presentationTime(pts, now)

    fun stats() = "audioDrops=${dropped.get()} underruns=$underruns"

    override fun close() {
        closed = true
        worker.interrupt()
    }

    private fun run() {
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            while (!closed) {
                val packet = if (codec == null) packets.take() else packets.poll(5, TimeUnit.MILLISECONDS)
                if (packet != null) decode(packet)
                codec?.let { drain(it) }
                // A very short sound may never fill the pre-roll.
                if (playDeadline != 0L && System.nanoTime() >= playDeadline) play()
            }
        } catch (e: Exception) {
            if (!closed) unavailable(this, e)
        } finally {
            closed = true
            packets.clear()
            reset()
        }
    }

    private fun reset() {
        clock.reset()
        track?.let { out ->
            val underruns = if (Build.VERSION.SDK_INT >= 24) out.underrunCount else null
            Log.i("BondCast", "Mirror audio underruns=$underruns retries=$retries trimmed=$trimmed dropped=${dropped.get()}")
            runCatching { out.pause(); out.flush() }
            runCatching { out.release() }.onFailure { Log.w("BondCast", "Audio output release failed", it) }
        }
        track = null
        underruns = null
        nextStats = 0
        framesWritten = 0
        playDeadline = 0
        lastWrite = 0
        runCatching { codec?.release() }.onFailure { Log.w("BondCast", "AAC release failed", it) }
        codec = null
    }

    private fun decoder(type: Int): MediaCodec {
        if (type == audioType) codec?.let { return it }
        reset()
        audioType = type
        val asc = if (type == 8) byteArrayOf(-8, -24, 0x50, 0) else byteArrayOf(0x12, 0x10)
        val format = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 2).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(asc))
        }
        return MediaCodec.createDecoderByType("audio/mp4a-latm").also {
            codec = it
            it.configure(format, null, null, 0)
            it.start()
        }
    }

    private fun decode(packet: Packet) {
        val input = decoder(packet.type)
        val deadline = System.nanoTime() + 1_000_000_000
        while (!closed) {
            drain(input)
            val index = input.dequeueInputBuffer(3000)
            if (index >= 0) {
                val buffer = input.getInputBuffer(index)!!
                buffer.clear()
                buffer.put(packet.data)
                input.queueInputBuffer(index, 0, packet.data.size, packet.pts, 0)
                return
            }
            check(System.nanoTime() < deadline) { "AAC input stalled" }
        }
    }

    private fun drain(input: MediaCodec) {
        while (!closed) {
            val index = input.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val buffer = input.getOutputBuffer(index)!!
                    buffer.limit(info.offset + info.size)
                    buffer.position(info.offset)
                    write(buffer)
                }
            } finally {
                input.releaseOutputBuffer(index, false)
            }
        }
    }

    private fun speaker(): AudioTrack = track ?: AudioTrack(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build(),
        AudioFormat.Builder().setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
        maxOf(7680 * FRAME_BYTES, AudioTrack.getMinBufferSize(RATE,
            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)),
        AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
    ).also { track = it }

    private fun play() {
        track!!.play()
        playDeadline = 0
    }

    private fun write(buffer: ByteBuffer) {
        val out = speaker()
        val now = System.nanoTime()
        if (lastWrite != 0L && now - lastWrite > 300_000_000) {
            // Rebuild the cushion when the sender resumes after silence.
            out.pause()
            out.flush()
            clock.reset()
            framesWritten = 0
            lastWrite = 0
        }
        if (framesWritten == 0L) {
            // Do not turn a slow codec/track startup into permanent audio lag.
            if (latestPts - info.presentationTimeUs > 130_000) {
                trimmed++
                return
            }
            playDeadline = now + 180_000_000
        }
        // Keep the codec buffer until all its bytes are accepted. A stuck
        // device must still let the session stop and the picture continue.
        var deadline = System.nanoTime() + 500_000_000
        writePcm(buffer, { !closed }, { bytes, count ->
            out.write(bytes, count, AudioTrack.WRITE_NON_BLOCKING)
        }) { n ->
            if (n == 0) {
                if (playDeadline != 0L) play()
                check(System.nanoTime() < deadline) { "Audio output stalled" }
                Thread.sleep(2)
            } else {
                framesWritten += n / FRAME_BYTES
                deadline = System.nanoTime() + 500_000_000
                if (playDeadline != 0L && framesWritten >= PRIME_FRAMES) play()
            }
            if (buffer.hasRemaining()) retries++
        }
        lastWrite = System.nanoTime()
        if (!closed && playDeadline == 0L) {
            if (Build.VERSION.SDK_INT >= 24 && lastWrite >= nextStats) {
                underruns = out.underrunCount
                nextStats = lastWrite + 1_000_000_000L
            }
            val head = out.playbackHeadPosition.toLong() and 0xffffffffL
            val queued = (framesWritten - head) and 0xffffffffL
            clock.update(info.presentationTimeUs, queued - info.size / FRAME_BYTES, System.nanoTime())
        }
    }
}

// Keep retries interruptible and use the buffer's updated position, including
// when the device can accept only part of a decoded frame.
internal inline fun writePcm(
    bytes: ByteBuffer, active: () -> Boolean,
    write: (ByteBuffer, Int) -> Int, progress: (Int) -> Unit
) {
    while (bytes.hasRemaining() && active()) {
        val n = write(bytes, bytes.remaining())
        check(n >= 0) { "AudioTrack.write failed: $n" }
        progress(n)
    }
}
