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
import java.time.LocalDate
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WeekPlannerDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun shoppingInsightsTopUpSurvivesAnOwnerEditAndLostCloudReply() {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val day = LocalDate.now()
        val recipe = Recipe(title = "Biscuits", servings = 2, ingredients = listOf(
            Ingredient("Milk", 500.0, "ml"), Ingredient("Flour", 200.0, "g")))
        val stock = Food(name = "Milk", unit = "ml", quantity = 100.toBigDecimal())
        val open = Food(name = "Milk", unit = "ml", quantity = 150.toBigDecimal(), shopping = true)
        val cart = open.copy(id = newId(), quantity = 100.toBigDecimal(), checked = true)
        val zone = JSONObject().put("zoneName", source.zone).put("ownerRecordName", source.owner)
        val rows = listOf(CloudRecords.recipe(recipe), CloudRecords.meal(PlannedMeal(recipe.id, day)),
            CloudRecords.food(Food(name = TEST_MARKER)), CloudRecords.food(stock),
            CloudRecords.food(open), CloudRecords.food(cart))
            .associate { it.id to it.copy(tag = newId()) }.toMutableMap()
        var writes = 0
        // Exercise the real gateway, substituting only the browser transport.
        val transport = object : CloudTransport {
            override val environment = source.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", source.account)
                "shared/changes/zone" -> JSONObject().put("zones", JSONArray().put(
                    JSONObject().put("zoneID", zone).put("records", JSONArray(rows.values.map { it.wire() }))
                        .put("moreComing", false)))
                "shared/records/modify" -> {
                    assertEquals(1, ++writes)
                    assertTrue(body.getBoolean("atomic"))
                    val ops = body.getJSONArray("operations")
                    assertEquals(2, ops.length())
                    for (i in 0 until ops.length()) {
                        val op = ops.getJSONObject(i)
                        val wire = op.getJSONObject("record")
                        val id = wire.getString("recordName")
                        if (id == open.id) {
                            assertEquals("update", op.getString("operationType"))
                            assertEquals("owner-edit", wire.getString("recordChangeTag"))
                            val fields = wire.getJSONObject("fields")
                            assertEquals(setOf("quantity", "updatedAt"), fields.keys().asSequence().toSet())
                            assertEquals(300, fields.getJSONObject("quantity").getInt("value"))
                            rows[id] = CloudRecords.food(open.copy(quantity = 300.toBigDecimal(), note = "Whole")).copy(tag = newId())
                        } else {
                            assertEquals("create", op.getString("operationType"))
                            val item = CloudRecords.fromWire(wire)
                            assertEquals(CloudType.ShoppingItem, item.type)
                            assertEquals("meal-plan", item.string("sourceRaw"))
                            assertEquals("Flour", item.string("name"))
                            assertEquals(200, item.number("quantity")?.toInt())
                            assertNull(rows.put(id, item.copy(tag = newId())))
                        }
                    }
                    throw IOException("Lost response after commit")
                }
                else -> error("Unexpected request $path")
            }
        }
        FixtureApplication(ui.activity.application, source).use { app ->
            val rules = Placement(app.assets)
            fun sync(db: KitchenStore) = CloudSync(db, rules).sync(CloudKitGateway(source, transport))
            KitchenStore(app, source).use { assertEquals(0, sync(it)) }
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models) }
            var visible by mutableStateOf(true)
            try {
                ui.setContent {
                    val state by kitchen.state.collectAsState()
                    MaterialTheme(colorScheme = kitchenColors()) {
                        if (visible && state.placement != null)
                            ShoppingInsights(ShoppingList(state.items), state, kitchen, day, null, CookLayout.Single, false, {}, {})
                    }
                }
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
                ui.onNodeWithText("Add 2 missing for the week").performScrollTo().performClick()
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
                ui.onNodeWithText("Everything for the week is on your list.").performScrollTo().assertIsDisplayed()
                assertEquals(2, kitchen.state.value.pending)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            rows[open.id] = CloudRecords.food(open.copy(note = "Whole")).copy(tag = "owner-edit")
            KitchenStore(app, source).use { db ->
                val failure = assertThrows(IOException::class.java) { sync(db) }
                assertEquals("Lost response after commit", failure.message)
                assertTrue(CloudSync(db, rules).awaitingReceipt())
            }
            KitchenStore(app, source).use { db ->
                assertEquals(0, sync(db))
                val groceries = ShoppingList(db.items())
                assertEquals(3, groceries.all.size)
                assertEquals("Whole", groceries.open.single { it.id == open.id }.note)
                assertEquals("300 ml", groceries.open.single { it.id == open.id }.amount)
                assertEquals("100 ml", groceries.cart.single().amount)
                assertEquals("200 g", groceries.open.single { it.name == "Flour" }.amount)
                assertEquals(WeekShopResult(0, 0), db.addWeek(MealPlanner.start(day), rules))
                assertEquals(0, CloudSync(db, rules).pending())
                assertFalse(CloudSync(db, rules).awaitingReceipt())
                assertEquals(1, writes)
            }
        }
    }

    @Test fun pickEditShopAndReopenWithPurchasesAndNotesIntact() {
        val base = ui.activity.application
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val day = MealPlanner.start(LocalDate.now())
        val recipe = Recipe(title = "Crème pancakes", servings = 2, favorited = true, ingredients = listOf(
            Ingredient("Milk", 200.0, "ml"), Ingredient("Flour", 100.0, "g"),
            Ingredient("Carrot", 1.0), Ingredient("Lemon", 1.0), Ingredient("Sugar", 30.0, "g")))
        val stock = Food(name = "Milk", quantity = 100.toBigDecimal(), unit = "ml")
        val cart = Food(name = "Milk", quantity = 50.toBigDecimal(), unit = "ml", shopping = true, checked = true)
        val milk = Food(name = "Milk", quantity = 100.toBigDecimal(), unit = "ml", shopping = true, note = "Whole")
        val flour = Food(name = "Flour", shopping = true, unspecified = true)
        val carrots = Food(name = "Carrots", unit = "g", quantity = 500.toBigDecimal(), shopping = true, note = "Organic")
        val lemons = Food(name = "Lemons", unit = "", quantity = 2.toBigDecimal(), shopping = true)
        val models = ViewModelStore()
        val current = mutableStateOf<Kitchen?>(null)
        fun state() = requireNotNull(current.value).state.value
        fun ready() {
            ui.waitUntil(12_000) {
                ui.waitForIdle()
                val state = state()
                check(!state.error)
                state.placement != null && !state.busy
            }
            assertEquals(source.database, state().selected)
        }
        fun stop() {
            ui.runOnIdle { current.value = null }
            ui.runOnIdle { models.clear() }
        }
        fun capture(name: String) {
            if (InstrumentationRegistry.getArguments().getString("captureWeek") != "true") return
            val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
            File(base.cacheDir, "week-fixture-$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).assertIsEnabled().performClick()
        FixtureApplication(base, source).use { app ->
            fun open() {
                ui.runOnIdle { current.value = app.open(models) }
                ready()
            }
            try {
                KitchenStore(app, source).use { db ->
                    db.saveRecipe(recipe)
                    listOf(stock, cart, milk, flour, carrots, lemons).forEach(db::save)
                }
                ui.setContent {
                    MaterialTheme(colorScheme = kitchenColors()) {
                        current.value?.let { kitchen ->
                            val state by kitchen.state.collectAsState()
                            if (state.placement != null)
                                CookPlanner(state, LocalDate.now().atTime(18, 0), 3, kitchen, CookLayout.Single, false, {},
                                    true, {}, {}, null, {}, {}, {})
                        }
                    }
                }
                open()
                ui.onNodeWithText("No meals left to shop for").assertIsDisplayed()
                ui.onNodeWithContentDescription("Add meal for ${day.label()}").performClick()
                ui.onNodeWithText("Lunch").performClick()
                ui.onNodeWithText("Find a recipe").performTextInput("creme")
                ui.onNodeWithContentDescription("Favorite").assertExists()
                tap(recipe.title)
                ready()
                assertEquals(MealSlot.Lunch, state().meals.single().slot)
                ui.onNodeWithText("Edit meal").performScrollTo().performClick()
                repeat(2) { ui.onNodeWithContentDescription("Increase Servings").performClick() }
                ui.onNodeWithText("Meal notes").performTextInput("Bring fruit")
                tap("Save")
                ready()
                val planned = state().meals.single()
                assertEquals(4, planned.servings)
                assertEquals("Bring fruit", planned.note)
                val button = "Add 4 more to list"
                ui.onNodeWithText(button).performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("1 already on your list").assertIsDisplayed()
                capture("before")
                ui.runOnIdle { requireNotNull(current.value).undo.showButton(true) }
                val mealRow = ui.onNodeWithTag("agenda-${planned.id}")
                mealRow.performScrollTo().performTouchInput {
                    swipe(center, center.copy(x = width * .88f), 360)
                }
                ui.onNodeWithContentDescription("Cook ${recipe.title}").assertIsDisplayed()
                val close = ui.onNodeWithContentDescription("Close actions for ${recipe.title}")
                close.assertTextContains("Lunch · Serves 4").assertTextContains("Bring fruit")
                capture("cook")
                close.performTouchInput { click() }
                assertNull(state().session)
                mealRow.performTouchInput { swipe(center, center.copy(x = width * .12f), 360) }
                ui.onNodeWithContentDescription("Remove ${recipe.title}").assertIsDisplayed().performTouchInput { click() }
                ready()
                assertTrue(state().meals.isEmpty())
                tap("Undo")
                ready()
                assertEquals(planned, state().meals.single())
                ui.onNodeWithText(button).performScrollTo()
                tap(button)
                ready()
                val saved = state().items.associateBy { it.id }
                assertEquals(7, saved.size)
                assertEquals(stock, saved[stock.id])
                assertEquals(cart, saved[cart.id])
                assertEquals(lemons, saved[lemons.id])
                assertEquals("250 ml", saved[milk.id]!!.amount)
                assertEquals("Whole", saved[milk.id]!!.note)
                assertEquals("200 g", saved[flour.id]!!.amount)
                assertEquals("Organic; plus 2 for planned meals", saved[carrots.id]!!.note)
                assertEquals("60 g", saved.values.single { it.source == "meal-plan" }.amount)
                val done = "Everything for the week is on your list"
                ui.onNodeWithText(done).assertIsDisplayed()
                ui.onNodeWithText(button).assertDoesNotExist()
                stop()
                open()
                assertEquals(planned, state().meals.single())
                assertEquals(saved, state().items.associateBy { it.id })
                ui.onNodeWithText(done).assertIsDisplayed()
                capture("covered")
                tap("Grid")
                ui.onNodeWithText(done).assertIsDisplayed()
                ui.onNodeWithText("1 of 21 meals").assertIsDisplayed()
                ui.onNodeWithContentDescription("Next week").performClick()
                ui.onNodeWithText("0 of 21 meals").assertIsDisplayed()
                ui.onNodeWithContentDescription("Previous week").performClick()
                ui.onNodeWithText(done).assertIsDisplayed()
                tap("List")
                ui.onNodeWithText("Edit meal").performScrollTo().performClick()
                ui.onNodeWithText("Mark cooked without using stock").performScrollTo().performClick()
                ready()
                ui.onNodeWithText("No meals left to shop for").assertExists()
                assertNotNull(state().meals.single().cookedAt)
                mealRow.performScrollTo().performTouchInput { swipeRight() }
                ui.onNodeWithContentDescription("Cook ${recipe.title}").assertDoesNotExist()
                assertNull(state().session)
                assertEquals(saved, state().items.associateBy { it.id })
            } finally {
                stop()
            }
        }
    }
}
