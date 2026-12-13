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
