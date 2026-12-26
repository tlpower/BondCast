package home.bondcast

import org.junit.Assert.*
import org.junit.Test

class MirrorModeTest {
    @Test fun onlyTheAffectedPieFirmwareStartsAtFullHd30() {
        val product = "BRAVIA_ATV3_4K_CN"
        val preset = MirrorMode.defaults(28, product)
        assertEquals(MirrorMode(1080, 30), preset)
        assertFalse(preset.highResolution)
        assertEquals(MirrorMode(), MirrorMode.defaults(28, "BRAVIA_ATV4_4K_CN"))
        assertEquals(MirrorMode(), MirrorMode.defaults(34, product))
    }

    @Test fun defaultsAndIndependentToggles() {
        val standard = MirrorMode()
        assertEquals(2560, standard.width)
        assertEquals(1440, standard.height)
        assertEquals(60, standard.fps)
        assertTrue(standard.highResolution)
        assertFalse(standard.experimental)
        val fast = standard.nextFps()
        assertEquals(MirrorMode(1440, 120), fast)
        assertTrue(fast.experimental && fast.highFrameRate)
        val uhd = fast.nextSize().nextFps()
        assertEquals(3840, uhd.width)
        assertEquals(2160, uhd.height)
        assertEquals(30, uhd.fps)
        assertTrue(uhd.experimental)
        val fullHd = uhd.nextSize().nextFps()
        assertEquals(MirrorMode(1080, 60), fullHd)
        assertFalse(fullHd.highResolution)
        assertEquals(standard, fullHd.nextSize())
    }

    @Test fun restoreAllSavedChoicesAndOnlyDefaultInvalidFields() {
        for (height in listOf(1080, 1440, 2160)) {
            for (fps in listOf(30, 60, 120)) {
                assertEquals(MirrorMode(height, fps), MirrorMode.standard(height, fps))
            }
        }
        assertEquals(MirrorMode(1440, 120), MirrorMode.standard(720, 120))
        assertEquals(MirrorMode(1080, 60), MirrorMode.standard(1080, 90))
        assertEquals(MirrorMode(), MirrorMode.standard(0, 0))
        assertEquals(MirrorMode(720, 30), MirrorMode.legacy(false))
        assertEquals(MirrorMode(1080, 30), MirrorMode.legacy(true))
    }

    @Test fun rateMeasuresArrivalsIncludingIdleAndReconnect() {
        val rate = FrameRate()
        assertNull(rate.fps(0))
        rate.record(0)
        assertNull(rate.fps(900_000_000))
        repeat(300) { rate.record((it + 1L) * 1_000_000_000 / 60) }
        assertEquals(60, rate.fps(5_000_000_000))
        assertEquals(30, rate.fps(5_500_000_000))
        assertEquals(0, rate.fps(6_000_000_000))
        rate.reset()
        assertNull(rate.fps(6_100_000_000))
        repeat(480) { rate.record(7_000_000_000L + (it + 1L) * 1_000_000_000 / 120) }
        assertEquals(120, rate.fps(11_000_000_000))
    }

    private fun nal(hex: String) = byteArrayOf(0, 0, 0, 1) +
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun hevcNeedsAllHeadersAndRespectsBounds() {
        val vps = nal("40010c01ffff016000000300900000030000030096ba0240")
        val sps = nal("420101016000000300900000030000030096a001e020021c596e92930b80400000fa00001d4c02")
        val pps = nal("4401c0718312")
        val idr = nal("2801af")
        val config = vps + sps + pps
        val stream = VideoStream(true, MirrorMode(2160,60))
        stream.inspect(sps + pps + idr)
        assertFalse(stream.configured)
        assertEquals(config.size, stream.inspect(config + idr))
        assertEquals(3840, stream.width)
        assertEquals(2160, stream.height)
        assertTrue(stream.configured && stream.changed && stream.key)
        assertArrayEquals(config, stream.parameters().single())
        stream.inspect(config + idr)
        assertFalse(stream.changed)
        assertEquals(0, stream.inspect(nal("0201aa")))
        assertFalse(stream.key)
        val smaller = VideoStream(true, MirrorMode(1440,30))
        assertEquals(-1, smaller.inspect(config + idr))
        assertFalse(smaller.configured)
        assertEquals(-1, stream.inspect(nal("4201")))
        assertFalse(stream.configured)
    }
}
