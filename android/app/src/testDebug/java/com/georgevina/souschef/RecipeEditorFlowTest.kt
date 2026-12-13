package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class RecipeEditorFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val ingredient = Ingredient("Lemon", 1.0, "each", "zested", "Meyer lemon")
    private val recipe = Recipe(title = "Lemon rice", tags = listOf("Quick, easy", "Rice", "rice"),
        ingredients = listOf(ingredient, Ingredient("Salt")),
        steps = listOf(RecipeStep("Zest lemon", id = ingredient.id), RecipeStep("Mix rice"), RecipeStep("Serve")))
    private var saved: Recipe? = null
    private var closed = false
    private val stock = listOf(Food(name = "Brown rice"), Food(name = "BROWN RICE"),
        Food(name = "Milk", shopping = true))

    private fun start(scale: Float = 1f) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    RecipeEditor(recipe, KitchenState(items = stock), { closed = true }) { saved = it }
                }
            }
        }
    }

    private fun field(text: String) = ui.onNodeWithText(text).performScrollTo()
    private fun action(label: String) = ui.onNodeWithContentDescription(label).performScrollTo().performClick()
    private fun save() = ui.onNodeWithText("Save").assertIsDisplayed().assertIsEnabled().performClick()

    @Test fun largeTextPreservesTagsAndIncludesUnsubmittedInputs() {
        start(2f)
        ui.onNodeWithText("Cancel").assertIsDisplayed()
        action("Increase Servings")
        action("Increase Minutes")
        action("Decrease Minutes")
        field("One ingredient per line").performTextInput("2 cups brown rice")
        field("One step per line").performTextInput("Rest")
        field("Add tag").performTextInput("  FAST, Rice, fast ")
        ui.onNodeWithText("Add tag").performImeAction()
        action("Remove tag Rice")
        field("Add tag").performTextInput("  Supper ")
        field("Protein (g)").performTextInput("3.5")
        save()
        val result = requireNotNull(saved)
        assertEquals(listOf("Quick, easy", "rice", "fast", "supper"), result.tags)
        assertEquals(1, result.servings)
        assertNull(result.totalTimeMinutes)
        assertEquals(3.5, result.proteinGrams)
        assertEquals("Brown rice", result.ingredients.last().name)
        assertEquals("Rest", result.steps.last().text)
    }

    @Test fun dragAndButtonsMoveWholeRowsAndBlankStepsBlockSave() {
        start()
        action("Reorder Steps")
        val first = ui.onNodeWithContentDescription("Drag step 1")
        val third = ui.onNodeWithContentDescription("Drag step 3").performScrollTo()
        first.assertIsDisplayed()
        val delta = third.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y
        first.performTouchInput { swipe(center, center + Offset(0f, delta), 400) }
        ui.onNodeWithText("3. Zest lemon").assertExists()
        action("Finish reordering Steps")
        field("Step 3").performTextClearance()
        ui.onNodeWithText("Save").assertIsNotEnabled()
        field("Step 3").performTextReplacement("Add lemon zest")
        action("Reorder Ingredients")
        action("Move ingredient 2 up")
        action("Finish reordering Ingredients")
        save()
        val result = requireNotNull(saved)
        assertEquals(recipe.ingredients.reversed(), result.ingredients)
        assertEquals(recipe.steps.drop(1) + recipe.steps.first().copy(text = "Add lemon zest"), result.steps)
    }

    @Test fun editingTheIngredientPreservesIDAndAllowsNoUnit() {
        start()
        ui.onNodeWithText("Pantry · Meyer lemon", substring = true).performScrollTo().performClick()
        action("Choose unit")
        ui.onNodeWithText("No unit").performClick()
        ui.onNodeWithText("Milk").assertDoesNotExist()
        ui.onNodeWithText("BROWN RICE").assertDoesNotExist()
        field("Brown rice").performClick()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Keep editing").performClick()
        assertFalse(closed)
        save()
        assertEquals(ingredient.copy(unit = "", mappingLabel = "Brown rice"), requireNotNull(saved).ingredients.first())
    }
}
