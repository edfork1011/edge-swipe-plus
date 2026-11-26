package me.edfork.ohoplus.core.gif

import java.io.OutputStream

/**
 * Clean-room pure-Kotlin GIF89a encoder for `REGION_CAPTURE_GIF`.
 *
 * Uses a fast deterministic 256-entry palette (6x6x6 RGB cube + 40-step grayscale ramp)
 * paired with a standard GIF LZW compressor (code size 8..12 bits, hash table reset at 4096).
 */
class AnimatedGifEncoder {

    private var out: OutputStream? = null
    private var width: Int = 0
    private var height: Int = 0
    private var loopCount: Int = 0
    private var started: Boolean = false
    private var firstFrame: Boolean = true

    private val htab = IntArray(HSIZE)
    private val codetab = IntArray(HSIZE)
    private val accumBlock = ByteArray(256)

    private var nBits = 9
    private var maxCode = 511
    private var freeEnt = 258
    private var clearFlg = false
    private var curAccum = 0
    private var curBits = 0
    private var aCount = 0

    fun start(outputStream: OutputStream, width: Int, height: Int, loopCount: Int = 0) {
        require(width in 1..65535 && height in 1..65535) { "Invalid GIF dimensions: ${width}x$height" }
        this.out = outputStream
        this.width = width
        this.height = height
        this.loopCount = loopCount.coerceAtLeast(0)
        this.started = true
        this.firstFrame = true

        writeAscii("GIF89a")
        // Logical Screen Descriptor
        writeShort(width)
        writeShort(height)
        // Global Color Table Flag (1), Color Resolution (7 = 8 bits), Sort (0), Size of GCT (7 -> 2^(7+1) = 256)
        writeByte(0xF7)
        writeByte(0) // Background color index
        writeByte(0) // Pixel aspect ratio
        writeGlobalPalette()
    }

    fun addFrame(argbPixels: IntArray, delayMs: Int) {
        check(started) { "Call start() before addFrame()" }
        require(argbPixels.size == width * height) {
            "Expected ${width * height} pixels, got ${argbPixels.size}"
        }
        if (firstFrame) {
            writeNetscapeExtension(loopCount)
            firstFrame = false
        }
        val delayCs = (delayMs.coerceAtLeast(20) + 5) / 10
        writeGraphicControlExt(delayCs)
        writeImageDescriptor()
        val indexed = quantizePixels(argbPixels)
        writeImageData(indexed)
    }

    fun finish() {
        if (!started) return
        writeByte(0x3B) // GIF Trailer
        out?.flush()
        out = null
        started = false
    }

    private fun writeGlobalPalette() {
        val os = out ?: return
        // Entries 0..215: 6x6x6 RGB color cube
        for (r in 0..5) {
            val rv = r * 51
            for (g in 0..5) {
                val gv = g * 51
                for (b in 0..5) {
                    val bv = b * 51
                    os.write(rv)
                    os.write(gv)
                    os.write(bv)
                }
            }
        }
        // Entries 216..255: 40 evenly distributed grayscale values
        for (i in 0 until 40) {
            val v = (i * 255) / 39
            os.write(v)
            os.write(v)
            os.write(v)
        }
    }

    private fun quantizePixels(argbPixels: IntArray): ByteArray {
        val outIdx = ByteArray(argbPixels.size)
        for (i in argbPixels.indices) {
            val px = argbPixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val idx = if (maxC - minC <= 10) {
                val gray = (r * 30 + g * 59 + b * 11) / 100
                216 + ((gray * 39 + 127) / 255).coerceIn(0, 39)
            } else {
                val ri = (r * 5 + 127) / 255
                val gi = (g * 5 + 127) / 255
                val bi = (b * 5 + 127) / 255
                ri * 36 + gi * 6 + bi
            }
            outIdx[i] = idx.toByte()
        }
        return outIdx
    }

    private fun writeNetscapeExtension(loop: Int) {
        writeByte(0x21) // Extension Introducer
        writeByte(0xFF) // Application Extension Label
        writeByte(11)   // Block Size
        writeAscii("NETSCAPE2.0")
        writeByte(3)    // Sub-block size
        writeByte(1)    // Sub-block ID
        writeShort(loop)
        writeByte(0)    // Block terminator
    }

    private fun writeGraphicControlExt(delayCs: Int) {
        writeByte(0x21) // Extension Introducer
        writeByte(0xF9) // Graphic Control Label
        writeByte(4)    // Block Size
        writeByte(0x04) // Disposal = do not dispose (1), no user input, no transparency
        writeShort(delayCs)
        writeByte(0)    // Transparent color index (unused)
        writeByte(0)    // Block terminator
    }

