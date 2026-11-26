package me.edfork.ohoplus.core.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class AnimatedGifEncoderTest {

    @Test
    fun encodesValidMultiFrameGif89aStream() {
        val w = 32
        val h = 24
        val baos = ByteArrayOutputStream()
        val encoder = AnimatedGifEncoder()
        encoder.start(baos, width = w, height = h, loopCount = 0)

        val frame0 = IntArray(w * h) { 0xFFFF0000.toInt() }
        val frame1 = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            (0xFF shl 24) or ((x * 8) shl 16) or ((y * 10) shl 8) or 0x40
        }
        val frame2 = IntArray(w * h) { i ->
            val g = (i * 255) / (w * h)
            (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }

        encoder.addFrame(frame0, delayMs = 120)
        encoder.addFrame(frame1, delayMs = 120)
        encoder.addFrame(frame2, delayMs = 150)
        encoder.finish()

        val bytes = baos.toByteArray()
        assertTrue("Encoded GIF too small", bytes.size > 800)

        // Header GIF89a
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        assertEquals("GIF89a", header)

        // Trailer 0x3B at last byte
        assertEquals(0x3B.toByte(), bytes.last())

        // NETSCAPE2.0 loop block present
        val ascii = String(bytes, Charsets.ISO_8859_1)
        assertTrue(ascii.contains("NETSCAPE2.0"))

        // Count Graphic Control Extensions (0x21 0xF9 0x04)
        var gceCount = 0
        for (i in 0 until bytes.size - 2) {
            if (bytes[i] == 0x21.toByte() && bytes[i + 1] == 0xF9.toByte() && bytes[i + 2] == 0x04.toByte()) {
                gceCount++
            }
        }
        assertEquals(3, gceCount)
    }
}
