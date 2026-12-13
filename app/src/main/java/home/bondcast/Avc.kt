package home.bondcast

import androidx.media3.container.NalUnitUtil

/** UxPlay emits Annex B. Android TV decoders also need the current parameter sets
 * in the MediaFormat at configuration time, especially for a portrait sender. */
internal class Avc {
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    var width = 1920
        private set
    var height = 1080
        private set
    var changed = false
        private set
    var key = false
        private set
    val configured get() = sps != null && pps != null
    fun parameters() = Pair(checkNotNull(sps), checkNotNull(pps))

    /** Return the start of the frame payload, leaving the parameter sets in csd-0/1. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun inspect(data: ByteArray): Int {
        changed = false
        key = false
        if (data.size < 5 || data[0].toInt() != 0) return -1
        var frame = -1
        var i = 0
        while (i + 4 < data.size) {
            if (data[i].toInt() != 0 || data[i+1].toInt() != 0 ||
                data[i+2].toInt() != 0 || data[i+3].toInt() != 1) return -1
            val type = data[i+4].toInt() and 31
            if (type == 1 || type == 5) {
                key = type == 5
                return if (frame < 0) i else frame
            }
            var end = i+5
            while (end + 4 < data.size && !(data[end].toInt() == 0 && data[end+1].toInt() == 0 &&
                    data[end+2].toInt() == 0 && data[end+3].toInt() == 1)) end++
            if (end + 4 >= data.size) end = data.size
            if (type == 7 || type == 8) {
                if (end-i > 65536) return -1
                val nal = data.copyOfRange(i,end)
                if (type == 7 && !nal.contentEquals(sps)) {
                    val size = runCatching { NalUnitUtil.parseSpsNalUnit(nal,4,nal.size) }.getOrNull() ?: return -1
                    if (size.width !in 16..1920 || size.height !in 16..1920) return -1
                    width = size.width
                    height = size.height
                    sps = nal
                    changed = true
                }
                if (type == 8 && !nal.contentEquals(pps)) {
                    pps = nal
                    changed = true
                }
                frame = -1
            } else if (frame < 0) frame = i
            i = end
        }
        return -1
    }
}
