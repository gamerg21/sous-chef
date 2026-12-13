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
class ShoppingTripDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun reviewUsesTheOriginalListAndPutAwayMovesOnlyTheCart() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val stock = Food(name = "Existing stock", quantity = 3.toBigDecimal(), unit = "jar")
        val now = System.currentTimeMillis()
        fun grocery(name: String, count: Int, unit: String, aisle: String) =
            Food(name = name, quantity = count.toBigDecimal(), unit = unit, category = aisle, shopping = true)
        val groceries = listOf(
            grocery("Lemons", 3, "each", "Produce"),
            grocery("Thai basil", 1, "bunch", "Produce"),
            grocery("Red chili", 2, "each", "Produce"),
            grocery("Carrots", 500, "g", "Produce"),
            grocery("Greek yogurt", 500, "g", "Dairy"),
            grocery("Sourdough bread", 1, "each", "Bakery"),
            grocery("Sparkling water", 6, "each", "Beverages")
        ).mapIndexed { index, row -> row.copy(createdAt = now + index) }
        val extra = grocery("Another cook’s tea", 2, "box", "Beverages")
        val updated = groceries.first().copy(checked = true, note = "For dinner", quantity = 4.toBigDecimal())
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                db.save(stock)
                groceries.forEach(db::save)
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
                if (InstrumentationRegistry.getArguments().getString("captureShopping") != "true") return
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "shopping-fixture-$name.png").outputStream().use {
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
                fun actions() = ui.onNodeWithContentDescription("Shopping actions").performClick()
                fun tap(title: String) {
                    val node = ui.onNodeWithText(title)
                    if (!node.isDisplayed()) node.performScrollTo()
                    node.assertIsDisplayed().performClick()
                }
                fun saveElsewhere(row: Food) {
                    ui.runOnIdle { kitchen.save(row) }
                    ready()
                }
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Shopping, kitchen = source.database)) }
                ui.waitUntil(10_000) { ui.onAllNodesWithText("Lemons").fetchSemanticsNodes().isNotEmpty() }
                if (host.resources.configuration.screenHeightDp >= 850 && host.resources.configuration.fontScale <= 1f)
                    ui.onNodeWithText("Sparkling water").assertIsDisplayed()
                ui.onNodeWithText("Put away (0)").assertDoesNotExist()
                capture("open")
                ui.runOnIdle { kitchen.undo.showButton(true) }
                val lemons = ui.onNodeWithText("Lemons")
                fun reveal() {
                    lemons.performTouchInput { swipe(center, center.copy(x = width * .12f), 380) }
                    ui.waitForIdle()
                    ui.onNodeWithContentDescription("Delete Lemons").assertIsDisplayed()
                }
                lemons.performTouchInput {
                    down(center.copy(x = width * .95f))
                    moveTo(center.copy(x = width * .05f), 350)
                    cancel()
                }
                ready()
                ui.onNodeWithContentDescription("Delete Lemons").assertDoesNotExist()
                reveal()
                capture("delete")
                androidx.test.espresso.Espresso.pressBack()
                ui.onNodeWithContentDescription("Delete Lemons").assertDoesNotExist()
                assertEquals(7, ShoppingList(kitchen.state.value.items).all.size)
                reveal()
                ui.onNodeWithContentDescription("Delete Lemons").performTouchInput { click() }
                ready()
                assertEquals(groceries.drop(1), ShoppingList(kitchen.state.value.items).all)
                tap("Undo")
                ready()
                assertEquals(groceries, ShoppingList(kitchen.state.value.items).all)
                actions()
                tap("Select items")
                lemons.performTouchInput { swipeLeft() }
                ui.onNodeWithContentDescription("Delete Lemons").assertDoesNotExist()
                ui.onNodeWithContentDescription("Select Lemons").assertIsOff()
                tap("Done")
                ui.onNodeWithContentDescription("Bought Lemons").assertIsOff().performClick()
                ready()
                ui.onNodeWithText("1 of 7 bought").assertExists()
                capture("cart")
                actions()
                tap("Put purchases away")
                ui.onNodeWithText("Put away · 1").assertIsDisplayed()
                tap("Cancel")
                actions()
                tap("Clear list")
                ui.onNodeWithText("Clear all 7 items from your list?").assertIsDisplayed()
                saveElsewhere(extra)
                ui.onNodeWithText("Shopping list changed").assertIsDisplayed()
                ui.onNodeWithText("Clear list").assertDoesNotExist()
                tap("Back to list")
                assertEquals(8, ShoppingList(kitchen.state.value.items).all.size)
                actions()
                tap("Clear checked")
                saveElsewhere(updated)
                ui.onNodeWithText("Shopping list changed").assertIsDisplayed()
                tap("Back to list")
                ui.runOnIdle { large = true }
                ui.onNodeWithTag("shoppingList").performScrollToNode(hasText("For dinner"))
                ui.onNodeWithText("For dinner").assertIsDisplayed()
                val note = ui.onNodeWithText("For dinner", useUnmergedTree = true).getUnclippedBoundsInRoot()
                val count = ui.onNodeWithText("4", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("At large text the amount must fit below the note", count.top >= note.bottom)
                val checkout = "Put 1 away in the pantry"
                ui.onNodeWithTag("shoppingList").performScrollToNode(hasText(checkout))
                capture("large")
                ui.onNodeWithText(checkout).assertIsDisplayed().performClick()
                ui.onNodeWithText("Add to pantry").assertIsDisplayed().performClick()
                ready()
                ui.runOnIdle { large = false }
                ui.onNodeWithText("0 of 7 bought").assertExists()
                actions()
                ui.onNodeWithText("Put purchases away").performScrollTo().assertIsNotEnabled()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                val rows = db.items()
                assertEquals((groceries.drop(1) + extra).toSet(), ShoppingList(rows).all.toSet())
                assertTrue(stock in rows)
                val purchase = rows.single { !it.shopping && it != stock }
                assertEquals(updated.name, purchase.name)
                assertEquals(updated.note, purchase.note)
                assertEquals("4 each", purchase.amount)
                assertFalse(purchase.checked)
                assertTrue(CloudSync(db, Placement(app.assets)).pending() > 0)
            }
        }
        assertFalse(host.getDatabasePath(source.database).exists())
    }
}
