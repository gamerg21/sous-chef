package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.window.layout.FoldingFeature
import androidx.lifecycle.ViewModelProvider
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
class RecipeReadingTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val recipe = Recipe(title = "Lemon and white bean soup", servings = 4,
        totalTimeMinutes = 35, caloriesKcal = 328.0, tags = listOf("Dinner", "Vegetarian"),
        summary = "A creamy soup with bright lemon and rosemary.",
        ingredients = listOf(Ingredient("White beans", 400.0, "g"), Ingredient("Lemon", 1.0, "each"),
            Ingredient("Extra virgin olive oil", 2.0, "tbsp", "plus more to serve")),
        steps = listOf(RecipeStep("Simmer the beans for 5 minutes."), RecipeStep("Stir in lemon and serve.")),
        notes = "Serve with toasted bread.", sourceURL = "https://example.org/soup")
    private lateinit var kitchen: Kitchen

    private fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }

    private fun display(scale: Float, page: Int? = null, embedded: Boolean = false,
                        fold: FoldingFeature? = null, meal: PlannedMeal? = null) {
        val app = ui.activity.application
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.save(Food(name = "White beans", quantity = 450.toBigDecimal(), unit = "g"))
            db.save(Food(name = "Lemon", quantity = 2.toBigDecimal(), unit = "each"))
            if (meal != null) db.saveMeal(meal)
            if (page != null) db.updateSession(CookSession(recipe.id, 1.0, page, mealId = meal?.id))
        }
        kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ready()
        ui.setContent {
            val state by kitchen.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    androidx.compose.material3.Surface {
                        val session = state.session
                        if (session?.showing == true) CookMode(session, recipe, state, kitchen)
                        else RecipeDetail(recipe, state, kitchen, {}, {}, embedded, fold)
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    private fun fits(label: String, popup: Boolean = false) {
        val result = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(label, useUnmergedTree = true)
        node.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
        val layout = result.single()
        // Compose can report the parent's available width for a wrap-content
        // paragraph. Check the glyph runs against the measured label bounds.
        assertFalse(label, layout.didOverflowHeight)
        for (line in 0 until layout.lineCount) {
            assertFalse(label, layout.isLineEllipsized(line))
            assertTrue(label, layout.getLineRight(line) - layout.getLineLeft(line) <= layout.size.width + 1)
        }
        val rect = node.getUnclippedBoundsInRoot()
        val root = (if (popup) ui.onNode(isPopup()) else ui.onRoot()).getUnclippedBoundsInRoot()
        assertTrue("$label $rect in $root", rect.left >= root.left && rect.right <= root.right &&
            rect.top >= root.top && rect.bottom <= root.bottom)
    }

    @Test fun alreadyCookedPlanOffersFinishWithoutAnotherPantryUpdate() {
        display(2f, page = recipe.steps.size + 1,
            meal = PlannedMeal(recipe.id, java.time.LocalDate.now(), cookedAt = 100L))
        ui.onNodeWithText("The planned meal changed").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("This meal is already marked cooked.", substring = true).assertExists()
        ui.onNodeWithText("Update my pantry").assertDoesNotExist()
        val stock = kitchen.state.value.items
        fits("Finish")
        ui.onNodeWithText("Finish").performClick()
        ready()
        assertNull(kitchen.state.value.session)
        assertEquals(stock, kitchen.state.value.items)
    }

    @Test fun doubleTextMenuShowsEveryActionAndSharesTheOriginalWithoutPublishing() {
        display(2f)
        ui.onNodeWithContentDescription("Increase portions").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Recipe actions").assertIsDisplayed().performClick()
        ui.onNodeWithText("Ask Sous Chef").assertDoesNotExist()
        for (label in listOf("Edit", "Add to Plan", "Share", "Publish to community", "Delete recipe")) {
            ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            fits(label, popup = true)
        }
        ui.onNodeWithText("Share").performScrollTo().performClick()
        ui.onNodeWithText("Publish to community").assertDoesNotExist()
        val chooser = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
        val share = requireNotNull(chooser.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java))
        assertEquals(android.content.Intent.ACTION_SEND, share.action)
        assertEquals("text/plain", share.type)
        assertEquals(recipe.title, share.getStringExtra(android.content.Intent.EXTRA_SUBJECT))
        assertEquals(recipe.shareText(), share.getStringExtra(android.content.Intent.EXTRA_TEXT))
        assertEquals(listOf(recipe), kitchen.state.value.recipes)
        ui.onNodeWithText("5 servings").performScrollTo().assertIsDisplayed()
    }

    @Test fun doubleTextScalesShortageAndStartsExactPortions() {
        display(2f)
        fits("Start cooking")
        ui.onNodeWithText("You have 2 of 3 ingredients.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Increase portions").performScrollTo().performClick()
        fits("5 servings")
        ui.onNodeWithText("Serves 4").assertDoesNotExist()
        fits("+")
        fits("−")
        ui.onNodeWithText("Need · 50 g").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("You have 1 of 3 ingredients.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Add missing to shopping").performScrollTo().performClick()
        ready()
        val items = kitchen.state.value.items
        assertEquals(50, items.single { it.shopping && it.name == "White beans" }.quantity.toInt())
        assertEquals(450, items.single { !it.shopping && it.name == "White beans" }.quantity.toInt())
        ui.onNodeWithText("example.org").performScrollTo().assertIsDisplayed()
        fits("Start cooking")
        ui.onNodeWithText("Start cooking").performClick()
        ready()
        assertEquals(1.25, kitchen.state.value.session!!.scale, 0.0)
        ui.onNodeWithText("500 g White beans").performScrollTo().assertIsDisplayed().performClick()
        ready()
        ui.onNodeWithContentDescription("Close").performClick()
        ready()
        ui.onNodeWithText("Resume cooking").assertIsDisplayed().performClick()
        ready()
        assertEquals(1.25, kitchen.state.value.session!!.scale, 0.0)
        assertEquals(setOf(recipe.ingredients.first().id), kitchen.state.value.session!!.gathered)
    }

    @Test fun doubleTextFinishAndStepNavigationStayReachable() {
        display(2f, 3)
        fits(recipe.title)
        fits("Update my pantry")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.page == 2 }
        fits("Step 2 of 2")
        ui.onNodeWithContentDescription("Cooking options").performClick()
        ui.onNodeWithText("End cooking").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertEquals(2, kitchen.state.value.session!!.page)
        fits("Next")
        ui.onNodeWithText("Next").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.page == 3 }
        ui.onNodeWithText("Finish without updating").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Update my pantry").performClick()
        ready()
        ui.onNodeWithText("Finish").assertIsDisplayed()
        assertEquals(50, kitchen.state.value.items.single { it.name == "White beans" }.quantity.toInt())
    }

    @Config(qualifiers = "w390dp-h844dp-mdpi")
    @Test fun phoneShowsScaledRecipeAndSource() {
        display(1f)
        ui.onNodeWithText("example.org").performScrollTo().assertIsDisplayed().performClick()
        val source = org.robolectric.Shadows.shadowOf(ui.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, source.action)
        assertEquals(recipe.sourceURL, source.dataString)
        ui.onNodeWithText("Start cooking").assertIsDisplayed()
        ui.onNodeWithContentDescription("Decrease portions").performScrollTo().performClick()
        ui.onNode(hasText("White beans") and hasText("300 g")).assertExists()
        ui.onNode(hasText("Extra virgin olive oil") and hasText("plus more to serve")).assertExists()
    }

    @Config(qualifiers = "w900dp-h840dp-night-mdpi")
    @Test fun wideDetailScrollsEachPaneIndependently() {
        display(1f)
        val title = ui.onNodeWithText(recipe.title).getUnclippedBoundsInRoot()
        val ingredients = ui.onNodeWithText("Ingredients")
        assertTrue(ingredients.getUnclippedBoundsInRoot().left > title.right)
        ui.onNodeWithText("example.org").performScrollTo().assertIsDisplayed()
        ingredients.assertIsDisplayed()
        ui.onNodeWithContentDescription("Increase portions").performClick()
        ui.onNodeWithText("You have 1 of 3 ingredients.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Need · 50 g").assertIsDisplayed()
        fits("Start cooking")
    }

    @Config(qualifiers = "w900dp-h840dp-mdpi")
    @Test fun expandingAndReturningToTheLibraryKeepsTheScale() {
        display(1f, embedded = true)
        ui.onNodeWithContentDescription("Increase portions").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Expand recipe").performClick()
        ui.onNodeWithText("5 servings").assertIsDisplayed()
        ui.onNodeWithContentDescription("Recipe actions").performClick()
        ui.onNodeWithText("Delete recipe").performScrollTo().performClick()
        ui.onNodeWithText("Delete ${recipe.title}?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithContentDescription("Increase portions").performClick()
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        ui.onNodeWithContentDescription("Expand recipe").assertIsDisplayed()
        ui.onNodeWithText("6 servings").performScrollTo().assertIsDisplayed()
        ui.onNode(hasText("White beans") and hasText("600 g")).assertExists()
    }

    @Config(qualifiers = "w669dp-h950dp-mdpi")
    @Test fun horizontalFoldSeparatesSummaryFromIngredientsAndCookingAction() {
        val fold = object : FoldingFeature {
            override val bounds = android.graphics.Rect(0, 470, 669, 480)
            override val orientation = FoldingFeature.Orientation.HORIZONTAL
            override val state = FoldingFeature.State.HALF_OPENED
            override val occlusionType = FoldingFeature.OcclusionType.FULL
            override val isSeparating = true
        }
        display(1f, fold = fold)
        val title = ui.onNodeWithText(recipe.title)
        val ingredients = ui.onNodeWithText("Ingredients")
        val start = ui.onNodeWithText("Start cooking")
        assertTrue(title.getUnclippedBoundsInRoot().bottom.value <= fold.bounds.top)
        assertTrue(ingredients.getUnclippedBoundsInRoot().top.value >= fold.bounds.bottom)
        assertTrue(start.getUnclippedBoundsInRoot().top > ingredients.getUnclippedBoundsInRoot().bottom)
        ui.onNodeWithText(recipe.steps.last().text).performScrollTo().assertIsDisplayed()
        title.assertIsDisplayed()
        start.assertIsDisplayed()
    }
}