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
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShoppingTripDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun quickEntrySurvivesNavigationWriteFailureAndConcurrentShopping() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val request = "2 (14 oz) cans of **black beans** (low sodium)"
        val owner = Food(name = "Black beans", shopping = true, unit = "cans", createdAt = 1000,
            quantity = 1.toBigDecimal(), note = "For soup", category = "Other")
        val cart = owner.copy(id = newId(), checked = true)
        val otherUnit = owner.copy(id = newId(), unit = "g", quantity = 400.toBigDecimal())
        val remote = listOf(owner, cart, otherUnit).associate {
            it.id to CloudRecords.food(it).copy(tag = newId())
        }.toMutableMap()
        val gateway = object : CloudGateway {
            override val key = source
            override fun snapshot() = remote.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val change = operations.single()
                assertEquals("update", change.kind)
                assertEquals(owner.id, change.record.id)
                assertEquals(remote.getValue(owner.id).tag, change.record.tag)
                assertEquals(setOf("quantity"), change.keys)
                remote[owner.id] = change.record.copy(tag = newId())
                return snapshot()
            }
        }
        FixtureApplication(host.application, source).use { app ->
            // Hold the background reload after SQLite commits, before the
            // result can reach the previous composition.
            val gate = AtomicReference<CountDownLatch?>()
            val effects = KitchenEffects({}, {}, { gate.get()?.await(20, TimeUnit.SECONDS) }, {})
            val kitchen = ui.runOnIdle { app.open(models, effects).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                val s = kitchen.state.value
                !s.busy && !s.error && s.placement != null && s.selected == source.database
            }
            fun release() = gate.getAndSet(null)?.countDown()
            val field = ui.onNodeWithTag("shoppingQuickEntry")
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.onNodeWithText("Shopping").performClick()
                field.performClick().performTextReplacement(request)
                gate.set(CountDownLatch(1))
                field.performImeAction()
                field.assertIsFocused().assertTextContains("")
                assertTrue(kitchen.state.value.busy)
                ui.onNodeWithText("Pantry").performClick()
                field.assertDoesNotExist()
                release()
                ready()
                val added = kitchen.state.value.items.single()
                assertEquals("black beans", added.name)
                assertEquals("14 oz; low sodium", added.note)
                assertEquals("2 cans", added.shoppingAmount)
                // The saved row disappears into the older owner's request
                // before the tab returns. The receipt still clears its draft.
                KitchenStore(app, source).use { db ->
                    val sync = CloudSync(db, Placement(app.assets))
                    assertEquals(1, sync.pending())
                    assertEquals(1, sync.sync(gateway))
                    assertEquals(0, sync.pending())
                    assertEquals(0, sync.sync(gateway))
                    val items = db.items()
                    assertEquals(setOf(owner.id, cart.id, otherUnit.id), items.map { it.id }.toSet())
                    assertEquals("2 cans", items.single { it.id == owner.id }.shoppingAmount)
                    assertEquals(owner.note, items.single { it.id == owner.id }.note)
                    assertTrue(items.single { it.id == cart.id }.checked)
                    assertEquals("400 g", items.single { it.id == otherUnit.id }.shoppingAmount)
                }
                ui.runOnIdle { kitchen.reload() }
                ready()
                ui.onNodeWithText("Shopping").performClick()
                field.assertTextContains("")
                ui.onNodeWithText("Add").assertDoesNotExist()

                fun sql(command: String) = KitchenStore(app, source).use { it.writableDatabase.execSQL(command) }
                sql("CREATE TRIGGER fail_add BEFORE INSERT ON food BEGIN SELECT RAISE(ABORT, 'fixture'); END")
                val next = "For garnish: 2 tbsp parsley, finely chopped"
                field.performTextReplacement(next)
                ui.onNodeWithText("Add").performClick()
                ui.waitUntil(10_000) { kitchen.state.value.error }
                sql("DROP TRIGGER fail_add")
                ui.onNodeWithText("Reload kitchen").performClick()
                ready()
                field.assertTextContains(next)
                gate.set(CountDownLatch(1))
                ui.onNodeWithText("Add").performClick()
                field.assertIsFocused().assertTextContains("")
                field.performTextReplacement(next)
                assertTrue(kitchen.state.value.busy)
                release()
                ready()
                field.assertTextContains(next)
                field.performTextClearance()
                field.performImeAction()
                field.assertIsNotFocused()
                ui.waitForIdle()
                if (InstrumentationRegistry.getArguments().getString("captureQuick") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "quick-fixture.png").outputStream().use {
                        check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            } finally {
                release()
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(4, db.items().size)
                val parsley = db.items().single { it.name == "parsley" }
                assertEquals("2 tbsp", parsley.shoppingAmount)
                assertEquals("for garnish; finely chopped", parsley.note)
                assertEquals(1, CloudSync(db, Placement(app.assets)).pending())
            }
        }
    }

    @Test fun aisleFilteringAndWeekShoppingUpdateAllCardsAndRestoreFromDisk() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val milk = Food(name = "Milk", unit = "ml", quantity = 100.toBigDecimal())
        val cart = milk.copy(id = newId(), quantity = 200.toBigDecimal(), shopping = true, checked = true)
        val flour = Food(name = "Flour", quantity = 150.toBigDecimal(), unit = "g", shopping = true,
            category = "Grains & Rice", note = "Whole grain")
        val lemons = Food(name = "Lemons", shopping = true, category = "Produce", quantity = 2.toBigDecimal())
        val pears = Food(name = "Pears", shopping = true, category = "Produce")
        val pancakes = Recipe(title = "Lemon pancakes", ingredients = listOf(Ingredient("Milk", 300.0, "ml"),
            Ingredient("Flour", 250.0, "g"), Ingredient("Eggs", 2.0, "each"), Ingredient("Lemons", 1.0, "each")))
        val fruit = Recipe(title = "Fresh pear salad", ingredients = listOf(Ingredient("Pears", 120.0, "g")))
        val meal = PlannedMeal(pancakes.id, LocalDate.now())
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                listOf(milk, cart, flour, lemons, pears).forEach(db::save)
                db.saveRecipe(pancakes)
                db.saveRecipe(fruit)
                db.saveMeal(meal)
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            var wide by mutableStateOf(false)
            var large by mutableStateOf(false)
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                val current = kitchen.state.value
                !current.busy && !current.error && current.selected == source.database && current.placement != null
            }
            fun sheet() {
                ui.onNodeWithContentDescription("Shopping actions").performClick()
                ui.onNodeWithText("At a glance").performScrollTo().performClick()
                ui.onNode(isDialog()).assertIsDisplayed()
            }
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("captureShopping") != "true") return
                val root = if (wide) ui.onRoot() else ui.onNode(isDialog())
                val image = root.captureToImage().asAndroidBitmap()
                File(host.cacheDir, "shopping-fixture-$name.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            fun waitForTitle(title: String) = ui.waitUntil(10_000) {
                ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
            }
            val produce = ui.onNodeWithContentDescription("Produce, 2 items")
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
                ready()
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Shopping, kitchen = source.database)) }
                waitForTitle(lemons.name)
                sheet()
                waitForTitle(fruit.title)
                ui.onNodeWithText("of 4 in the cart").assertTextContains("1")
                ui.onNodeWithText("more recipe to cook").assertTextContains("1")
                ui.onNodeWithText(fruit.title).assertTextContains("Check amounts")
                ui.onNodeWithText(pancakes.title).assertDoesNotExist()
                capture("trip")
                produce.assertIsNotSelected().performTouchInput { click() }
                ui.onNodeWithText("Showing Produce").assertIsDisplayed()
                ui.onNodeWithText(flour.name).assertDoesNotExist()
                ui.onNodeWithContentDescription("Bought Milk").assertIsOn()
                sheet()
                produce.assertIsSelected()
                ui.onNodeWithTag("aislesShowAll").performClick()
                ui.onNodeWithText(flour.name).assertIsDisplayed()
                ui.runOnIdle { wide = true }
                produce.performScrollTo().performClick()
                ui.onNodeWithText("Showing Produce").assertIsDisplayed()
                capture("aisle")
                ui.runOnIdle { wide = false }
                waitForTitle(flour.name)
                ui.onNodeWithText("Showing Produce").assertDoesNotExist()
                sheet()
                ui.onNodeWithText("Add 2 missing for the week").performScrollTo().performClick()
                ready()
                waitForTitle(pancakes.title)
                ui.onNodeWithText("more recipes to cook").assertTextContains("2")
                ui.onNodeWithText("of 5 in the cart").assertTextContains("1")
                ui.onNodeWithText("item for them").assertTextContains("1")
                ui.onNodeWithText("Everything for the week is on your list.").assertExists()
                ui.onNodeWithText(pancakes.title).performScrollTo().assertIsDisplayed()
                capture("unlocked")
                val cartLabel = ui.onNodeWithText("of 5 in the cart")
                val ring = ui.onNodeWithTag("tripRing", useUnmergedTree = true)
                val before = cartLabel.getUnclippedBoundsInRoot()
                assertTrue(before.left >= ring.getUnclippedBoundsInRoot().right)
                ui.runOnIdle { large = true }
                ring.performScrollTo().assertIsDisplayed()
                val after = cartLabel.assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("The tally should move below the cart", after.top >= ring.getUnclippedBoundsInRoot().bottom)
                assertTrue("The dialog must honor the new text size", after.bottom - after.top > before.bottom - before.top)
                capture("trip-large")
                val planItems = ui.onNodeWithText("item for them").performScrollTo().assertIsDisplayed()
                val toCook = ui.onNodeWithText("meal to cook").assertIsDisplayed()
                assertTrue(planItems.getUnclippedBoundsInRoot().top >= toCook.getUnclippedBoundsInRoot().bottom)
                ui.onNodeWithText(pancakes.title).performScrollTo().assertIsDisplayed()
                ui.onNodeWithText(fruit.title).assertIsDisplayed().assertTextContains("Check amounts")
                capture("week-large")
                val grains = ui.onNodeWithContentDescription("Grains & Rice, 1 item")
                grains.performScrollTo().performTouchInput { click() }
                ui.onNodeWithText("Showing Grains & Rice").assertIsDisplayed()
                ui.onNodeWithContentDescription("Bought Flour").performScrollTo().assertIsDisplayed()
                ui.onNodeWithTag("listShowAll").assertIsDisplayed().performClick()
                ui.onNodeWithText("Showing Grains & Rice").assertDoesNotExist()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                val items = db.items()
                assertEquals(6, items.size)
                assertEquals(milk, items.single { !it.shopping })
                assertEquals(cart, items.single { it.checked })
                assertTrue(lemons in items && pears in items)
                val updated = items.single { it.id == flour.id }
                assertEquals("250 g", updated.amount)
                assertEquals(flour.note, updated.note)
                val eggs = items.single { it.source == "meal-plan" }
                assertEquals("Eggs", eggs.name)
                assertEquals(2, eggs.quantity.toInt())
                assertEquals(meal, db.meals().single())
                assertTrue(CloudSync(db, Placement(app.assets)).pending() > 0)
            }
        }
        assertFalse(host.getDatabasePath(source.database).exists())
    }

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
