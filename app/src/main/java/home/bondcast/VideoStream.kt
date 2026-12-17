package home.bondcast

import androidx.media3.container.NalUnitUtil

/** UxPlay supplies four-byte Annex B start codes for both AVC and HEVC. */
internal class VideoStream(val hevc: Boolean, private val mode: MirrorMode) {
    val mime get() = if (hevc) "video/hevc" else "video/avc"
    val label get() = if (hevc) "HEVC" else "AVC"
    private var vps: ByteArray? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    var width = 0
        private set
    var height = 0
        private set
    var changed = false
        private set
    var key = false
        private set
    val configured get() = (!hevc || vps != null) && sps != null && pps != null

    /** Android expects one concatenated HEVC csd-0, but two separate AVC buffers. */
    fun parameters(): List<ByteArray> {
        val sequence = checkNotNull(sps)
        val picture = checkNotNull(pps)
        return if (hevc) listOf(checkNotNull(vps) + sequence + picture) else listOf(sequence, picture)
    }

    private fun start(data: ByteArray, i: Int) = data[i].toInt() == 0 && data[i+1].toInt() == 0 &&
        data[i+2].toInt() == 0 && data[i+3].toInt() == 1

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun sequence(nal: ByteArray): Boolean {
        val (w, h) = try {
            if (hevc) NalUnitUtil.parseH265SpsNalUnit(nal, 4, nal.size, null).let { it.width to it.height }
            else NalUnitUtil.parseSpsNalUnit(nal, 4, nal.size).let { it.width to it.height }
        } catch (_: RuntimeException) { return false }
        // Portrait images swap the limits. Preserve the existing 1920² bound for old modes.
        if (minOf(w, h) < 16 || maxOf(w, h) > maxOf(1920, mode.width)) return false
        if (mode.highResolution && minOf(w, h) > mode.height) return false
        width = w
        height = h
        return true
    }

    /** Return the first non-parameter NAL in a picture. Never scan through its slice data. */
    fun inspect(data: ByteArray): Int {
        changed = false
        key = false
        var frame = -1
        var i = 0
        while (i + 4 < data.size) {
            if (!start(data, i) || (hevc && i + 5 >= data.size)) return -1
            val header = data[i+4].toInt()
            val type = if (hevc) (header ushr 1) and 63 else header and 31
            val isSlice = if (hevc) type <= 31 else type == 1 || type == 5
            if (isSlice) {
                key = if (hevc) type in 16..21 else type == 5
                return if (frame < 0) i else frame
            }
            var end = i + 5
            while (end + 4 < data.size && !start(data, end)) end++
            if (end + 4 >= data.size) end = data.size
            val isParameter = if (hevc) type in 32..34 else type == 7 || type == 8
            if (isParameter) {
                if (end - i > 65536) return -1
                val nal = data.copyOfRange(i, end)
                when (type) {
                    32 -> if (!nal.contentEquals(vps)) { vps = nal; changed = true }
                    7, 33 -> if (!nal.contentEquals(sps)) {
                        changed = true
                        if (!sequence(nal)) { sps = null; return -1 }
                        sps = nal
                    }
                    8, 34 -> if (!nal.contentEquals(pps)) { pps = nal; changed = true }
                }
                frame = -1
            } else if (frame < 0) frame = i
            i = end
        }
        return -1
    }
}
