package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroceryEditDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun offlineNoteAndConcurrentCartChangesSurviveReviewAndCheckout() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val tea = Food(name = "Mint tea", unit = "box", shopping = true)
        FixtureApplication(host.application, key).use { app ->
            KitchenStore(app, key).use { it.save(tea) }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            var enlarged by mutableStateOf(false)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun await(text: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(text: String) {
                await(text)
                ui.onNodeWithText(text).assertIsDisplayed().performClick()
            }
            fun checkReviewScale(expected: Float) {
                val result = mutableListOf<TextLayoutResult>()
                ui.onNodeWithText("Review changes", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
                val title = result.single()
                assertEquals(expected, title.layoutInput.density.fontScale, 0.01f)
                // Like RecipeReadingTest, measure actual lines. Compose can
                // report the whole available width for wrap-content labels.
                assertFalse(title.didOverflowHeight)
                for (i in 0 until title.lineCount) {
                    assertFalse(title.isLineEllipsized(i))
                    val width = title.getLineRight(i) - title.getLineLeft(i)
                    assertTrue("Title line $width within ${title.size.width}", width <= title.size.width + 1)
                }
            }
            fun note(text: String) {
                tap(tea.name)
                await("Edit item")
                ui.onNodeWithText("Notes").performScrollTo().performTextReplacement(text)
            }
            try {
                ui.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalContext provides context,
                        LocalDensity provides Density(density.density, if (enlarged) 2f else 1f)) {
                        if (visible) SousChef(kitchen)
                    }
                }
                tap("Shopping")
                note("Loose leaf")
                // Simulate another writer between opening the editor and pressing Save.
                val bought = tea.copy(checked = true, quantity = 3.toBigDecimal())
                KitchenStore(app, key).use { it.save(bought) }
                tap("Save")
                await("1 of 1 bought")
                assertEquals(bought.copy(note = "Loose leaf"), kitchen.state.value.items.single())

                note("Decaf")
                val changed = bought.copy(note = "Organic", place = Place.Fridge)
                KitchenStore(app, key).use { it.save(changed) }
                tap("Save")
                await("Review changes")
                if (InstrumentationRegistry.getArguments().getString("captureGrocery") == "true") {
                    val image = ui.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "grocery-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                assertEquals(changed, kitchen.state.value.items.single())
                ui.onNodeWithText("Use my changes").performScrollTo().assertIsDisplayed().performClick()
                await("1 of 1 bought")
                assertEquals(changed.copy(note = "Decaf"), kitchen.state.value.items.single())
                note("Jasmine")
                ui.onNodeWithText("Quantity").performScrollTo().performTextReplacement("5")
                KitchenStore(app, key).use { it.save(changed.copy(note = "Fair trade")) }
                tap("Save")
                await("Review changes")
                checkReviewScale(1f)
                ui.runOnIdle { enlarged = true }
                checkReviewScale(2f)
                ui.onNodeWithText("Notes\nHousehold · Fair trade\nYours · Jasmine")
                    .performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureGrocery") == "true") {
                    val image = ui.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "grocery-large-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                ui.onNodeWithText("Keep editing").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Use household changes").performScrollTo().assertIsDisplayed().performClick()
                ui.runOnIdle { enlarged = false }
                await("1 of 1 bought")
                assertEquals(changed.copy(note = "Fair trade", quantity = 5.toBigDecimal()), kitchen.state.value.items.single())
                tap("Put away (1)")
                tap("Add to pantry")
                await("What do you need?")
                tap("Pantry")
                await(tea.name)
                assertTrue(!kitchen.state.value.error)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                val stock = db.items().single()
                assertFalse(stock.shopping)
                assertEquals("Fair trade", stock.note)
                assertEquals(Place.Fridge, stock.place)
                assertEquals("5 box", stock.amount)
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
