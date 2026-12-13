package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-mdpi")
class KitchenDisplayTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val beans = Food(name = "Cannellini beans", brand = "Tuscan Hills", category = "Pantry",
        quantity = 1200.toBigDecimal(), unit = "g", expires = LocalDate.now().plusDays(1))
    private val recipe = Recipe(title = "Lemon and white bean soup", servings = 4, totalTimeMinutes = 35,
        ingredients = listOf(Ingredient(beans.name, 300.0, "g")), steps = listOf(RecipeStep("Warm the beans.")))

    private fun display(scale: Float): Kitchen {
        val app = ui.activity.application
        KitchenStore(app).use { db ->
            db.save(beans)
            db.save(Food(name = "Sourdough bread", unit = "loaves", quantity = 2.toBigDecimal(), note = "Whole grain"))
            db.save(Food(name = "Baby spinach", category = "Produce", place = Place.Fridge, expires = LocalDate.now()))
            db.save(Food(name = "Mango chunks", quantity = 250.toBigDecimal(), unit = "g", place = Place.Freezer))
            db.save(Food(name = "Extra virgin olive oil", quantity = 750.toBigDecimal(), unit = "ml", shopping = true,
                recipeId = recipe.id, category = "Pantry", note = "Cold pressed"))
            db.save(Food(name = "Lemons", shopping = true, checked = true, quantity = 3.toBigDecimal()))
            db.saveRecipe(recipe)
            db.saveMeal(PlannedMeal(recipe.id, LocalDate.now()))
        }
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
                .also { it.setup.complete() }
        }
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { SousChef(kitchen) }
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.waitForIdle()
        return kitchen
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun doubleSizeGroceryReviewKeepsBothVersionsAndEveryChoiceReachable() {
        var mine: Boolean? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                GroceryConflictDialog(listOf(GroceryConflict("Notes", "Fresh leaves", "Mint tea"),
                    GroceryConflict("Amount", "3 boxes", "1 bag")), false, {}, { mine = it })
            }
        }
        for (text in listOf("Review changes", "Fresh leaves", "1 bag", "Use my changes",
                            "Use household changes", "Keep editing")) {
            ui.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithText("Use household changes").performScrollTo().performClick()
        assertEquals(false, mine)
    }

    private fun tour(scale: Float, stacked: Boolean = scale > 1f) {
        display(scale)

        ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 to buy")).assertIsDisplayed()
        ui.onNodeWithContentDescription("Add food").assertIsDisplayed()
        ui.onNodeWithText("Freezer · 1").assertIsDisplayed()
        ui.onNodeWithText(beans.name).performScrollTo()
        assertPlacement(beans.name, beans.amount, stacked)
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        ui.onAllNodes(hasText("Pantry") and heading)[0].assertIsDisplayed()
        for (page in listOf("Shopping", "Recipes", "Cook", "Community")) {
            ui.onNode((hasText(page) or hasContentDescription(page)) and hasClickAction()).performClick()

            singleLine(ui.onNode(hasText(page) and heading, useUnmergedTree = true))
            when (page) {
                "Shopping" -> {
                    ui.onNodeWithContentDescription("Bought Extra virgin olive oil").assertIsDisplayed()
                    assertPlacement("Extra virgin olive oil", "750 ml", stacked)
                }
                "Recipes" -> {
                    ui.onNodeWithContentDescription("Add recipe").assertIsDisplayed()
                    ui.onNode(hasContentDescription("Import recipe") or hasText("Import recipe")).assertIsDisplayed()
                }
                "Cook" -> {
                    ui.onNodeWithText("Cook meal").assertIsDisplayed()
                    assertPlacement(recipe.title, "Cook meal", stacked)
                }
                "Community" -> ui.onNodeWithText("Browse as a guest").assertIsDisplayed()
            }
        }
    }

    private fun singleLine(node: SemanticsNodeInteraction) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        assertTrue(!layouts.single().hasVisualOverflow)
    }

    private fun assertPlacement(name: String, detail: String, stacked: Boolean) {
        val title = ui.onAllNodesWithText(name, useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val label = ui.onNodeWithText(detail, useUnmergedTree = true)
        val amount = label.getUnclippedBoundsInRoot()
        assertTrue("$name $title / $detail $amount",
            if (stacked) amount.top >= title.bottom && amount.left <= title.left else amount.left >= title.right)
    }

    private fun settingsTour(scale: Float) {
        val kitchen = display(scale)
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Sync and Storage").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Sync and Storage").performClick()
        ui.onNodeWithText("Recipe backup").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Export recipes").performScrollTo().assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Import recipes").performScrollTo().assertIsDisplayed().assertIsEnabled()
        ui.runOnIdle {
            kitchen.previewBackup("local") { """[{"title":"Black bean and sweet potato enchiladas"}]""".byteInputStream() }
        }
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("Add recipes").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Destination · This device").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Add recipes").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        ui.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun settingsLargeText() = settingsTour(2f)
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    @Test fun settingsPhone() = settingsTour(1f)

    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun alertAndSafetySettingsAtDoubleTextSize() = controlsTour(2f)

    @Config(qualifiers = "w390dp-h844dp-mdpi")
    @Test fun alertAndSafetySettings() = controlsTour(1f)

    private fun controlsTour(scale: Float) {
        val kitchen = display(scale)
        val config = kitchen.communityConfig
        config.hide(true, "author", "A cook with a long name")
        config.hide(false, "recipe", "Vegetable and white bean soup")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Notifications").performScrollTo().performClick()
        singleLine(ui.onNodeWithText("Notifications"))
        for (label in listOf("App notifications", "Finished timers", "Live countdowns", "Expiry notifications",
                "Exact alarms", "Daily expiry reminder", "Repeat timer sound", "Android notification settings")) {
            ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Community").performScrollTo().performClick()
        singleLine(ui.onNodeWithText("Community"))
        ui.onNodeWithText("Contact Sous Chef").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Blocked cooks and hidden recipes").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Unblock A cook with a long name").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Unhide Vegetable and white bean soup").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Safety").performScrollTo().assertIsDisplayed()
    }

    @Test fun locationSelectionScopesNewFoodAndTogglesOff() {
        display(2f)
        val freezer = ui.onNodeWithText("Freezer · 1")
        freezer.performClick().assertIsSelected()
        ui.onNodeWithText(beans.name).assertDoesNotExist()
        freezer.performClick().assertIsNotSelected()
        ui.onNodeWithText(beans.name).assertExists()
        freezer.performClick()
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onNodeWithText("Freezer").assertIsSelected()
    }

    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun cookFiltersAndAccessibleRecipeActionsWorkAtDoubleTextSize() {
        val kitchen = display(2f)
        ui.onNodeWithContentDescription("Cook").performClick()
        fun scroll(matcher: SemanticsMatcher): SemanticsNodeInteraction {
            ui.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
            return ui.onNode(matcher).assertIsDisplayed()
        }
        val all = hasText("All recipes") and hasClickAction()
        val soon = hasText("Use it up") and hasClickAction()
        scroll(all).assertIsSelected()
        scroll(soon).performClick().assertIsSelected()
        val card = scroll(hasTestTag("planRecipe-${recipe.id}"))
        val actions = card.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Cook"), actions.map { it.label })
        scroll(all).performClick().assertIsSelected()
        scroll(soon).assertIsNotSelected()
        ui.runOnIdle { assertTrue(actions.single().action()) }
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.showing == true }
        assertEquals(recipe.id, kitchen.state.value.session?.recipeId)
        assertEquals(null, kitchen.state.value.session?.mealId)
    }

    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun reviewAtDoubleTextSupportsUnitsCalendarAndAnEmptiedCart() {
        val kitchen = display(2f)
        ui.onNodeWithContentDescription("Shopping").performClick()
        ui.onNodeWithText("Put away (1)").assertIsDisplayed().performClick()
        fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
        val amount = ui.onNodeWithContentDescription("Amount of Lemons")
        val units = ui.onNodeWithContentDescription("Choose unit for Lemons")
        assertTrue(units.getUnclippedBoundsInRoot().top >= amount.getUnclippedBoundsInRoot().bottom)
        units.performScrollTo().performClick()
        tap("optional")
        ui.onNodeWithText("optional").assertIsDisplayed()
        tap("Freezer")
        ui.onNodeWithText("Freezer").assertIsSelected()
        tap("Add expiry date")
        tap("Choose date")
        ui.runOnIdle {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
            dialog.updateDate(2031, 0, 20)
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ui.onNodeWithText(LocalDate.of(2031, 1, 20).expiryLabel()).performScrollTo().assertIsDisplayed()
        tap("Clear")
        tap("Add expiry date")
        tap("6 months")
        ui.onNodeWithText(LocalDate.now().plusDays(182).expiryLabel()).performScrollTo().assertIsDisplayed()
        val lemon = kitchen.state.value.items.single { it.checked }
        KitchenStore(ui.activity.application).use { it.save(lemon.copy(checked = false)) }
        ui.onNodeWithText("Add to pantry").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.onNodeWithText("Add to pantry").assertIsNotEnabled()
        tap("Back to list")
        ui.onNodeWithText("Put away (1)").assertDoesNotExist()
        assertEquals(lemon.copy(checked = false), kitchen.state.value.items.single { it.id == lemon.id })
    }

    @Test fun accessibleActionsChangeOnlyTheSelectedFoodAndGrocery() {
        val kitchen = display(2f)
        fun action(name: String, label: String) {
            val node = ui.onNodeWithText(name).performScrollTo().fetchSemanticsNode()
            val actions = node.config[SemanticsActions.CustomActions]
            ui.runOnIdle { assertTrue(actions.single { it.label == label }.action()) }
        }
        fun await(predicate: (List<Food>) -> Boolean) = ui.waitUntil(10_000) {
            ui.waitForIdle()
            val state = kitchen.state.value
            !state.busy && predicate(state.items)
        }
        action(beans.name, "Use 50 g")
        await { rows -> rows.any { it.id == beans.id && it.amount == "1150 g" } }
        action(beans.name, "Copy to shopping list")
        await { rows -> rows.any { it.shopping && it.name == beans.name } }
        ui.onNodeWithContentDescription("Shopping").performClick()
        action("Extra virgin olive oil", "Delete")
        await { rows -> rows.none { it.name == "Extra virgin olive oil" } }
        assertEquals(2, kitchen.state.value.items.count { it.name == beans.name })
    }

    @Config(qualifiers = "w820dp-h1180dp-night-mdpi")
    @Test fun tablet() = tour(2f, stacked = false)
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun small() = tour(2f)
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    @Test fun standardPhone() = tour(1f)
    @Test fun phone() = tour(1f)
    @Test fun largeText() = tour(2f)
}
