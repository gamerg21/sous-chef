package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeShareDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun sharedLinksWaitForMealSaveAndOpenOnlyTheExistingHouseholdCopy() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val meal = Recipe(title = "Breakfast rolls")
        val saved = Recipe(title = "Plum pie", sourceURL = "https://example.org/pie?dish=1")
        val link = "http://www.example.org/pie/?dish=1&utm_source=mail#top"
        val second = "https://example.org/pie?dish=2"
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            KitchenStore(app, key).use { db ->
                val gateway = object : CloudGateway {
                    override val key = app.source
                    override fun snapshot() = listOf(meal, saved).associate {
                        it.id to CloudRecords.recipe(it).copy(tag = newId())
                    }
                    override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                        error("Unexpected household write")
                }
                assertEquals(0, CloudSync(db, Placement(app.assets)).sync(gateway))
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val restore = StateRestorationTester(ui)
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            try {
                restore.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                await("Recipes")
                ui.onNodeWithText("Recipes").performClick()
                await(meal.title)
                ui.onNodeWithText(meal.title).performClick()
                ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription("Recipe actions").performClick()
                ui.onNodeWithText("Add to Plan").performClick()
                await("Meal notes")
                ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("Saturday brunch")
                ui.runOnIdle {
                    assertTrue(kitchen.queueShare(link))
                    assertTrue(kitchen.queueShare("Dessert\n" + saved.sourceURL))
                    assertTrue(kitchen.queueShare(second))
                }
                ui.waitUntil(10_000) {
                    ui.waitForIdle()
                    kitchen.incomingRecipes.isEmpty() && kitchen.state.value.sharedRecipe?.text == link
                }
                restore.emulateSavedInstanceStateRestore()
                await("Saturday brunch")
                assertEquals(0, kitchen.state.value.pending)
                ui.onNodeWithText("Add meal").performClick()
                await(second)
                assertEquals("Saturday brunch", kitchen.state.value.meals.single().note)
                assertEquals(1, kitchen.state.value.pending)
                restore.emulateSavedInstanceStateRestore()
                await(second)
                if (InstrumentationRegistry.getArguments().getString("captureShare") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "share-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                ui.onNodeWithText("Dismiss").performClick()
                ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText(saved.title).assertExists()
                assertNull(kitchen.state.value.sharedRecipe)
                assertEquals(1, kitchen.state.value.pending)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertNull(db.nextImport())
                assertEquals(2, db.recipes().size)
                assertEquals(saved.sourceURL, db.storedRecipe(saved.id)?.sourceURL)
                assertEquals(meal.id, db.meals().single().recipeId)
                assertEquals("Saturday brunch", db.meals().single().note)
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
