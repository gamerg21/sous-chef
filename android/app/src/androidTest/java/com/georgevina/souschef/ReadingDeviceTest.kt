package com.georgevina.souschef

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.test.StandardTestDispatcher
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Use the debug image generator, production OCR and an isolated offline
// database. Never select a real household or open the camera or gallery.
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class ReadingDeviceTest {
    // Resume effects on the Compose test clock after background reads.
    // An unconfined continuation can race dialog changes and activity disposal.
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val live = InstrumentationRegistry.getArguments().getString("liveReading") == "true"
    private val model = if (live) GeminiNano else object : DeviceModel {
        override suspend fun status() = ModelStatus.Available
        override suspend fun download(progress: (Long) -> Unit) = error("Unexpected download")
        override suspend fun generate(prompt: String, tokens: Int): String {
            val lines = JSONObject(prompt.substringAfter("Printed lines: "))
            fun find(word: String) = (1..lines.length()).firstOrNull {
                lines.getString(it.toString()).contains(word, ignoreCase = true)
            } ?: 0
            if (prompt.startsWith("Identify a food package")) {
                val nutrients = listOf("Calories", "Protein", "Sodium").map(::find).filter { it > 0 }
                return """{"name":"Rolled oats","brand":"Pixel Test Oats","category":"Grains & Rice",
                    "net":${find("Net weight")},"storage":${find("cool dry")},"serving":${find("Serving size")},
                    "nutrition":$nutrients}"""
            }
            return """{"title":${find("Lemon Toast")},"summary":[],
                "ingredients":[[${find("slices bread")}],[${find("butter")}],[${find("1 lemon")}]],
                "steps":[[${find("3 minutes")}],[${find("Spread")}],[${find("Sprinkle")}]]}"""
        }
    }

    private fun node(text: String, partial: Boolean = false): SemanticsNodeInteraction {
        ui.waitUntil(if (live) 60_000 else 20_000) { ui.onAllNodesWithText(text, substring = partial).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(text, substring = partial)
    }

    private fun tap(text: String) = node(text).assertIsEnabled().performClick()

    private lateinit var clearInput: () -> Unit

    private fun openScanner() {
        // Finish text entry before scrolling. Compose can be idle while
        // the system keyboard is still changing the editor's viewport.
        ui.runOnIdle { clearInput() }
        val decor = ui.activity.window.decorView
        ui.waitUntil(5_000) {
            ui.runOnUiThread {
                androidx.core.view.ViewCompat.getRootWindowInsets(decor)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) != true
            }
        }
        val scan = node("Scan label")
        scan.performScrollTo()
        ui.waitForIdle()
        scan.assertIsDisplayed().assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }

    private fun fixture(block: (Context, HouseholdKey, KitchenStore) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val tag = "read-${newId()}"
        val root = File(app.cacheDir, tag)
        check(root.mkdir())
        val context = object : ContextWrapper(ui.activity) {
            override fun getApplicationContext(): Context = this
            override fun checkPermission(permission: String, pid: Int, uid: Int) =
                if (permission == android.Manifest.permission.CAMERA) android.content.pm.PackageManager.PERMISSION_DENIED
                else super.checkPermission(permission, pid, uid)
            override fun getCacheDir(): File = root
            override fun getNoBackupFilesDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "device-intelligence") tag else name, mode)
        }
        try {
            KitchenStore(app, key).use { db -> block(context, key, db) }
            assertTrue(File(root, "recipe-pages").list().orEmpty().isEmpty())
        } finally {
            app.deleteDatabase(key.database)
            app.deleteSharedPreferences(tag)
            root.deleteRecursively()
        }
    }

    private fun render(context: Context, content: @Composable () -> Unit) {
        ui.setContent {
            CompositionLocalProvider(LocalContext provides context, LocalDeviceModel provides model) {
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                androidx.compose.runtime.SideEffect {
                    clearInput = { focus.clearFocus(force = true); keyboard?.hide() }
                }
                MaterialTheme { content() }
            }
        }
    }

    @Test fun readPackageReviewAndSaveWithoutOverwritingPriorNutrition() = fixture { context, key, db ->
        val existing = Food(name = "Rolled oats", nutritionJSON = """{"energyKcal":88}""")
        db.save(existing)
        val state = KitchenState(db.items(), placement = Placement(context.assets), selected = key.database)
        render(context) {
            FoodEditor(null, false, Place.Fridge, state, LocalDate.now(), false, {},
                { item, _, _ -> db.saveEdit(item) }, {}, {})
        }
        node("Notes").performScrollTo().performTextReplacement("Keep my note")
        openScanner()
        tap("Use test label")
        node("Page 1").assertExists()
        tap("Read label")
        ui.waitUntil(if (live) 60_000 else 20_000) {
            ui.onAllNodesWithText("Read with Gemini Nano").fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithText("Read from label text").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Read with Gemini Nano").assertExists()
        node("Use nutrition per 100 g").assertIsOn().performClick()
        node("Use nutrition per 100 g").assertIsOff().performClick()
        node("Calories 375 kcal", true).assertExists()
        tap("Use label")
        node("Rolled oats").assertExists()
        node("Fridge").assertIsSelected()
        node("Keep my note").assertExists()
        assertEquals(listOf(existing), db.items())
        tap("Save")
        ui.waitForIdle()
        KitchenStore(context, key).use { reopened ->
            assertEquals(existing, reopened.items().single { it.id == existing.id })
            val row = reopened.items().single { it.id != existing.id }
            assertEquals("500 g", row.amount)
            assertEquals("Rolled oats", row.name)
            assertEquals("Pixel Test Oats", row.brand)
            assertEquals("Grains & Rice", row.category)
            assertEquals(Place.Fridge, row.place)
            assertEquals("Keep my note", row.note)
            assertEquals(375.0, row.effectiveNutrition()[Nutrient.Energy])
            assertNull(row.nutritionJSON)
        }
    }

    @Test fun offlineCorrectionAndOptOutKeepManualEntries() = fixture { context, key, db ->
        context.intelligenceSettings().edit { putBoolean("enabled", false) }
        val state = KitchenState(placement = Placement(context.assets), selected = key.database)
        render(context) {
            FoodEditor(null, false, null, state, LocalDate.now(), false, {},
                { item, _, _ -> db.saveEdit(item) }, {}, {})
        }
        node("Food name").performTextReplacement("My oats")
        node("Quantity").performTextReplacement("2")
        openScanner()
        tap("Use test label")
        node("Page 1").assertExists()
        tap("Read label")
        node("Read from label text").assertExists()
        node("Calories 375 kcal", true).assertExists()
        val corrected = "Oat drink\nNet volume 500 ml\nServing size 200 ml\nCalories 90\nProtein 4g"
        node("Label text").performScrollTo().performTextReplacement(corrected)
        node("Calories 45 kcal", true).assertExists()
        node("Use nutrition per 100 ml").performScrollTo().assertIsOn().performClick()
        tap("Use label")
        node("My oats").assertExists()
        tap("Save")
        ui.waitForIdle()
        val item = db.items().single()
        assertEquals("My oats", item.name)
        assertEquals("2 each", item.amount)
        assertEquals(corrected, item.note)
        assertNull(item.foodFactsJSON)
        assertNull(item.nutritionJSON)
    }

    @Test fun scanTwoPagesReviewAndReopen() = fixture { context, key, db ->
        val state = KitchenState(placement = Placement(context.assets), selected = key.database)
        val history = IdeaHistory()
        render(context) {
            RecipeImportFlow(null, state, RecipeInput.Scan, history, null, {},
                save = { recipe, finish -> db.importRecipe(recipe, null); finish() })
        }
        for (index in 1..2) {
            tap("Use test page")
            node("Page $index").assertExists()
        }
        if (InstrumentationRegistry.getArguments().getString("captureScanStrip") == "true") {
            val image = ui.onRoot().captureToImage().asAndroidBitmap()
            File(ui.activity.cacheDir, "scan-strip.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        tap("Read recipe")
        node("Organized by Gemini Nano", true).assertExists()
        node("Review recipe").assertExists()
        assertTrue(db.recipes().isEmpty())
        tap("Save")
        ui.waitForIdle()
        KitchenStore(context, key).use { reopened ->
            val recipe = reopened.recipes().single()
            assertEquals("Pixel Lemon Toast", recipe.title)
            assertEquals(2, recipe.servings)
            assertEquals(recipe.ingredients.map { it.name }.toString(), 3, recipe.ingredients.size)
            assertEquals(2.0, recipe.ingredients.first().quantity)
            assertEquals(3, recipe.steps.size)
            assertTrue(recipe.steps.first().text.contains("3 minutes"))
        }
    }
}
