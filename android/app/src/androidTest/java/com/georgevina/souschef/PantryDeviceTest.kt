package com.georgevina.souschef

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PantryDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun glanceStripAndPanelStayInSyncAcrossAStockEditAndResize() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val today = LocalDate.now()
        val milk = Food(name = "Milk batch 2", category = "Dairy", place = Place.Fridge, expires = today)
        val other = milk.copy(id = newId(), name = "Milk batch 10")
        val basil = Food(name = "Fresh basil from the garden", category = "Produce", expires = today.plusDays(1))
        val items = listOf(other, milk, basil,
            Food(name = "Plain yogurt", category = "Dairy", place = Place.Fridge, expires = today.minusDays(2)),
            Food(name = "Peas", category = "Frozen", place = Place.Freezer, expires = today.plusDays(2)),
            Food(name = "Lemon", category = "Produce", expires = today.plusDays(3)),
            Food(name = "Rye", category = "Bakery", place = Place.Freezer, expires = today.plusDays(8)),
            Food(name = "Oats", category = "Grains & Rice"), Food(name = "Oil"),
            Food(name = "Empty", expires = today, quantity = 0.toBigDecimal()),
            Food(name = "Grocery", shopping = true, expires = today))
        val recipes = listOf(Recipe(title = "Porridge", ingredients = listOf(Ingredient("Oats", 1.0, "each"))))
        val history = listOf(PantryOutcome("Rice", false, today, today), PantryOutcome("Corn", false, today, today),
            PantryOutcome("Olives", true, today, today.minusDays(1)),
            PantryOutcome("Old", true, today.withDayOfMonth(1).minusDays(1), today.minusMonths(1)))
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                items.forEach(db::save)
                recipes.forEach(db::saveRecipe)
                history.forEach(db::recordOutcome)
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            var width by mutableIntStateOf(669)
            var scale by mutableFloatStateOf(1f)
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                val state = kitchen.state.value
                !state.busy && !state.error && state.selected == source.database && state.placement != null
            }
            fun capture(name: String, panel: Boolean = false) {
                if (InstrumentationRegistry.getArguments().getString("capturePantry") != "true") return
                val bitmap = (if (panel) ui.onNode(isDialog()) else ui.onRoot()).captureToImage().asAndroidBitmap()
                File(host.cacheDir, "pantry-fixture-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            fun panel(text: String) = ui.onNode(hasText(text) and hasAnyAncestor(isDialog()))
            val soon = ui.onNodeWithTag("glanceSoon")
            val fridge = ui.onNodeWithText("Fridge · 3")
            val saved = milk.copy(note = "Use this lot first")
            try {
                ui.setContent {
                    val base = LocalDensity.current
                    val density = if (width == 0) base else Density(LocalWindowInfo.current.containerSize.width / width.toFloat(), scale)
                    CompositionLocalProvider(LocalContext provides context, LocalDensity provides density) {
                        if (visible) SousChef(kitchen)
                    }
                }
                ready()
                ui.onNodeWithTag("glanceStock").assertTextContains("9")
                soon.assertTextContains("6").assertIsNotSelected()
                ui.onNodeWithTag("glanceReady").assertTextContains("1")
                ui.onNodeWithTag("glanceFresh").assertTextContains("14%")
                capture("strip")
                soon.performTouchInput { click() }
                ui.onNodeWithText("Showing what to use soon").assertIsDisplayed()
                ui.onNodeWithTag("stock-${other.id}").assertIsDisplayed()
                ui.onNodeWithTag("soon-${other.id}").assertDoesNotExist()
                fridge.performClick().assertIsSelected()
                soon.assertIsNotSelected()
                ui.onNodeWithText("Showing Fridge").assertIsDisplayed()
                ui.onNodeWithTag("soon-${basil.id}").assertDoesNotExist()
                capture("location")
                ui.onNodeWithText("Show all").performClick()
                ui.onNodeWithText("See all").performClick()
                panel("14% fresh").assertIsDisplayed()
                panel("Past date").assertTextContains("1")
                ui.onNode(hasText("Use soon") and hasText("5") and hasAnyAncestor(isDialog())).assertIsDisplayed()
                panel("No date").assertTextContains("2")
                panel("Plain yogurt").assertTextContains("2d ago")
                panel(basil.name).assertTextContains("Tomorrow")
                panel("Peas").assertTextContains("2 days")
                panel("Lemon").assertDoesNotExist()
                val second = panel(milk.name).assertTextContains("Today").getUnclippedBoundsInRoot()
                val tenth = panel(other.name).assertTextContains("Today").getUnclippedBoundsInRoot()
                assertTrue(second.bottom <= tenth.top)
                capture("dashboard", true)
                panel("67% used up").performScrollTo().assertIsDisplayed()
                panel("Everything else").assertTextContains("2")
                panel("2 used").assertExists()
                panel("1 thrown away").assertExists()
                capture("outcomes", true)
                panel(milk.name).performScrollTo().performClick()
                ui.onNodeWithText("Notes").performScrollTo().performTextReplacement(saved.note)
                ui.onNodeWithText("Save").performClick()
                ready()
                panel(milk.name).performScrollTo().assertIsDisplayed()
                panel("Done").performClick()
                ui.onNodeWithTag("soon-${milk.id}").assertTextContains(saved.note)
                ui.runOnIdle { scale = 2f }
                val third = ui.onNodeWithTag("glanceReady").getUnclippedBoundsInRoot()
                assertTrue(third.top >= soon.getUnclippedBoundsInRoot().bottom)
                capture("strip-large")
                ui.onNodeWithText("See all").performClick()
                panel(basil.name).performScrollTo().assertIsDisplayed()
                capture("expiry-large", true)
                panel("Done").performClick()
                ui.runOnIdle { scale = 1f }
                ui.onNodeWithContentDescription("Sort & dates").performClick()
                ui.onNodeWithText("1 day").performClick()
                soon.assertTextContains("4")
                ui.onNodeWithTag("glanceFresh").assertTextContains("43%")
                soon.performClick().assertIsSelected()
                ui.runOnIdle { width = 0 }
                ui.onNodeWithText("Use soon · 4").assertIsNotSelected()
                ui.onNodeWithText("Showing what to use soon").assertDoesNotExist()
                ui.onNodeWithContentDescription("At a glance").performClick()
                panel("43% fresh").performScrollTo().assertIsDisplayed()
                capture("phone-panel", true)
                panel("Done").performClick()
                ui.runOnIdle { width = 820 }
                ui.onNodeWithText("43% fresh").assertIsDisplayed()
                fridge.performClick().assertIsSelected()
                ui.onNodeWithTag("soon-${basil.id}").assertDoesNotExist()
                capture("dashboard-wide")
                fridge.performClick().assertIsNotSelected()
                ui.onNodeWithTag("soon-${basil.id}").assertExists()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(items.map { if (it == milk) saved else it }.toSet(), db.items().toSet())
                assertEquals(history.toSet(), db.outcomes().toSet())
                assertEquals(recipes, db.recipes())
            }
        }
    }

    @Test fun partialSwipesAdjustListAndSettleTheOriginalLotOffline() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val rice = Food(name = "Rice", category = "Grains & Rice", quantity = 200.toBigDecimal(),
            unit = "g", note = "Opened yesterday", expires = LocalDate.now().minusDays(1))
        val models = ViewModelStore()
        FixtureApplication(host.application, source).use { app ->
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                !kitchen.state.value.busy && kitchen.state.value.placement != null
            }
            fun reveal(right: Boolean, section: String = "soon") {
                ui.onNodeWithTag("$section-${rice.id}").performScrollTo().performTouchInput {
                    swipe(center, center.copy(x = width * if (right) .87f else .13f), 400)
                }
                ui.waitForIdle()
            }
            fun action(label: String) = ui.onNodeWithContentDescription(label).assertIsDisplayed()
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("capturePantry") != "true") return
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "pantry-fixture-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.onNodeWithText("Add an item").assertIsDisplayed().performClick()
                ui.onNodeWithText("New food").assertIsDisplayed()
                ui.onNodeWithText("Cancel").performClick()
                ui.runOnIdle { kitchen.save(rice) }
                ready()
                val row = ui.onNodeWithTag("soon-${rice.id}")
                // Android can cancel a drag even after the full-swipe threshold.
                row.performTouchInput {
                    down(center.copy(x = width * .95f))
                    moveTo(center.copy(x = width * .05f), 350)
                    cancel()
                }
                ui.waitForIdle()
                ui.onNodeWithText("What happened to Rice?").assertDoesNotExist()
                reveal(false)
                action("Delete Rice")
                action("Add Rice to shopping list")
                capture("swipe-list")
                androidx.test.espresso.Espresso.pressBack()
                ui.onNodeWithContentDescription("Delete Rice").assertDoesNotExist()
                assertEquals(listOf(rice), kitchen.state.value.items)
                reveal(true)
                action("Use 50 g of Rice")
                capture("swipe-stock")
                action("Add 50 g to Rice").performClick()
                ready()
                row.assertTextContains("250 g")
                reveal(true)
                action("Use 50 g of Rice").performClick()
                ready()
                row.assertTextContains("200 g")
                reveal(false)
                action("Add Rice to shopping list").performClick()
                ready()
                val grocery = kitchen.state.value.items.single { it.shopping }
                assertTrue(grocery.unspecified && grocery.unit.isBlank() && grocery.note.isBlank())
                assertEquals(rice, kitchen.state.value.items.single { !it.shopping })
                reveal(false)
                action("Delete Rice").performClick()
                ui.onNodeWithText("What happened to Rice?").assertIsDisplayed()
                ui.onNodeWithText("Thrown away").performClick()
                ready()
                assertTrue(kitchen.state.value.items.single { !it.shopping }.out)
                assertTrue(kitchen.state.value.outcomes.single().wasted)
                reveal(true, "stock")
                action("Add 50 g to Rice").performClick()
                ready()
                ui.onNode(hasText("Shopping") or hasContentDescription("Shopping")).performClick()
                ui.onNodeWithText("Rice").assertIsDisplayed()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                val stock = db.items().single { !it.shopping }
                assertEquals(rice.copy(quantity = 50.toBigDecimal(), expires = null), stock)
                assertTrue(db.items().single { it.shopping }.unspecified)
            }
        }
    }

    @Test fun expiryPreviewAndStorageEditOneLotAndSearchStaysScoped() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val today = LocalDate.now()
        val milk = Food(name = "Whole milk", brand = "Côté", unit = "ml", quantity = 500.toBigDecimal(),
            category = "Dairy", place = Place.Fridge, expires = today)
        val lemons = Food(name = "Lemons", quantity = 3.toBigDecimal(), category = "Produce", expires = today.plusDays(3))
        val coffee = Food(name = "Café beans", category = "Beverages", brand = "Côté",
            quantity = 200.toBigDecimal(), unit = "g")
        val peas = Food(name = "Garden peas", place = Place.Freezer, category = "Frozen",
            quantity = 300.toBigDecimal(), unit = "g", expires = today.plusDays(15))
        val rows = listOf(lemons, coffee, milk, peas, Food(name = "Rye bread", category = "Bakery"),
            Food(name = "Oats", category = "Grains & Rice", quantity = 450.toBigDecimal(), unit = "g"))
        val models = ViewModelStore()
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db -> rows.forEach(db::save) }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            var mediumWindow by mutableStateOf(false)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val list = ui.onNodeWithTag("pantryList")
            val search = ui.onNodeWithTag("pantrySearch")
            fun row(kind: String, food: Food) = ui.onNodeWithTag("$kind-${food.id}")
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("capturePantry") != "true") return
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "pantry-fixture-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            try {
                ui.setContent {
                    val density = if (mediumWindow) Density(LocalWindowInfo.current.containerSize.width / 669f)
                        else LocalDensity.current
                    CompositionLocalProvider(LocalContext provides context, LocalDensity provides density) {
                        if (visible) SousChef(kitchen)
                    }
                }
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
                ui.onNodeWithText("Use soon · 2").assertIsNotSelected()
                row("soon", milk).assertIsDisplayed().assertTextContains("Expires today")
                row("soon", lemons).assertTextContains("3 days left")
                capture("home")
                row("soon", milk).performTouchInput { swipeRight() }
                ui.waitUntil(10_000) {
                    ui.waitForIdle()
                    kitchen.state.value.items.single { it.id == milk.id }.amount == "450 ml"
                }
                list.performScrollToNode(hasTestTag("stock-${milk.id}"))
                row("stock", milk).assertIsDisplayed().assertTextContains("450 ml")
                capture("storage")
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.UseSoon, kitchen = source.database)) }
                ui.waitForIdle()
                ui.onNodeWithText("Use soon · 2").assertIsSelected().assertIsDisplayed()
                row("soon", milk).assertDoesNotExist()
                row("stock", milk).assertTextContains("450 ml").assertTextContains("Fridge")
                row("stock", coffee).assertDoesNotExist()
                ui.onNodeWithText("Use soon · 2").performClick()
                search.performTextReplacement("cote")
                row("soon", milk).assertDoesNotExist()
                row("stock", coffee).assertIsDisplayed()
                val fridge = ui.onNode(hasText("Fridge") and isSelectable())
                fridge.performClick().assertIsSelected()
                row("stock", coffee).assertDoesNotExist()
                row("stock", milk).assertIsDisplayed()
                capture("filtered")
                ui.onNodeWithContentDescription("Clear search").performClick()
                ui.onNodeWithText("Fridge · 1").assertIsSelected()
                row("soon", lemons).assertDoesNotExist()
                row("soon", milk).assertTextContains("450 ml")
                ui.onNodeWithText("Fridge · 1").performClick()
                search.performTextReplacement("cafe")
                row("stock", coffee).assertIsDisplayed()
                row("stock", milk).assertDoesNotExist()
                ui.onNodeWithContentDescription("Clear search").performClick()
                ui.runOnIdle { mediumWindow = true }
                val first = row("soon", milk).assertIsDisplayed().getUnclippedBoundsInRoot()
                val second = row("soon", lemons).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertEquals(first.top, second.top)
                assertTrue(first.right < second.left)
                capture("paired")
                row("soon", lemons).performTouchInput { swipeLeft() }
                row("soon", lemons).performTouchInput { longClick() }
                ui.onNodeWithText("Use 1 each").assertIsDisplayed()
                androidx.test.espresso.Espresso.pressBack()
                ui.onNodeWithText("Use 1 each").assertDoesNotExist()
                ui.runOnIdle { mediumWindow = false }
                row("soon", lemons).assertIsDisplayed()
                assertTrue(row("soon", lemons).getUnclippedBoundsInRoot().top >
                    row("soon", milk).getUnclippedBoundsInRoot().bottom)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                val saved = db.items()
                assertEquals(rows.size, saved.size)
                val expected = rows.map { if (it.id == milk.id) it.copy(quantity = 450.toBigDecimal()) else it }
                assertEquals(expected.associateBy { it.id }, saved.associateBy { it.id })
            }
        }
    }
}
