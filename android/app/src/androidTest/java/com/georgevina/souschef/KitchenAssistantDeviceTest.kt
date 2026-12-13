package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KitchenAssistantDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun searchSavedRecipesAndOpenPantrySuggestions() {
        val today = LocalDate.now()
        val soup = Recipe(title = "Fixture soup", ingredients = listOf(Ingredient("Carrots")))
        val pie = Recipe(title = "Fixture pie", tags = listOf("pâtisserie"))
        val state = KitchenState(items = listOf(Food(name = "Carrots", expires = today)), recipes = listOf(soup, pie),
            plans = listOf(soup, pie).associate { it.id to CookingPlan(emptyList(), emptyList(), emptyList(), 1) })
        val opened = mutableListOf<Recipe>()
        ui.setContent {
            MaterialTheme {
                KitchenAssistantScreen(state, today, { _, _, _ -> fail("Search must not write") }, {}, { opened.add(it) })
            }
        }
        ui.onNodeWithText("Find recipe").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("patisserie")
        ui.onNodeWithText("Fixture soup", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Fixture pie · Ready now").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(listOf(pie), opened) }
        ui.onNodeWithText("What can I cook?").performScrollTo().performClick()
        ui.onNodeWithText("Fixture soup · Ready now").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(listOf(pie, soup), opened) }
    }

    @Test fun offlineReviewCancelCheckRefillAndReopen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val rules = Placement(app.assets)
        val today = LocalDate.now()
        val milk = Food(name = "Whole milk", place = Place.Fridge, expires = today.plusDays(1), brand = "Fixture")
        check(!app.getDatabasePath(key.database).exists())
        fun tap(label: String) {
            val node = ui.onNodeWithText(label)
            if (!node.isDisplayed()) node.performScrollTo()
            node.assertIsDisplayed().performClick()
        }
        // The keyboard can still be receding when the new LazyColumn
        // appears. Scroll to the result even when it is not composed yet.
        fun reveal(label: String, substring: Boolean = false) {
            val result = hasText(label, substring = substring)
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(result)
            ui.onNode(result).assertIsDisplayed()
        }
        fun enter(text: String) = ui.onNode(hasSetTextAction()).performTextReplacement(text)
        try {
            KitchenStore(app, key).use { db ->
                assertEquals(app.getDatabasePath(key.database).absolutePath, db.writableDatabase.path)
                db.save(milk)
                fun snapshot() = KitchenState(db.items(), placement = rules, selected = key.database,
                    pending = CloudSync(db, rules).pending())
                var state by mutableStateOf(snapshot())
                ui.setContent {
                    MaterialTheme {
                        KitchenAssistantScreen(state, today, { review, success, _ ->
                            db.applyAction(review, rules, today)
                            state = snapshot()
                            success()
                        }, {}, {})
                    }
                }
                tap("On hand")
                tap("Fridge")
                ui.onNodeWithText("Whole milk ·", substring = true).assertExists()
                tap("Use soon")
                ui.onNodeWithText("Whole milk ·", substring = true).assertExists()
                tap("Add groceries")
                enter("Bread, 2 L Whole milk and mac and cheese, bread")
                tap("Review")
                reveal("Already listed")
                tap("Edit")
                ui.runOnIdle { assertEquals(listOf(milk), db.items()) }
                tap("Review")
                tap("Confirm changes")
                ui.runOnIdle { assertEquals(3, ShoppingList(state.items).open.size) }
                tap("Check off")
                enter("bread")
                tap("Review")
                tap("Confirm changes")
                ui.runOnIdle { assertEquals("Bread", ShoppingList(state.items).cart.single().name) }
                tap("Ran out")
                enter("milk")
                tap("Review")
                reveal("Mark used up")
                reveal("Already listed")
                tap("Confirm changes")
                tap("Shopping list")
                reveal("mac and cheese ·", substring = true)
                ui.runOnIdle { assertEquals(5, state.pending) }
            }
            KitchenStore(app, key).use { db ->
                val rows = db.items()
                val stock = rows.single { !it.shopping }
                assertTrue(stock.out)
                assertEquals(milk.id, stock.id)
                assertEquals(milk.brand, stock.brand)
                assertNull(stock.expires)
                assertFalse(db.outcomes().single().wasted)
                assertEquals(listOf("Whole milk", "mac and cheese"), ShoppingList(rows).open.map { it.name })
                assertEquals(5, CloudSync(db, rules).pending())
                val records = mutableMapOf<String, CloudRecord>()
                val gateway = object : CloudGateway {
                    override val key = key
                    override fun snapshot() = records.toMap()
                    override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                        for (op in operations) {
                            assertEquals("create", op.kind)
                            assertNull(records.put(op.record.id, op.record.copy(tag = newId())))
                        }
                        return snapshot()
                    }
                }
                CloudSync(db, rules).sync(gateway)
                assertEquals(5, records.size)
                assertEquals(0, CloudSync(db, rules).pending())
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }
}
