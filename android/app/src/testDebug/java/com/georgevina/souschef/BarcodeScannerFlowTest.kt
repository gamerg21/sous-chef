package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun barcodeActionsStayReadableAtDoubleFontSize() {
        var result: ScannedProduct? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    BarcodeScanContent(code, emptyList(), true, {}, { result = it }) { throw ProductMissing() }
                }
            }
        }
        fun fits(label: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(label, 1, layout.lineCount)
            assertEquals(2f, layout.layoutInput.density.fontScale)
            assertTrue("$label ${layout.getLineLeft(0)}..${layout.getLineRight(0)} in ${layout.size.width}",
                !layout.isLineEllipsized(0) && !layout.didOverflowHeight &&
                    layout.getLineLeft(0) >= -1 && layout.getLineRight(0) <= layout.size.width + 1)
        }
        listOf("Scan & look up", "Scan offline", "Look up", "Use barcode", "Scan from photo").forEach(::fits)
        tap("Look up")
        await("Add by hand")
        fits("Add by hand")
        tap("Add by hand")
        assertEquals(ScannedProduct(code), result)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun largeTextEditorKeepsSuggestionsAndBothQuantityActionsReachable() {
        val stock = saved.copy(name = "Café beans for the espresso machine", unit = "each")
        var result: Food? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    FoodEditor(null, false, Place.Freezer, KitchenState(items = listOf(stock)),
                        LocalDate.now(), false, {}, { item, _, _ -> result = item }, {}, {})
                }
            }
        }
        fun fits(label: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(2f, layout.layoutInput.density.fontScale)
            assertFalse(layout.didOverflowHeight)
            for (index in 0 until layout.lineCount) {
                assertFalse(layout.isLineEllipsized(index))
                assertTrue(layout.getLineRight(index) - layout.getLineLeft(index) <= layout.size.width + 1)
            }
        }
        ui.onNodeWithText("Food name").performTextReplacement("cafe")
        fits(stock.name)
        tap(stock.name)
        fits("Refill " + stock.name)
        fits("Matches your Freezer filter")
        ui.onNodeWithText("Refill " + stock.name).performScrollTo().performClick()
        fits("This refill stays in Fridge unless you pick another location.")
        ui.onNodeWithText("Quantity").performScrollTo().performTextReplacement("2.5")
        ui.onNodeWithContentDescription("Decrease quantity").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithText("1.5").assertExists()
        ui.onNodeWithContentDescription("Increase quantity").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithText("Save").performClick()
        val saved = requireNotNull(result)
        assertEquals(stock.id, saved.id)
        assertEquals(3.5, saved.quantity.toDouble(), 0.0)
        assertEquals(stock.place, saved.place)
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

    @Test fun savedDetailsRequireAnExplicitChoiceAndLeaveEditedAmountsAlone() {
        ProductSettings(ui.activity).enabled = false
        var result: Food? = null
        ui.setContent {
            MaterialTheme {
                FoodEditor(null, false, null, KitchenState(items = listOf(saved)), LocalDate.now(),
                    false, {}, { item, _, _ -> result = item }, {}, {})
            }
        }
        ui.onNodeWithText("Quantity").performTextReplacement("2")
        ui.onNodeWithText("Quantity").performTextReplacement("1")
        ui.onNodeWithText("Barcode (optional)").performTextReplacement(code)
        ui.onNodeWithText("Look up").assertDoesNotExist()
        ui.onNodeWithText("Orchard").assertDoesNotExist()
        ui.onNodeWithText("Save").assertIsNotEnabled()
        tap("Use saved details for Pear jam")
        await("Orchard")
        ui.onNodeWithText("Use saved details for Pear jam").assertDoesNotExist()
        ui.onNodeWithText("each").assertExists()
        assertNull(result)
        ui.onNodeWithText("Save").performClick()
        assertEquals("each", result!!.unit)
        assertEquals(saved.foodFactsJSON, result!!.foodFactsJSON)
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
