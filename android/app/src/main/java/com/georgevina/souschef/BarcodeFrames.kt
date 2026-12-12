package com.georgevina.souschef

import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer

internal class ProductDecoder(still: Boolean = false) {
    private val formats = listOf(BarcodeFormat.EAN_8, BarcodeFormat.EAN_13, BarcodeFormat.UPC_A,
        BarcodeFormat.UPC_E, BarcodeFormat.CODE_128, BarcodeFormat.ITF)
    private val reader = MultiFormatReader().apply {
        val hints = mutableMapOf<DecodeHintType, Any>(DecodeHintType.POSSIBLE_FORMATS to formats)
        if (still) hints[DecodeHintType.TRY_HARDER] = true
        setHints(hints)
    }
    private val digits = Regex("[0-9]{8,14}")

    fun readPlane(buffer: ByteBuffer, rowStride: Int, pixelStride: Int,
                  width: Int, height: Int, vertical: Boolean = false): String? {
        fun decode(columns: Boolean, contrast: Boolean = false) =
            read(BarcodePlane(buffer, rowStride, pixelStride, width, height, columns, contrast))
        return decode(vertical) ?: decode(!vertical) ?:
            decode(vertical, true) ?: decode(!vertical, true)
    }

    fun read(source: LuminanceSource): String? = try {
        val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
        result.text.takeIf { digits.matches(it) && (result.barcodeFormat != BarcodeFormat.ITF || it.length == 14) }
    } catch (_: NotFoundException) { null } finally { reader.reset() }
}

// ZXing one-dimensional readers request a handful of horizontal rows. Read
// those directly from the Y plane, including on devices with padded rows.
// A 90-degree view reads columns instead. ZXing tries both directions.
internal class BarcodePlane(
    buffer: ByteBuffer, private val rowStride: Int, private val pixelStride: Int,
    width: Int, height: Int, private val vertical: Boolean, private val highContrast: Boolean = false
) : LuminanceSource(if (vertical) height else width, if (vertical) width else height) {
    private val bytes = buffer.slice()
    init {
        require(width > 0 && height > 0 && pixelStride > 0)
        val lastPixel = (width - 1L) * pixelStride
        require(rowStride > lastPixel && (height - 1L) * rowStride + lastPixel < bytes.limit())
    }

    override fun getRow(y: Int, row: ByteArray?): ByteArray {
        require(y in 0 until height)
        val line = row?.takeIf { it.size >= width } ?: ByteArray(width)
        val step = if (vertical) rowStride else pixelStride
        val offset = if (vertical) y * pixelStride else y * rowStride
        for (x in 0 until width) line[x] = bytes.get(offset + x * step)
        if (highContrast) {
            // Resampling a preview can turn narrow bars into gray ramps.
            // Retry against the midpoint of this scan line's brightness
            // range, leaving nearly uniform rows alone.
            var low = 255
            var high = 0
            for (x in 0 until width) {
                val level = line[x].toInt() and 255
                low = minOf(low, level)
                high = maxOf(high, level)
            }
            if (high - low >= 48) {
                val midpoint = (high + low) / 2
                for (x in 0 until width) line[x] = if ((line[x].toInt() and 255) < midpoint) 0 else -1
            }
        }
        return line
    }

    override fun getMatrix(): ByteArray {
        val matrix = ByteArray(width * height)
        val line = ByteArray(width)
        for (y in 0 until height) getRow(y, line).copyInto(matrix, y * width)
        return matrix
    }
}

// One instance per camera binding. Nothing from an earlier kitchen or
// preview can count toward confirmation when scanning starts again.
internal class BarcodeFrames {
    private val reader = ProductDecoder()
    private var candidate: String? = null
    private var candidateAt = 0L
    private var delivered = false

    fun analyze(buffer: ByteBuffer, rowStride: Int, pixelStride: Int, width: Int, height: Int,
                rotation: Int, nowMillis: Long): String? {
        if (delivered) return null
        val vertical = rotation == 90 || rotation == 270
        val code = reader.readPlane(buffer, rowStride, pixelStride, width, height, vertical) ?: return null
        if (candidate == code && nowMillis - candidateAt in 1L..900L) {
            delivered = true
            return code
        }
        candidate = code
        candidateAt = nowMillis
        return null
    }
}
