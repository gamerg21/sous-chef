package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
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
class MealEditDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun reviewOwnerMoveRescalePausedCookAndRecoverOfflineNoteAfterLostReply() {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val today = LocalDate.now()
        val recipe = Recipe(title = "Lemon rice", servings = 2, ingredients = listOf(Ingredient("Rice", 100.0, "g")))
        val line = Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g")
        val meal = PlannedMeal(recipe.id, MealPlanner.start(today), servings = 2)
        val timer = CookTimer("Rest", 1200)
        val pause = CookSession(recipe.id, 1.0, showing = false, timers = listOf(timer), mealId = meal.id)
        val rows = listOf(CloudRecords.recipe(recipe), CloudRecords.food(line), CloudRecords.meal(meal))
            .associate { it.id to it.copy(tag = newId()) }.toMutableMap()
        var writes = 0
        val gateway = object : CloudGateway {
            override val key = source
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++writes)
                val op = operations.single()
                assertEquals("update", op.kind)
                assertEquals(meal.id, op.record.id)
                assertEquals("owner", op.record.tag)
                assertEquals(setOf("note", "updatedAt"), op.keys)
                rows[meal.id] = op.record.copy(tag = "saved")
                throw IOException("Lost receipt")
            }
        }
        val host = ui.activity
        FixtureApplication(host.application, source).use { app ->
            val placement = Placement(app.assets)
            fun sync(db: KitchenStore) = CloudSync(db, placement).sync(gateway)
            KitchenStore(app, source).use { db ->
                assertEquals(0, sync(db))
                db.updateSession(pause)
            }
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models) }
            var visible by mutableStateOf(true)
            fun await(text: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            try {
                ui.setContent {
                    val state by kitchen.state.collectAsState()
                    MaterialTheme(colorScheme = kitchenColors()) {
                        if (visible && state.placement != null)
                            CookPlanner(state, today.atTime(18, 0), 3, kitchen, CookLayout.Single, false, {},
                                true, {}, {}, null, {}, {}, {})
                    }
                }
                await("Edit meal")
                ui.onNodeWithText("Edit meal").performScrollTo().performClick()
                ui.onNodeWithText("Lunch").performScrollTo().performClick()
                ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("Pack a lemon")
                if (InstrumentationRegistry.getArguments().getString("captureMeal") == "true") {
                    val image = ui.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "meal-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }

                val moved = meal.copy(slot = MealSlot.Breakfast, servings = 4, updatedAt = meal.updatedAt + 1)
                rows[meal.id] = CloudRecords.meal(moved).copy(tag = "owner")
                KitchenStore(app, source).use { db -> assertEquals(0, sync(db)) }
                ui.onNodeWithText("Save").performClick()
                await("Review changes")
                assertEquals(moved, kitchen.state.value.meals.single())
                assertEquals(0, kitchen.state.value.pending)
                ui.onNodeWithText("Use household changes").performScrollTo().performClick()
                await("Pack a lemon")
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy && !kitchen.mealEditorOpen.value }
                val saved = kitchen.state.value.meals.single()
                assertEquals(moved.copy(note = "Pack a lemon", updatedAt = saved.updatedAt), saved)
                assertEquals(1, kitchen.state.value.pending)
                assertEquals(pause.copy(scale = 2.0), kitchen.state.value.session)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals("Pack a lemon", db.meals().single().note)
                assertThrows(IOException::class.java) { sync(db) }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(0, sync(db))
                assertEquals(1, writes)
                assertEquals(0, CloudSync(db, placement).pending())
                assertEquals(CloudRecords.toMeal(rows.getValue(meal.id)), db.meals().single())
                assertEquals(pause.copy(scale = 2.0), db.cookSession())
                assertEquals("500 g", db.items().single().amount)
            }
        }
        assertFalse(host.getDatabasePath(source.database).exists())
    }
}
