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
import androidx.compose.ui.geometry.Offset
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeEditorDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun restoringSharedRecipeReviewSavesOneEditedCopyInTheSelectedKitchen() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val text = "Tea bread\nServes 3\nIngredients\n2 cups flour\nMethod\nMix flour.\nBake."
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            KitchenStore(app, key).use { assertTrue(it.enqueueRecipe(text)) }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val restore = StateRestorationTester(ui)
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(10_000) {
                ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            try {
                restore.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                await("Review recipe")
                ui.onNodeWithText("Review recipe").performClick()
                await("2 cups flour")
                ui.onNodeWithText("Recipe title").performTextReplacement("Edited bread")
                restore.emulateSavedInstanceStateRestore()
                await("Edited bread")
                assertTrue(kitchen.state.value.recipes.isEmpty())
                assertNotNull(kitchen.state.value.sharedRecipe)
                ui.onNodeWithText("Save").performClick()
                ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("Bake.").assertExists()
                assertNull(kitchen.state.value.sharedRecipe)
                assertEquals(1, kitchen.state.value.pending)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertNull(db.nextImport())
                val saved = db.recipes().single()
                assertEquals("Edited bread", saved.title)
                assertEquals("Bake.", saved.steps.last().text)
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun reorderLinkAndSaveASeparateDraftAfterAnotherCookEdits() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val old = Recipe(title = "Morning rolls", ingredients = listOf(Ingredient("Flour", 3.0, "cups"),
            Ingredient("Egg", 1.0, "each"), Ingredient("Salt")),
            steps = listOf(RecipeStep("Knead"), RecipeStep("Rest"), RecipeStep("Bake")))
        val meal = PlannedMeal(old.id, LocalDate.now())
        val timer = CookTimer("Proof", 300, customStep = 1)
        val paused = CookSession(old.id, 1.0, page = 2, showing = false, mealId = meal.id, timers = listOf(timer))
        val household = old.copy(title = "Evening rolls", notes = "Other cook")
        FixtureApplication(host.application, key).use { app ->
            KitchenStore(app, key).use { db ->
                db.saveRecipeEdit(null, old)
                db.saveMeal(meal)
                db.updateSession(paused)
                repeat(20) { db.save(Food(name = "Jar $it")) }
                db.save(Food(name = "Bread flour"))
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun await(text: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy && kitchen.state.value.placement != null }
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Recipe, old.id, key.database)) }
                ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription("Recipe actions").performClick()
                ui.onNodeWithText("Edit").performClick()
                fun action(label: String) = ui.onNodeWithContentDescription(label).performScrollTo().performClick()
                fun moveFirstToLast(kind: String) {
                    val first = ui.onNodeWithContentDescription("Drag $kind 1")
                    val third = ui.onNodeWithContentDescription("Drag $kind 3").performScrollTo()
                    first.assertIsDisplayed()
                    val delta = third.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y
                    first.performTouchInput { swipe(center, center + Offset(0f, delta), 400) }
                }
                ui.onNodeWithText("cups Flour", substring = true).performScrollTo().performClick()
                action("Choose unit")
                ui.onNodeWithText("No unit").performClick()
                tap("Choose pantry item")
                ui.onNodeWithText("Search pantry").performTextReplacement("bread")
                ui.onNodeWithText("Bread flour").performClick()
                ui.onNodeWithText("Done").performClick()
                action("Reorder Ingredients")
                moveFirstToLast("ingredient")
                action("Finish reordering Ingredients")
                action("Reorder Steps")
                moveFirstToLast("step")
                action("Finish reordering Steps")
                ui.onNodeWithText("Step 3").assertTextContains("Knead")
                ui.onNodeWithText("Recipe title").performScrollTo().performTextReplacement("Weekend rolls")
                KitchenStore(app, key).use { it.saveRecipeEdit(old, household) }
                ui.onNodeWithText("Save").performClick()
                await("Recipe changed on another device")
                ui.onNodeWithText("Weekend rolls").performScrollTo()
                if (InstrumentationRegistry.getArguments().getString("captureRecipe") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "editor-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                ui.onNodeWithText("Save a copy").performClick()
                ui.onNodeWithText("Keep editing").performClick()
                assertEquals(listOf(household), kitchen.state.value.recipes)
                ui.onNodeWithText("Save a copy").performClick()
                ui.onNodeWithText("Copy title").performTextReplacement("Saturday rolls")
                ui.onNodeWithText("Save copy").performClick()
                ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(2, kitchen.state.value.recipes.size)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                val recipes = db.recipes()
                assertEquals(household, recipes.single { it.id == old.id })
                val copy = recipes.single { it.id != old.id }
                assertEquals("Saturday rolls", copy.title)
                assertEquals(listOf("Rest", "Bake", "Knead"), copy.steps.map { it.text })
                assertEquals(listOf("Egg", "Salt", "Flour"), copy.ingredients.map { it.name })
                assertEquals("Bread flour", copy.ingredients.last().mappingLabel)
                assertEquals("", copy.ingredients.last().unit)
                assertTrue(copy.steps.none { row -> old.steps.any { row.id == it.id } })
                assertTrue(copy.ingredients.none { row -> old.ingredients.any { row.id == it.id } })
                assertEquals(meal, db.meals().single())
                assertEquals(paused, db.cookSession())
                assertEquals(copy, CloudRecords.toRecipe(CloudRecords.fromWire(CloudRecords.recipe(copy).wire())))
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
