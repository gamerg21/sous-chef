package com.georgevina.souschef

import androidx.activity.ComponentActivity
import android.content.ContextWrapper
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CookReviewDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun householdChangeDuringFinishNeedsFreshReviewBeforeOneOfflineDeduction() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val recipe = Recipe(title = "Rice bowl", servings = 2,
            ingredients = listOf(Ingredient("Rice", 100.0, "g"), Ingredient("Beans", 40.0, "g")),
            steps = listOf(RecipeStep("Simmer.")))
        val rice = Food(name = "Rice", unit = "g", quantity = 500.toBigDecimal())
        val meal = PlannedMeal(recipe.id, LocalDate.now(), servings = 2, note = "Dinner for two")
        val timer = CookTimer("Rest", 900)
        val active = CookSession(recipe.id, 1.0, page = 2, mealId = meal.id, timers = listOf(timer))
        val rows = listOf(CloudRecords.recipe(recipe), CloudRecords.food(rice), CloudRecords.meal(meal))
            .associate { it.id to it.copy(tag = newId()) }.toMutableMap()
        var writes = 0
        val household = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++writes)
                assertEquals(4, operations.size)
                assertEquals(setOf(CloudType.Recipe, CloudType.PlannedMeal, CloudType.PantryItem, CloudType.ShoppingItem),
                    operations.map { it.record.type }.toSet())
                for (op in operations) {
                    assertEquals(if (op.record.type == CloudType.ShoppingItem) "create" else "update", op.kind)
                    rows[op.record.id] = op.record.copy(tag = newId())
                }
                throw IOException("Reply lost")
            }
        }
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            val rules = Placement(app.assets)
            fun sync(db: KitchenStore) = CloudSync(db, rules).sync(household)
            KitchenStore(app, key).use { db ->
                assertEquals(0, sync(db))
                db.updateSession(active)
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(12_000) {
                ui.waitForIdle()
                check(!kitchen.state.value.error)
                !kitchen.state.value.busy && ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun update() {
                ui.onNodeWithText("Update my pantry").assertIsEnabled().performClick()
            }
            fun review() {
                await("Household update")
                assertEquals(0, kitchen.state.value.pending)
                assertNull(kitchen.state.value.meals.single().cookedAt)
                assertNull(kitchen.state.value.recipes.single().lastCookedAt)
                assertEquals(listOf(timer), kitchen.state.value.session!!.timers)
                assertEquals(0, writes)
                ui.onNodeWithText("OK").performClick()
                await("Update my pantry")
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                await("Update my pantry")
                ui.onNodeWithText("500 g → 400 g").performScrollTo().assertIsDisplayed()
                // Deliver a new snapshot while the old finish button is still visible.
                val moved = meal.copy(day = meal.day.plusDays(1), slot = MealSlot.Lunch,
                    note = "Packed lunch", updatedAt = meal.updatedAt + 1)
                rows[meal.id] = CloudRecords.meal(moved).copy(tag = newId())
                KitchenStore(app, key).use { assertEquals(0, sync(it)) }
                update()
                review()
                ui.onNodeWithText("${moved.day.label()} · Lunch").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText(moved.note).assertExists()
                rows[rice.id] = CloudRecords.food(rice.copy(quantity = 600.toBigDecimal())).copy(tag = newId())
                KitchenStore(app, key).use { assertEquals(0, sync(it)) }
                update()
                review()
                ui.onNodeWithText("600 g → 500 g").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureCookReview") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "cook-review.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                update()
                await("Your pantry is updated.")
                assertEquals(4, kitchen.state.value.pending)
                assertEquals(1, kitchen.state.value.session!!.added)
                ui.onNodeWithText("Finish").performClick()
                ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session == null }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertNull(db.cookSession())
                assertEquals(500, db.items().single { !it.shopping }.quantity.toInt())
                assertEquals("40 g", db.items().single { it.shopping }.amount)
                assertNotNull(db.meals().single().cookedAt)
                assertEquals(db.meals().single().cookedAt, db.recipes().single().lastCookedAt)
                assertThrows(IOException::class.java) { sync(db) }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(0, sync(db))
                assertEquals(1, writes)
                assertEquals(0, CloudSync(db, rules).pending())
                assertEquals("500 g", db.items().single { !it.shopping }.amount)
                assertEquals(1, db.items().count { it.shopping })
                assertEquals("Packed lunch", db.meals().single().note)
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
