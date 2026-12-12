package home.bondcast.test

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Send only synthetic AVC through the native packet reader, including a timestamp skew. */
class MirrorWire(private val out: OutputStream) {
    private fun material(field: String) = MessageDigest.getInstance("SHA-512")
        .digest("AirPlayStream${field}42".toByteArray() + ByteArray(16)).copyOf(16)

    private val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(material("Key"), "AES"), IvParameterSpec(material("IV")))
    }
    private fun packet(type: Int, timestamp: Long, payload: ByteArray, width: Int = 1920, height: Int = 1080) {
        val header = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(payload.size).putInt(type).putLong(timestamp)
        for (offset in listOf(16,40,56)) header.putFloat(offset,width.toFloat()).putFloat(offset+4,height.toFloat())
        out.write(header.array())
        out.write(payload)
    }

    fun config(s: ByteArray, p: ByteArray, width: Int = 1920, height: Int = 1080) {
        val sps = s.copyOfRange(4,s.size)
        val pps = p.copyOfRange(4,p.size)
        val avc = ByteBuffer.allocate(11 + sps.size + pps.size)
        avc.put(1).put(sps,1,3).put(-1).put(-31).putShort(sps.size.toShort()).put(sps)
        avc.put(1).putShort(pps.size.toShort()).put(pps)
        packet(0x01160001,1L shl 32,avc.array(),width,height)
    }

    fun video(bytes: ByteArray, pts: Long) {
        val buffer = ByteBuffer.wrap(bytes)
        var i = 0
        while (i < bytes.size) {
            check(buffer.getInt(i) == 1)
            var next = i+4
            while (next+4 <= bytes.size && buffer.getInt(next)!=1) next++
            if (next+4 > bytes.size) next = bytes.size
            buffer.putInt(i,next-i-4)
            i = next
        }
        packet(0,(1L shl 32) + (pts shl 32)/1_000_000 + 1,cipher.update(bytes))
    }
}
