package com.georgevina.souschef

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap

// Allows device testing without granting access to a tester's personal media.
@Composable
internal fun SamplePhoto(importPhoto: (() -> ByteArray) -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem({ Text("Use test image") }, onClick = {
        importPhoto { PhotoCodec.encode(requireNotNull(context.getDrawable(R.drawable.sous_chef)).toBitmap(800, 800)) }
    })
}

@Composable
internal fun SampleScan(index: Int, product: Boolean, add: (() -> ByteArray) -> Unit) {
    DropdownMenuItem({ Text(if (product) "Use test label" else "Use test page") }, onClick = {
        add {
            val bitmap = androidx.core.graphics.createBitmap(1200, 1500)
            val page = android.graphics.Canvas(bitmap)
            page.drawColor(android.graphics.Color.WHITE)
            val font = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fun line(text: String, y: Int, size: Float = 48f) {
                font.textSize = size
                page.drawText(text, 100f, y.toFloat(), font)
            }
            if (product) {
                line("Pixel Test Oats", 200, 86f)
                line("Rolled oats", 400, 60f)
                line("Keep in a cool dry place", 510)
                line("Net weight 500 g", 640)
                line("Serving size 40 g", 780)
                line("Calories 150", 910)
                line("Protein 5 g", 1040)
                line("Sodium 80 mg", 1170)
            } else if (index == 0) {
                line("Pixel Lemon Toast", 200, 88f)
                line("Serves 2", 320)
                line("Ingredients", 480, 64f)
                line("2 slices bread", 590)
                line("1 tbsp butter", 685)
                line("1 lemon", 780)
            } else {
                line("Instructions", 220, 64f)
                line("1. Toast the bread for 3 minutes.", 350)
                line("2. Spread butter on both slices.", 450)
                line("3. Sprinkle the lemon zest on top.", 550)
            }
            try { PhotoCodec.encode(bitmap) } finally { bitmap.recycle() }
        }
    })
}

@Composable
internal fun SampleBarcode(add: (() -> ByteArray) -> Unit) {
    androidx.compose.material3.DropdownMenuItem({ androidx.compose.material3.Text("Use test barcode") }, {
        add {
            val matrix = com.google.zxing.oned.UPCAWriter().encode("049000028911",
                com.google.zxing.BarcodeFormat.UPC_A, 960, 320)
            val image = androidx.core.graphics.createBitmap(960, 320)
            image.setPixels(IntArray(960 * 320) { if (matrix[it % 960, it / 960]) android.graphics.Color.BLACK
                else android.graphics.Color.WHITE }, 0, 960, 0, 0, 960, 320)
            try { PhotoCodec.encode(image) } finally { image.recycle() }
        }
    })
}

@Composable
internal fun SampleLiveBarcode(read: (String) -> Unit) {
    androidx.compose.material3.TextButton({
        val rows = com.google.zxing.oned.EAN13Writer().encode("3017620422003",
            com.google.zxing.BarcodeFormat.EAN_13, 640, 240)
        val plane = java.nio.ByteBuffer.wrap(ByteArray(656 * 240) {
            if (it % 656 < 640 && rows[it % 656, it / 656]) 0 else -1
        })
        val frames = BarcodeFrames()
        frames.analyze(plane, 656, 1, 640, 240, 90, 0)
        frames.analyze(plane, 656, 1, 640, 240, 90, 125)?.let(read)
    }) { androidx.compose.material3.Text("Use test camera frames") }
}
