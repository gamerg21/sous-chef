package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.IOException
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class BarcodeScannerFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val code = "3017620422003"
    private val saved = Food(name = "Pear jam", brand = "Orchard", unit = "jar",
        place = Place.Fridge, barcode = code, nutritionJSON = """{"proteinG":3}""",
        foodFactsJSON = """{ "futureField": true }""")
    private fun await(text: String) {
        ui.waitUntil(8000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun tap(text: String) {
        await(text)
        ui.onNodeWithText(text).performScrollTo().performClick()
    }

    @Test fun offlineCameraResultRestoresStockedDefaultsAndRequiresSave() {
        ProductSettings(ui.activity).enabled = false
        var result: Food? = null
        ui.setContent {
            MaterialTheme {
                FoodEditor(null, false, null, KitchenState(items = listOf(saved)), LocalDate.now(),
                    true, {}, { item, _, _ -> result = item }, {}, {})
            }
        }
        ui.onNodeWithText("Scan & look up").assertDoesNotExist()
        tap("Use test camera frames")
        await("Pear jam")
        ui.onNodeWithText("Orchard").assertExists()
        ui.onNodeWithText("jar").assertExists()
        ui.onNodeWithText(code).assertExists()
        assertNull(result)
        ui.onNodeWithText("Save").performClick()
        val added = requireNotNull(result)
        assertEquals(saved.foodFactsJSON, added.foodFactsJSON)
        assertEquals(3.0, added.nutritionJSON.labelObject()!!.getDouble("proteinG"), 0.0)
        assertEquals(Place.Fridge, added.place)
        assertNotEquals(saved.id, added.id)
    }

    @Test fun changingScanDiscardsOnlyAutomaticValues() {
        ProductSettings(ui.activity).enabled = false
        ui.setContent {
            MaterialTheme {
                FoodEditor(null, false, null, KitchenState(items = listOf(saved)), LocalDate.now(),
                    false, {}, { _, _, _ -> error("Unexpected save") }, {}, {})
            }
        }
        ui.onNodeWithText("Food name").performTextInput("My favorite")
        tap("Scan barcode")
        ui.onNodeWithText("Live camera").performClick()
        tap("Use test camera frames")
        await("Orchard")
        ui.onNodeWithText("My favorite").assertExists()
        ui.onNodeWithText("Barcode (optional)").performTextReplacement("96385074")
        ui.onNodeWithText("Orchard").assertDoesNotExist()
        ui.onNodeWithText("My favorite").assertExists()
        ui.onNodeWithText("each").assertExists()
    }

    @Test fun missingCodeAllowsRetryWithoutOverwritingOrSaving() {
        var calls = 0
        var found: ScannedProduct? = null
        val product = Product("Jam", null, JSONObject())
        ui.setContent {
            MaterialTheme {
                BarcodeScanContent("", emptyList(), true, {}, { found = it }) {
                    assertEquals(code, it)
                    if (++calls == 1) throw ProductMissing()
                    product
                }
            }
        }
        ui.onNodeWithText("Look up").assertIsNotEnabled()
        ui.onNodeWithText("Barcode digits").performTextInput("3017 62042-2003")
        assertEquals(0, calls)
        tap("Look up")
        await("Add by hand")
        assertNull(found)
        ui.onNodeWithText(code).assertExists()
        tap("Look up")
        ui.waitUntil(5000) { found != null }
        assertEquals(ScannedProduct(code, product), found)
        assertEquals(2, calls)
    }

    @Test fun offlineKnownCodeOpensReviewAndUnknownCodeCanContinueWithLabel() {
        var found: ScannedProduct? = null
        ui.setContent {
            MaterialTheme {
                BarcodeScanContent(code, listOf(saved), true, {}, { found = it }) { throw IOException() }
            }
        }
        tap("Look up")
        ui.waitUntil(5000) { found != null }
        assertEquals(ScannedProduct(code), found)
        ui.onNodeWithText("Barcode digits").performTextReplacement("96385074")
        tap("Look up")
        await("Add by hand")
        tap("Scan the label")
        assertEquals(ScannedProduct("96385074", label = true), found)
    }
}