    private fun writeImageDescriptor() {
        writeByte(0x2C) // Image Separator
        writeShort(0)   // Left
        writeShort(0)   // Top
        writeShort(width)
        writeShort(height)
        writeByte(0x00) // Local color table absent, non-interlaced
    }

    private fun writeImageData(pixels: ByteArray) {
        writeByte(INIT_BITS - 1) // LZW minimum code size = 8

        nBits = INIT_BITS
        maxCode = (1 shl nBits) - 1
        freeEnt = CLEAR_CODE + 2
        clearFlg = false
        curAccum = 0
        curBits = 0
        aCount = 0
        htab.fill(-1)

        outputCode(CLEAR_CODE)

        var ent = pixels[0].toInt() and 0xFF
        for (p in 1 until pixels.size) {
            val c = pixels[p].toInt() and 0xFF
            val fcode = (c shl MAX_BITS) + ent
            var i = (c shl HASH_SHIFT) xor ent

            var matched = false
            if (htab[i] == fcode) {
                ent = codetab[i]
                matched = true
            } else if (htab[i] >= 0) {
                val disp = if (i == 0) 1 else HSIZE - i
                while (true) {
                    i -= disp
                    if (i < 0) i += HSIZE
                    if (htab[i] == fcode) {
                        ent = codetab[i]
                        matched = true
                        break
                    }
                    if (htab[i] < 0) break
                }
            }

            if (!matched) {
                outputCode(ent)
                ent = c
                if (freeEnt < MAX_MAX_CODE) {
                    codetab[i] = freeEnt++
                    htab[i] = fcode
                } else {
                    htab.fill(-1)
                    freeEnt = CLEAR_CODE + 2
                    clearFlg = true
                    outputCode(CLEAR_CODE)
                }
            }
        }

        outputCode(ent)
        outputCode(EOF_CODE)
        flushSubBlocks()
        writeByte(0x00) // Block terminator
    }

    private fun outputCode(code: Int) {
        curAccum = curAccum and MASKS[curBits]
        if (curBits > 0) {
            curAccum = curAccum or (code shl curBits)
        } else {
            curAccum = code
        }
        curBits += nBits

        while (curBits >= 8) {
            charOut((curAccum and 0xFF).toByte())
            curAccum = curAccum ushr 8
            curBits -= 8
        }

        if (freeEnt > maxCode || clearFlg) {
            if (clearFlg) {
                nBits = INIT_BITS
                maxCode = (1 shl nBits) - 1
                clearFlg = false
            } else {
                nBits++
                maxCode = if (nBits == MAX_BITS) MAX_MAX_CODE else (1 shl nBits) - 1
            }
        }

        if (code == EOF_CODE) {
            while (curBits > 0) {
                charOut((curAccum and 0xFF).toByte())
                curAccum = curAccum ushr 8
                curBits -= 8
            }
            flushSubBlocks()
        }
    }

    private fun charOut(b: Byte) {
        accumBlock[aCount++] = b
        if (aCount >= 254) {
            flushSubBlocks()
        }
    }

    private fun flushSubBlocks() {
        val os = out ?: return
        if (aCount > 0) {
            os.write(aCount)
            os.write(accumBlock, 0, aCount)
            aCount = 0
        }
    }

    private fun writeByte(value: Int) {
        out?.write(value and 0xFF)
    }

    private fun writeShort(value: Int) {
        val os = out ?: return
        os.write(value and 0xFF)
        os.write((value ushr 8) and 0xFF)
    }

    private fun writeAscii(text: String) {
        val os = out ?: return
        for (ch in text) {
            os.write(ch.code and 0xFF)
        }
    }

    companion object {
        private const val INIT_BITS = 9
        private const val MAX_BITS = 12
        private const val MAX_MAX_CODE = 1 shl MAX_BITS
        private const val CLEAR_CODE = 256
        private const val EOF_CODE = 257
        private const val HSIZE = 5003
        private const val HASH_SHIFT = 4
        private val MASKS = intArrayOf(
            0x0000, 0x0001, 0x0003, 0x0007, 0x000F, 0x001F, 0x003F, 0x007F, 0x00FF,
            0x01FF, 0x03FF, 0x07FF, 0x0FFF, 0x1FFF, 0x3FFF, 0x7FFF, 0xFFFF,
        )
    }
}
