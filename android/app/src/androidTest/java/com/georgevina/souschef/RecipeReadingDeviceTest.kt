package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeReadingDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun scaledShortagesAndPausedCookSurviveOfflineReopenAtDoubleTextSize() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val soup = Recipe(title = "Lemon and white bean soup", servings = 4, totalTimeMinutes = 35,
            ingredients = listOf(Ingredient("White beans", 400.0, "g"), Ingredient("Lemon", 1.0, "each"),
                Ingredient("Olive oil", 2.0, "tbsp")),
            steps = listOf(RecipeStep("Simmer the beans."), RecipeStep("Stir in lemon and serve.")))
        FixtureApplication(host.application, key).use { app ->
            KitchenStore(app, key).use { db ->
                db.saveRecipe(soup)
                db.save(Food(name = "White beans", quantity = 450.toBigDecimal(), unit = "g"))
                db.save(Food(name = "Lemon", quantity = 2.toBigDecimal(), unit = "each"))
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            var current by mutableStateOf<Kitchen?>(null)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun state() = requireNotNull(current).state.value
            fun ready() = ui.waitUntil(12_000) {
                ui.waitForIdle()
                check(!state().error)
                !state().busy && state().placement != null && state().selected == key.database
            }
            fun open() {
                ui.runOnIdle { current = app.open(models).also { it.setup.complete() } }
                ready()
                ui.runOnIdle { current!!.navigate(KitchenRequest(KitchenLink.Recipe, soup.id, key.database)) }
                ui.waitUntil(10_000) { ui.onAllNodesWithText("Edit").fetchSemanticsNodes().isNotEmpty() }
            }
            fun stop() {
                ui.runOnIdle { current = null }
                ui.runOnIdle { models.clear() }
            }
            fun tap(label: String) {
                ui.onNodeWithText(label).assertIsDisplayed().assertIsEnabled().performClick()
                ready()
            }
            fun checkList() {
                val shopping = state().items.filter { it.shopping }
                assertEquals(2, shopping.size)
                assertEquals("50 g", shopping.single { it.name == "White beans" }.amount)
                assertEquals(2.5, shopping.single { it.name == "Olive oil" }.quantity.toDouble(), 0.0)
                assertEquals("450 g", state().items.single { !it.shopping && it.name == "White beans" }.amount)
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context,
                        LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        current?.let { SousChef(it) }
                    }
                }
                open()
                ui.onNodeWithText("You have 2 of 3 ingredients.").performScrollTo().assertIsDisplayed()
                ui.onNodeWithContentDescription("Increase portions").performScrollTo().performClick()
                ui.onNodeWithText("5 servings").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Serves 4").assertDoesNotExist()
                ui.onNodeWithText("Need · 50 g").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureReading") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "reading-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                repeat(2) {
                    ui.onNodeWithText("Add missing to shopping").performScrollTo()
                    tap("Add missing to shopping")
                    checkList()
                }
                ui.onNodeWithText("Delete recipe").performScrollTo().assertIsDisplayed()
                tap("Start cooking")
                assertEquals(1.25, state().session!!.scale, 0.0)
                ui.onNodeWithText("500 g White beans").performScrollTo()
                tap("500 g White beans")
                tap("Next")
                ui.onNodeWithContentDescription("Close").performClick()
                ready()
                assertFalse(state().session!!.showing)
                stop()
                open()
                checkList()
                tap("Resume cooking")
                assertEquals(1.25, state().session!!.scale, 0.0)
                assertEquals(1, state().session!!.page)
                assertEquals(setOf(soup.ingredients.first().id), state().session!!.gathered)
                ui.onNodeWithText("Simmer the beans.").performScrollTo().assertIsDisplayed()
            } finally {
                stop()
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
