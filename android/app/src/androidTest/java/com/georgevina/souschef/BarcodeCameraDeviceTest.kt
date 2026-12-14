package com.georgevina.souschef

import android.content.ContextWrapper
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.media.ImageWriter
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.core.impl.TagBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.oned.EAN13Writer
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BarcodeCameraDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    // Send a real YUV buffer through Android's image queue. The middle of
    // the sensor sees a different package from the visible left-hand crop.
    private class Stream : AutoCloseable {
        val reader = ImageReader.newInstance(960, 720, ImageFormat.YUV_420_888, 2)
        val writer = ImageWriter.newInstance(reader.surface, 2)
        val target = EAN13Writer().encode("3017620422003", BarcodeFormat.EAN_13, 640, 1)
        val other = EAN13Writer().encode("4006381333931", BarcodeFormat.EAN_13, 640, 1)

        fun send(analyzer: BarcodeAnalyzer, crop: Rect = Rect(80, 40, 240, 680)) {
            val out = writer.dequeueInputImage()
            val luma = out.planes.first()
            val bytes = luma.buffer
            for (y in 0 until out.height) {
                val inside = y in 40 until 680
                val a = inside && target[y - 40, 0]
                val b = inside && other[y - 40, 0]
                for (x in 0 until out.width) {
                    val bar = (x in 80 until 240 && a) || (x in 400 until 560 && b)
                    bytes.put(y * luma.rowStride + x * luma.pixelStride, if (bar) 16 else -21)
                }
            }
            writer.queueInputImage(out)
            val frame = Frame(requireNotNull(reader.acquireNextImage()), crop)
            analyzer.analyze(frame)
            assertEquals(1, frame.closed)
        }

        override fun close() {
            writer.close()
            reader.close()
        }
    }

    private class Frame(val source: Image, var viewport: Rect) : ImageProxy {
        var closed = 0
        override fun close() { closed++; source.close() }
        override fun getCropRect() = viewport
        override fun setCropRect(rect: Rect?) { viewport = requireNotNull(rect) }
        override fun getFormat() = source.format
        override fun getHeight() = source.height
        override fun getWidth() = source.width
        @ExperimentalGetImage override fun getImage() = source
        override fun getPlanes() = source.planes.map { plane ->
            object : ImageProxy.PlaneProxy {
                override fun getRowStride() = plane.rowStride
                override fun getPixelStride() = plane.pixelStride
                override fun getBuffer() = plane.buffer
            } as ImageProxy.PlaneProxy
        }.toTypedArray()

        @android.annotation.SuppressLint("RestrictedApi")
        override fun getImageInfo(): ImageInfo = ImmutableImageInfo.create(TagBundle.emptyBundle(),
            source.timestamp, 90, Matrix().apply { setScale(.5f, .5f) })
    }

    @Test fun visiblePackageWinsAndHighlightTracksRotatedPreview() {
        var time = 0L
        val codes = mutableListOf<String>()
        var line by mutableStateOf<BarcodeLine?>(null)
        val analyzer = BarcodeAnalyzer(Executor { it.run() }, { line = it }, { codes.add(it) },
            { error("Unexpected camera failure") }, { time })
        assertEquals(ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, analyzer.targetCoordinateSystem)
        val view = Matrix().apply {
            setScale(.5f, .5f)
            postRotate(90f)
            postTranslate(680f, -60f)
        }
        analyzer.updateTransform(view)
        view.reset()
        ui.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) { line?.let { BarcodeHighlight(it) } }
        }
        Stream().use { stream ->
            stream.send(analyzer)
            val hit = requireNotNull(line)
            assertEquals(100f, hit.y1, 1f)
            assertEquals(100f, hit.y2, 1f)
            assertEquals(320f, (hit.x1 + hit.x2) / 2f, 2f)
            val pixels = ui.onRoot().captureToImage().toPixelMap()
            assertTrue(pixels[320, 100].green > .85f)
            assertTrue(pixels[320, 45].green < .1f)
            time = 70
            stream.send(analyzer)
            assertTrue(codes.isEmpty())
            time = 120
            stream.send(analyzer)
            time = 260
            stream.send(analyzer)
            assertEquals(listOf("3017620422003"), codes)
        }
    }

    @Test fun offlineRescanRequiresSaveAndRefillsOnlyTheOriginalBatch() {
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val stock = Food(name = "Pear jam", quantity = java.math.BigDecimal.ZERO, unit = "jar",
            place = Place.Fridge, barcode = "3017620422003", note = "Keep chilled", brand = "Orchard")
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            ProductSettings(context).enabled = false
            var visible by mutableStateOf(true)
            KitchenStore(app, key).use { db ->
                db.save(stock)
                val state = KitchenState(items = db.items(), placement = Placement(app.assets), selected = key.database)
                try {
                    ui.setContent {
                        CompositionLocalProvider(LocalContext provides context) {
                            if (visible) MaterialTheme {
                                FoodEditor(null, false, null, state, java.time.LocalDate.now(), true,
                                    { visible = false }, { item, _, target ->
                                        assertEquals(stock.id, target?.id)
                                        db.saveEdit(item)
                                        visible = false
                                    }, {}, {})
                            }
                        }
                    }
                    for (action in listOf("Cancel", "Save")) {
                        ui.runOnIdle { visible = true }
                        ui.onNodeWithText("Scan & look up").assertDoesNotExist()
                        ui.onNodeWithText("Use test camera frames").performScrollTo().performClick()
                        ui.onNodeWithText("Refill Pear jam").performScrollTo().assertIsDisplayed()
                        ui.onNodeWithText(stock.barcode).assertExists()
                        ui.onNodeWithText(stock.brand).assertExists()
                        assertTrue(db.items().single().out)
                        ui.onNodeWithText(action).performClick()
                        ui.waitForIdle()
                        assertFalse(visible)
                        if (action == "Cancel") assertTrue(db.items().single().out)
                    }
                } finally {
                    ui.runOnIdle { visible = false }
                    ui.waitForIdle()
                }
            }
            KitchenStore(app, key).use { db ->
                val saved = db.items().single()
                assertEquals(stock.id, saved.id)
                assertEquals(stock.barcode, saved.barcode)
                assertEquals(stock.note, saved.note)
                assertEquals(stock.place, saved.place)
                assertEquals("1 jar", saved.amount)
            }
        }
    }

    @Test fun typedUpcRestoresTheRightOfflinePackageAndPreservesTheDraft() {
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val upc = "049000028911"
        val saved = Food(name = "Pear jam", brand = "Orchard", unit = "jar", place = Place.Fridge,
            quantity = java.math.BigDecimal.ZERO, barcode = upc, createdAt = 1,
            foodFactsJSON = """{"source":"package-scan","nutrition":{"proteinG":3}}""")
        val other = saved.copy(id = newId(), barcode = "96385074", createdAt = 2, brand = "Tree",
            foodFactsJSON = null, note = "Separate batch")
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            ProductSettings(context).enabled = false
            var visible by mutableStateOf(true)
            KitchenStore(app, key).use { db ->
                db.save(saved)
                db.save(other)
                val state = KitchenState(items = db.items(), placement = Placement(app.assets), selected = key.database)
                try {
                    ui.setContent {
                        CompositionLocalProvider(LocalContext provides context) {
                            if (visible) MaterialTheme {
                                FoodEditor(null, false, null, state, java.time.LocalDate.now(), false,
                                    { visible = false }, { item, _, target ->
                                        assertEquals(saved.id, target?.id)
                                        db.saveEdit(item)
                                        visible = false
                                    }, {}, {})
                            }
                        }
                    }
                    ui.onNodeWithText("Quantity").performTextReplacement("2")
                    ui.onNodeWithText("Quantity").performTextReplacement("1")
                    ui.onNodeWithText("Notes").performScrollTo().performTextReplacement("For Sunday")
                    val code = ui.onNodeWithText("Barcode (optional)")
                    code.performScrollTo().performTextReplacement("0$upc")
                    ui.onNodeWithText("Look up").assertDoesNotExist()
                    val use = ui.onNodeWithText("Use saved details for Pear jam").performScrollTo().assertIsDisplayed()
                    if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureBarcode") == "true") {
                        val image = ui.onRoot().captureToImage().asAndroidBitmap()
                        java.io.File(host.cacheDir, "barcode-fixture.png").outputStream().use {
                            check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    use.performClick()
                    ui.onNodeWithText("Orchard").assertExists()
                    code.performTextReplacement("0$upc")
                    ui.onNodeWithText("Orchard").assertExists()
                    ui.onNodeWithText("each").assertExists()
                    ui.onNodeWithText("For Sunday").assertExists()
                    assertTrue(db.items().all { it.out })
                    ui.onNodeWithText("Save").performClick()
                    ui.waitForIdle()
                    assertFalse(visible)
                } finally {
                    ui.runOnIdle { visible = false }
                    ui.waitForIdle()
                }
            }
            KitchenStore(app, key).use { db ->
                val rows = db.items()
                assertEquals(2, rows.size)
                assertEquals(other, rows.single { it.id == other.id })
                val row = rows.single { it.id == saved.id }
                assertEquals("0$upc", row.barcode)
                assertEquals(saved.foodFactsJSON, row.foodFactsJSON)
                assertNull(row.nutritionJSON)
                assertEquals("For Sunday", row.note)
                assertEquals("each", row.unit)
                assertEquals(1.0, row.quantity.toDouble(), 0.0)
                assertEquals(saved.place, row.place)
            }
        }
    }

    @Test fun stopDropsQueuedResultsAndABadCropFailsJustOnce() {
        var time = 0L
        val queue = mutableListOf<Runnable>()
        val events = mutableListOf<String>()
        fun session() = BarcodeAnalyzer(Executor { queue.add(it) }, { events.add("line") },
            { events.add(it) }, { events.add("failure") }, { time })
        Stream().use { stream ->
            val first = session()
            stream.send(first)
            time = 120
            stream.send(first)
            first.stop()
            queue.forEach { it.run() }
            assertTrue(events.isEmpty())
            queue.clear()
            val next = session()
            stream.send(next)
            queue.removeAt(0).run()
            assertEquals(listOf("line"), events)
            time = 240
            stream.send(next, Rect(0, 0, 961, 720))
            queue.removeAt(0).run()
            next.fail()
            time = 360
            stream.send(next)
            assertTrue(queue.isEmpty())
            assertEquals(listOf("line", "failure"), events)
        }
    }
}
