package com.georgevina.souschef

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import java.time.LocalDate
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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

    @Test fun pantryCoverageAndPeriodFollowTheRecipeThroughStockEdits() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val stock = listOf(Food(name = "Pears", expires = today.plusDays(1)),
            Food(name = "Bread", quantity = 4.toBigDecimal()))
        val pears = Recipe(title = "Roasted pears with cinnamon and toasted almonds", createdAt = now,
            lastCookedAt = now, tags = listOf("Dessert"), totalTimeMinutes = 20,
            ingredients = listOf(Ingredient("Pears", 120.0, "g")))
        val toast = Recipe(title = "Toast", createdAt = now - 1000, totalTimeMinutes = 5,
            ingredients = listOf(Ingredient("Bread", 2.0, "each")), tags = listOf("Breakfast"))
        val soup = Recipe(title = "Leek soup", createdAt = now - 2000, favorited = true,
            ingredients = listOf(Ingredient("Leeks", 1.0, "each"), Ingredient("Milk", 200.0, "ml")))
        val recipes = listOf(pears, toast, soup, Recipe(title = "Oats", createdAt = now - 3000),
            Recipe(title = "Banana bread", createdAt = now - 4000, tags = listOf("Dessert")),
            Recipe(title = "Curry", createdAt = now - 40L * 86400000))
        val meals = listOf(PlannedMeal(pears.id, today, cookedAt = now), PlannedMeal(pears.id, today.plusDays(1)),
            PlannedMeal(toast.id, today.plusDays(2))) + (10..12).map { PlannedMeal(soup.id, today.minusDays(it.toLong())) }
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                stock.forEach(db::save)
                recipes.forEach(db::saveRecipe)
                meals.forEach(db::saveMeal)
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            var wide by mutableStateOf(false)
            var large by mutableStateOf(false)
            fun sheet() {
                ui.onNodeWithContentDescription("At a glance").performClick()
                ui.onNode(isDialog()).assertIsDisplayed()
            }
            fun card(recipe: Recipe) = ui.onNodeWithTag("recipeCard-${recipe.id}")
            fun capture(name: String, dialog: Boolean = true) {
                if (InstrumentationRegistry.getArguments().getString("captureLibrary") != "true") return
                val bitmap = (if (dialog) ui.onNode(isDialog()) else ui.onRoot()).captureToImage().asAndroidBitmap()
                File(host.cacheDir, "library-fixture-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            try {
                ui.setContent {
                    val base = LocalDensity.current
                    val density = when {
                        wide -> Density(LocalWindowInfo.current.containerSize.width / 820f)
                        large -> Density(base.density, 2f)
                        else -> base
                    }
                    CompositionLocalProvider(LocalContext provides context, LocalDensity provides density) {
                        if (visible) SousChef(kitchen)
                    }
                }
                ui.waitUntil(10_000) {
                    ui.waitForIdle()
                    !kitchen.state.value.busy && kitchen.state.value.selected == source.database
                }
                sheet()
                ui.onNodeWithText("Check amounts for 1 recipe.").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Done").performClick()
                ui.onNodeWithText("Recipes").performClick()
                sheet()
                val ready = ui.onNodeWithText("recipes ready to cook")
                ready.assertTextContains("2").assertTextContains("Check amounts for 1 recipe.")
                val expiry = "use food expiring soon"
                val tile = ui.onNodeWithText(expiry).getUnclippedBoundsInRoot()
                val label = ui.onNodeWithText(expiry, useUnmergedTree = true)
                label.assertIsDisplayed().assertHeightIsAtLeast(16.dp)
                assertTrue(label.getUnclippedBoundsInRoot().bottom <= tile.bottom)
                capture("insights")
                ready.performTouchInput { click() }
                card(pears).assertTextContains("Check amounts")
                card(toast).assertTextContains("Ready")
                card(soup).assertDoesNotExist()
                capture("coverage", false)
                card(pears).performClick()
                ui.onNodeWithText("Pears · Check 120 g against the pantry units manually.").performScrollTo().assertIsDisplayed()
                ui.onNodeWithContentDescription("Back to recipes").performClick()
                sheet()
                ready.assertIsSelected()
                ui.onNodeWithText("use food expiring soon").assertTextContains("1").performScrollTo().performClick()
                card(pears).assertIsDisplayed()
                card(toast).assertDoesNotExist()
                sheet()
                ui.onNodeWithText("This month").performScrollTo().assertIsSelected()
                ui.onNodeWithText("Show all 3 popular").performScrollTo()
                ui.onNodeWithContentDescription("Rank 1, ${soup.title}, 3 times").assertTextContains(soup.title)
                capture("popular")
                ui.onNodeWithText("This week").performScrollTo().performClick()
                ui.onNodeWithContentDescription("Rank 1, ${pears.title}, 2 times").assertTextContains(pears.title)
                ui.onNodeWithText("Show all 2 popular").performScrollTo().performClick()
                card(soup).assertDoesNotExist()
                card(pears).assertIsDisplayed()
                ui.runOnIdle { wide = true }
                ui.onNodeWithText("This week").performScrollTo().assertIsSelected()
                ui.onNodeWithText("Showing popular recipes").performScrollTo().assertIsSelected()
                ui.onNodeWithContentDescription("Rank 2, Toast, once").performClick()
                ui.onNodeWithContentDescription("Back to recipes").assertExists()
                capture("beside", false)
                ui.onNodeWithText("almost there").performScrollTo().performClick()
                card(soup).assertIsDisplayed()
                card(pears).assertDoesNotExist()
                ui.runOnIdle { wide = false; large = true }
                ui.onNodeWithText("Almost there").assertIsSelected()
                sheet()
                ui.onNodeWithText("almost there").assertIsSelected()
                ui.onNodeWithContentDescription("Rank 1, ${pears.title}, 2 times").performScrollTo().assertIsDisplayed()
                capture("ranking-large")
                ui.onNodeWithText("Dessert · 2").performScrollTo().assertIsDisplayed()
                capture("tags-large")
                ui.onNodeWithText("Newly added").performScrollTo().assertTextContains("5").performClick()
                ui.onNodeWithText("Newly added").assertIsSelected()
                card(pears).assertIsDisplayed()
                ui.runOnIdle { large = false }
                ui.onNodeWithText("Cook").performClick()
                ui.onNodeWithTag("cookList").performScrollToNode(hasText("Check amounts for 1 recipe."))
                ui.onNodeWithTag("cookList").performScrollToNode(hasTestTag("planRecipe-${pears.id}"))
                ui.onNodeWithTag("planRecipe-${pears.id}").assertTextContains("Check amounts")
                fun weigh(grams: Int) {
                    ui.onNodeWithText("Pantry").performClick()
                    ui.onNodeWithTag("soon-${stock.first().id}").performClick()
                    ui.onNodeWithText("Quantity").performScrollTo().performTextReplacement(grams.toString())
                    ui.onNodeWithText("Unit").performScrollTo().performTextReplacement("g")
                    ui.onNodeWithText("Save").performClick()
                    ui.waitUntil(10_000) {
                        ui.waitForIdle()
                        !kitchen.state.value.busy && kitchen.state.value.items.contains(
                            stock.first().copy(quantity = grams.toBigDecimal(), unit = "g"))
                    }
                    ui.onNodeWithText("Recipes").performClick()
                }
                weigh(60)
                card(pears).assertTextContains("Need 1")
                sheet()
                ui.onNodeWithText("recipe ready to cook").assertTextContains("1")
                ui.onNodeWithText("almost there").assertTextContains("2")
                ui.onNodeWithText("Check amounts for 1 recipe.").assertDoesNotExist()
                ui.onNodeWithText("Done").performClick()
                weigh(150)
                card(pears).assertTextContains("Ready")
                sheet()
                ready.assertTextContains("2")
                ui.onNodeWithText("Check amounts for 1 recipe.").assertDoesNotExist()
                capture("weighed")
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(setOf(stock.first().copy(quantity = 150.toBigDecimal(), unit = "g"), stock.last()), db.items().toSet())
                assertEquals(recipes, db.recipes())
                assertEquals(meals.toSet(), db.meals().toSet())
            }
        }
    }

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
