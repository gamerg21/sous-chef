package com.georgevina.souschef

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Explicit opt-in. The device runner drives the system UI and selects only
// the generated album. No enumeration or broad media permission is needed.
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class PhotoPickerDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun cookbookAndCoverSurviveDeletionOfTheOriginalPhotos() = checkPicker(pantry = false)

    @Test fun offlineBarcodeAndNutritionLabelStayInDraftUntilSave() = checkPicker(pantry = true)

    private fun checkPicker(pantry: Boolean) {
        val optIn = if (pantry) "pantryPicker" else "photoPicker"
        assumeTrue(InstrumentationRegistry.getArguments().getString(optIn) == "true")
        val host = ui.activity
        val resolver = host.contentResolver
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val album = "Toast" + kotlin.random.Random.nextInt(10_000_000, 100_000_000)
        val images = mutableListOf<Uri>()
        val taken = System.currentTimeMillis() - 60_000
        fun insert(index: Int) {
            val time = Date(taken - (1 - index) * 120_000L)
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "$album-$index.jpg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$album/")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }))
            images.add(uri)
            // Unique two-color footer lets an external runner locate only
            // these test thumbnails even if the system hides album names.
            val bytes = sampleScanImage(index, pantry) { canvas ->
                if (pantry && index == 1) {
                    canvas.drawColor(android.graphics.Color.WHITE)
                    val code = com.google.zxing.oned.UPCAWriter().encode("049000028911",
                        com.google.zxing.BarcodeFormat.UPC_A, 960, 320)
                    val ink = android.graphics.Paint().apply { color = android.graphics.Color.BLACK }
                    for (x in 0 until code.width) if (code[x, 0])
                        canvas.drawRect(120f + x, 500f, 121f + x, 1000f, ink)
                }
                val marker = album.removePrefix("Toast").toInt() * 2 + index
                val paint = android.graphics.Paint()
                for (bit in 0 until 28) {
                    val left = 96f + 36f * bit
                    paint.color = if (marker and (1 shl bit) != 0) 0xffe610c4.toInt() else 0xff00cc96.toInt()
                    canvas.drawRect(left, 1200f, left + 36f, 1310f, paint)
                }
            }
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            requireNotNull(resolver.openFileDescriptor(uri, "rw")).use { fd ->
                ExifInterface(fd.fileDescriptor).apply {
                    val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(time)
                    setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
                    setAttribute(ExifInterface.TAG_DATETIME, date)
                    setAttribute(ExifInterface.TAG_ARTIST, album)
                    saveAttributes()
                }
            }
            assertEquals(1, resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null))
        }
        fun removeImages() {
            val iterator = images.iterator()
            while (iterator.hasNext()) {
                val count = resolver.delete(iterator.next(), null, null)
                iterator.remove()
                assertEquals(1, count)
            }
        }
        fun await(label: String) = ui.waitUntil(25_000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        fun tap(label: String) {
            await(label)
            ui.onNodeWithText(label).assertIsEnabled().performClick()
        }
        fun pick(button: String, action: String, option: String? = null) {
            ui.onNodeWithText(button).performScrollTo().assertIsEnabled().performClick()
            if (option != null) tap(option)
            fun resumed() = ui.runOnUiThread {
                host.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED
            }
            ui.waitUntil(8_000) { !resumed() }
            InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                putString("stream", "\nPicker $action $album\n")
            })
            ui.waitUntil(120_000) { resumed() }
            ui.waitForIdle()
        }
        try {
            insert(1)
            insert(0)
            FixtureApplication(host.application, key).use { app ->
                val cache = File(app.noBackupFilesDir, "cache").apply { check(mkdir()) }
                val context = object : ContextWrapper(host) {
                    override fun getCacheDir() = cache
                    override fun getApplicationContext(): Context = this
                    override fun checkPermission(permission: String, pid: Int, uid: Int) =
                        if (permission == android.Manifest.permission.CAMERA) android.content.pm.PackageManager.PERMISSION_DENIED
                        else super.checkPermission(permission, pid, uid)
                    override fun getNoBackupFilesDir() = app.noBackupFilesDir
                    override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
                }
                context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
                ProductSettings(context).enabled = false
                val state = KitchenState(placement = Placement(app.assets), selected = key.database)
                val history = IdeaHistory()
                var visible by mutableStateOf(true)
                KitchenStore(app, key).use { db ->
                    try {
                        ui.setContent {
                            CompositionLocalProvider(LocalContext provides context, LocalPhotos provides db.photos) {
                                if (visible) MaterialTheme {
                                    if (pantry) FoodEditor(null, false, null, state, java.time.LocalDate.now(),
                                        false, { visible = false }, { item, _, _ ->
                                            db.saveEdit(item)
                                            visible = false
                                        }, {}, {})
                                    else RecipeImportFlow(null, state, RecipeInput.Scan, history, null,
                                        close = { visible = false }, save = { recipe, finish ->
                                            db.importRecipe(recipe, null)
                                            finish()
                                            visible = false
                                        })
                                }
                            }
                        }
                        if (pantry) {
                            await("Scan barcode")
                            pick("Scan barcode", "barcode", "Choose photo")
                            await("049000028911")
                            ui.onNodeWithText("Look up").assertDoesNotExist()
                            ui.onNodeWithText("Scan label").performScrollTo().performClick()
                            await("Photos")
                            pick("Photos", "label")
                            await("Page 1")
                            tap("Read label")
                            await("Read from label text")
                            ui.onNodeWithText("Calories 375 kcal", substring = true).assertExists()
                            assertTrue(db.items().isEmpty())
                            tap("Use label")
                            await("Pixel Test Oats")
                            assertTrue(db.items().isEmpty())
                        } else {
                            await("Photos")
                            pick("Photos", "cancel")
                            ui.onNodeWithText("Read recipe").assertIsNotEnabled()
                            assertTrue(db.recipes().isEmpty())
                            pick("Photos", "pages")
                            await("Page 2")
                            ui.onNodeWithText("Page 1").assertExists()
                            tap("Read recipe")
                            await("Recipe title")
                            ui.onNodeWithText("Pixel Lemon Toast").assertExists()
                            assertTrue(db.recipes().isEmpty())
                            pick("Add photo", "cover", "Choose photo")
                            await("Change photo")
                            pick("Change photo", "cancel", "Choose photo")
                            ui.onNodeWithText("Remove photo").assertExists()
                            assertTrue(db.recipes().isEmpty())
                        }
                        removeImages()
                        tap("Save")
                        ui.waitUntil(10_000) { !visible }
                        assertTrue(File(cache, "recipe-pages").listFiles().orEmpty().isEmpty())
                    } finally {
                        ui.runOnIdle { visible = false }
                        ui.waitForIdle()
                    }
                }
                KitchenStore(app, key).use { db ->
                    if (pantry) {
                        val food = db.items().single()
                        assertEquals("Pixel Test Oats", food.name)
                        assertEquals("049000028911", food.barcode)
                        assertEquals("500 g", food.amount)
                        assertEquals(375.0, food.effectiveNutrition()[Nutrient.Energy])
                        assertNull(food.photo)
                        assertTrue(db.recipes().isEmpty())
                    } else {
                        val recipe = db.recipes().single()
                        assertEquals("Pixel Lemon Toast", recipe.title)
                        assertEquals(2, recipe.servings)
                        assertEquals(3, recipe.ingredients.size)
                        assertEquals(3, recipe.steps.size)
                        assertTrue(recipe.steps.first().text.contains("3 minutes"))
                        val bytes = requireNotNull(db.photos.read(requireNotNull(recipe.photo)))
                        assertEquals(recipe.photo, photoDigest(bytes))
                        assertNull(ExifInterface(bytes.inputStream()).getAttribute(ExifInterface.TAG_ARTIST))
                        val bitmap = PhotoCodec.decode(bytes, 1600)
                        try {
                            assertEquals(1200, bitmap.width)
                            assertTrue(android.graphics.Color.green(bitmap.getPixel(114, 1215)) > 155)
                        } finally { bitmap.recycle() }
                    }
                    assertEquals(1, CloudSync(db, state.placement!!).pending())
                }
            }
            assertFalse(host.getDatabasePath(key.database).exists())
        } finally {
            removeImages()
        }
    }
}
