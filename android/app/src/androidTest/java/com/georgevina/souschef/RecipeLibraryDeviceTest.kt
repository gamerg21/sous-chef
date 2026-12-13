package com.georgevina.souschef

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeLibraryDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun searchFilterAndFavoriteStayWithTheOfflineRecipe() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val stock = Food(name = "Spinach", unit = "g", quantity = 200.toBigDecimal())
        val now = System.currentTimeMillis()
        fun dish(name: String, minutes: Int, favorite: Boolean, tags: List<String>, vararg ingredients: String) =
            Recipe(title = name, totalTimeMinutes = minutes, favorited = favorite, tags = tags,
                ingredients = ingredients.map { Ingredient(it, 10.0, "g") }, steps = listOf(RecipeStep("Mix and serve.")))
        val dessert = dish("Crème brûlée", 30, false, listOf("dessert"), "Sucre", "Café")
        val dishes = (listOf(
            dish("Garden salad", 10, false, listOf("lunch", "vegetarian", "quick"), "Carrot", "Lemon"),
            dish("Lemon herb roast", 90, false, listOf("dinner", "comfort food"), "Lemons"),
            dish("Spinach & parmesan omelette", 10, false, listOf("breakfast", "quick"), "Spinach"),
            dish("Fluffy pancakes", 25, false, listOf("sweet", "breakfast"), "Baking powder"),
            dish("Thai green curry", 30, true, listOf("spicy", "dinner"), "Thai basil", "Red chili"),
            dish("Penne all'arrabbiata", 20, true, listOf("dinner", "quick", "vegetarian"), "Spinach"),
            dessert, dish("Peach jam", 45, false, listOf("dessert"), "Pêche")
        ) + List(22) { Recipe(title = "Recipe $it") }).mapIndexed { index, recipe ->
            recipe.copy(createdAt = now - index * 1000L, updatedAt = now)
        }
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                db.save(stock)
                dishes.forEach(db::saveRecipe)
            }
            KitchenSelection(app).select(source)
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            var large by mutableStateOf(false)
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                !kitchen.state.value.busy && kitchen.state.value.selected == source.database
            }
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("captureLibrary") != "true") return
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "library-fixture-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            try {
                ui.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalContext provides context,
                        LocalDensity provides if (large) Density(density.density, 2f) else density) {
                        if (visible) SousChef(kitchen)
                    }
                }
                ready()
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Recipes, kitchen = source.database)) }
                ui.waitUntil(10_000) { ui.onAllNodesWithText("Garden salad").fetchSemanticsNodes().isNotEmpty() }
                capture("book")
                ui.onNodeWithContentDescription("Search recipes").performClick()
                val search = ui.onNodeWithTag("recipeSearch")
                search.assertIsFocused().performTextReplacement("cafe")
                ui.onNodeWithText(dessert.title).assertIsDisplayed()
                ui.onNodeWithText("Garden salad").assertDoesNotExist()
                ui.onNodeWithText(dessert.title).performTouchInput { longClick() }
                ui.onNodeWithText("Favorite").performClick()
                ready()
                ui.onNodeWithText("Favorites").performClick()
                ui.onNodeWithText(dessert.title).assertIsDisplayed().performClick()
                ui.onNodeWithContentDescription("Back to recipes").performClick()
                ui.onNodeWithText("Favorites").assertIsSelected()
                search.assertTextContains("cafe")
                ui.onNodeWithContentDescription("Clear search").performClick()
                ui.onNodeWithText("Thai green curry").assertIsDisplayed()
                ui.onNodeWithText("All").performClick()
                ui.onNodeWithTag("recipeGrid").performScrollToNode(hasText("Recipe 21"))
                capture("end")
                ui.onNodeWithText("Recipe 21").performClick()
                ui.onNodeWithContentDescription("Back to recipes").performClick()
                capture("return")
                ui.onNodeWithText("Recipe 21").assertIsDisplayed()
                search.assertIsNotFocused().performTextReplacement("recipe")
                ui.onNodeWithText("Recipe 0").assertIsDisplayed()
                search.performTextReplacement("creme")
                ui.runOnIdle { large = true }
                ui.onNodeWithText(dessert.title).assertIsDisplayed()
                capture("large")
                ui.onNodeWithContentDescription("Add recipe").performClick()
                ui.onNodeWithText("Paste recipe text").performScrollTo().performClick()
                ui.onNodeWithText("Recipe text").assertExists()
                ui.onNodeWithText("Cancel").performClick()
                ui.onNodeWithText(dessert.title).assertIsDisplayed()
                ui.onNodeWithContentDescription("Close recipe search").performClick()
                val readyFilter = ui.onNodeWithText("Ready to cook")
                readyFilter.performScrollTo().performClick()
                capture("ready")
                readyFilter.assertIsSelected().assertIsDisplayed()
                ui.onNodeWithText("Spinach & parmesan omelette").assertIsDisplayed()
                ui.onNodeWithText("Garden salad").assertDoesNotExist()
                readyFilter.performClick()
                capture("cleared")
                ui.onNodeWithText("All").assertIsSelected().assertIsDisplayed()
                ui.onNodeWithText("Garden salad").assertIsDisplayed()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(listOf(stock), db.items())
                val expected = dishes.map { if (it.id == dessert.id) it.copy(favorited = true) else it }
                assertEquals(expected, db.recipes().map { it.copy(updatedAt = now) })
            }
        }
    }
}
