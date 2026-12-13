package com.georgevina.souschef

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class BarcodeFramesTest {
    private class Sample(code: String, format: BarcodeFormat, rotated: Boolean = false) {
        private val matrix = MultiFormatWriter().encode(code, format, 720, 192, mapOf(com.google.zxing.EncodeHintType.MARGIN to 24))
        val width = if (rotated) matrix.height else matrix.width
        val height = if (rotated) matrix.width else matrix.height
        val stride = width * 2 + 32
        val bytes = ByteBuffer.allocateDirect(7 + (height - 1) * stride + (width - 1) * 2 + 1).apply {
            position(7)
            for (y in 0 until height) for (x in 0 until width) {
                val dark = if (rotated) matrix[y, width - 1 - x] else matrix[x, y]
                put(7 + y * stride + x * 2, if (dark) 0 else -1)
            }
        }
        fun send(frames: BarcodeFrames, t: Long, rotation: Int = 0): String? {
            val code = frames.analyze(bytes.asReadOnlyBuffer(), stride, 2, width, height, rotation, t)
            assertEquals(7, bytes.position())
            return code
        }
    }

    @Test fun twiceForOneResultWithPaddedRowsInEitherOrientation() {
        for ((code, format) in listOf(
            "049000028911" to BarcodeFormat.UPC_A, "3017620422003" to BarcodeFormat.EAN_13,
            "96385074" to BarcodeFormat.EAN_8, "04252614" to BarcodeFormat.UPC_E,
            "12345678901234" to BarcodeFormat.CODE_128, "10012345000017" to BarcodeFormat.ITF
        )) for (rotated in listOf(true, false)) {
            val sample = Sample(code, format, rotated)
            for (rotation in listOf(0, 90, 180, 270)) {
                val frames = BarcodeFrames()
                assertNull(sample.send(frames, 0, rotation))
                assertEquals("$format $rotated $rotation", code, sample.send(frames, 78, rotation))
                assertNull(sample.send(frames, 156, rotation))
            }
        }
    }

    @Test fun highlightFollowsTheDecodedBarsInBufferCoordinatesEvenAfterFallback() {
        for (rotated in listOf(false, true)) for (vertical in listOf(false, true)) {
            val code = "3017620422003"
            val sample = Sample(code, BarcodeFormat.EAN_13, rotated)
            val hits = mutableListOf<BarcodeLine>()
            val result = ProductDecoder().readPlane(sample.bytes, sample.stride, 2,
                sample.width, sample.height, vertical) { hits.add(it) }
            assertEquals(code, result)
            val line = hits.single()
            assertEquals(sample.width / 2f, (line.x1 + line.x2) / 2f, 2f)
            assertEquals(sample.height / 2f, (line.y1 + line.y2) / 2f, 2f)
            if (rotated) {
                assertEquals(line.x1, line.x2, 0f)
                assertTrue(kotlin.math.abs(line.y1 - line.y2) > 420)
            } else {
                assertEquals(line.y1, line.y2, 0f)
                assertTrue(kotlin.math.abs(line.x1 - line.x2) > 420)
            }
            assertEquals(7, sample.bytes.position())
        }
    }

    @Test fun ignoresUnrelatedCodesLateFramesAndDifferentProducts() {
        val frames = BarcodeFrames()
        for (sample in listOf(Sample("https://example.com/0123456789", BarcodeFormat.QR_CODE),
            Sample("0123456789", BarcodeFormat.QR_CODE), Sample("X12345678Z", BarcodeFormat.CODE_128),
            Sample("123456789012345", BarcodeFormat.CODE_128), Sample("123456", BarcodeFormat.ITF))) {
            assertNull(sample.send(frames, 10))
            assertNull(sample.send(frames, 150))
        }
        val a = Sample("3017620422003", BarcodeFormat.EAN_13)
        val b = Sample("049000028911", BarcodeFormat.UPC_A)
        assertNull(a.send(frames, 200))
        assertNull(b.send(frames, 270))
        assertNull(a.send(frames, 400))
        assertNull(a.send(frames, 1800))
        assertNull(a.send(frames, 1800))
        assertEquals("3017620422003", a.send(frames, 1850))
        assertNull(b.send(frames, 2000))
        assertNull(b.send(frames, 2100))
        assertNull(a.send(BarcodeFrames(), 2110))
    }

    @Test fun resampledBarsDecodeWhenOrdinaryThresholdMisses() {
        // Match a portrait barcode resampled into a 1280x960 Y plane.
        val code = "3017620422003"
        val matrix = MultiFormatWriter().encode(code, BarcodeFormat.EAN_13, 440, 1)
        val row = ByteArray(960) { x ->
            val source = (x + 0.5) * 540 / 960 - 25.5
            val i = kotlin.math.floor(source).toInt()
            fun level(column: Int) = if (column in 0 until 440 && matrix[column, 0]) 16 else 233
            (level(i) + (level(i + 1) - level(i)) * (source - i)).toInt().toByte()
        }
        // Approximate the softened edges of the camera stream.
        repeat(20) {
            val source = row.copyOf()
            for (i in 1 until row.lastIndex) {
                fun luma(x: Int) = source[x].toInt() and 255
                row[i] = ((luma(i - 1) + 2 * luma(i) + luma(i + 1)) / 4).toByte()
            }
        }
        val data = ByteBuffer.wrap(ByteArray(960 * 1280) { row[959 - it / 1280] })
        val raw = BarcodePlane(data, 1280, 1, 1280, 960, true)
        assertNull(ProductDecoder().read(raw))
        assertEquals(code, ProductDecoder(still = true).readPlane(data, 1280, 1, 1280, 960))
        val frames = BarcodeFrames()
        assertNull(frames.analyze(data, 1280, 1, 1280, 960, 90, 100))
        assertEquals(code, frames.analyze(data, 1280, 1, 1280, 960, 90, 185))
    }

    @Test fun planeBoundsAndOffsetAreCheckedBeforeReading() {
        val data = ByteBuffer.wrap(byteArrayOf(0,1,2,3,4,5,6,7)).apply { position(1) }
        val plane = BarcodePlane(data, 4, 1, 3, 2, false)
        assertArrayEquals(byteArrayOf(1,2,3,5,6,7), plane.matrix)
        assertArrayEquals(byteArrayOf(1,5,2,6,3,7), BarcodePlane(data, 4, 1, 3, 2, true).matrix)
        assertThrows(IllegalArgumentException::class.java) { BarcodePlane(data, 5, 1, 3, 2, true) }
        assertThrows(IllegalArgumentException::class.java) { BarcodePlane(data, 2, 1, 3, 2, false) }
        assertThrows(IllegalArgumentException::class.java) { BarcodePlane(data, 4, 0, 2, 2, false) }
        assertEquals(1, data.position())
    }

    @Test fun matchesOnlyNewestStockWithCompatibleCode() {
        val food = Food(name = "Beans", barcode = "049000028911", createdAt = 2)
        val items = listOf(food.copy(shopping = true, createdAt = 3), food.copy(createdAt = 1), food)
        assertEquals(food, stockedProduct(items, "0049000028911"))
        assertEquals(food, stockedProduct(items, food.barcode))
        assertNull(stockedProduct(items, "49000028911"))
        assertNull(stockedProduct(items, "00049000028911"))
        assertNull(stockedProduct(items, ""))
    }
}
