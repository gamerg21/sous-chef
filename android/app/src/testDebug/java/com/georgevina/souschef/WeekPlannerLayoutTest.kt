package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class WeekPlannerLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val day = MealPlanner.start(LocalDate.of(2031, 1, 7))
    private val dish = Recipe(title = "Crème pancakes", servings = 2, ingredients = listOf(
        Ingredient("Milk", 300.0, "ml"), Ingredient("Flour", 100.0, "g")))
    private lateinit var kitchen: Kitchen

    private fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }

    private fun display(scale: Float) {
        val app = ui.activity.application
        KitchenStore(app).use {
            it.saveRecipe(dish)
            it.save(Food(name = "Milk", unit = "ml", quantity = 100.toBigDecimal(), shopping = true))
        }
        kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ready()
        ui.setContent {
            val state by kitchen.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    CookPlanner(state, day.atTime(18, 0), 3, kitchen, CookLayout.Single, false, {}, true, {}, {}, null, {}, {}, {})
                }
            }
        }
        ui.waitForIdle()
    }

    private fun addLunch() {
        val button = "Add meal for ${day.label()}"
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(button))
        ui.onNodeWithContentDescription(button).assertIsDisplayed().performClick()
        ui.onNodeWithText("Find a recipe").performTextReplacement("creme")
        fun choose(text: String) {
            ui.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasText(text))
            ui.onNodeWithText(text).assertIsDisplayed().performClick()
        }
        choose("Lunch")
        choose(dish.title)
        ready()
        assertEquals(MealSlot.Lunch, kitchen.state.value.meals.single().slot)
    }

    @Test fun shoppingReviewsIncompatibleUnitsBeforeClaimingCoverage() {
        val app = ui.activity.application
        KitchenStore(app).use {
            it.saveRecipe(dish)
            it.saveMeal(PlannedMeal(dish.id, day))
            it.save(Food(name = "Milk", quantity = 1.toBigDecimal(), unit = "each"))
        }
        kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ready()
        ui.setContent {
            val state by kitchen.state.collectAsState()
            MaterialTheme(colorScheme = kitchenColors()) {
                ShoppingInsights(ShoppingList(state.items), state, kitchen, day, null, CookLayout.Single, false, {}, {})
            }
        }
        ui.onNodeWithText("Review amounts (1)").performScrollTo().performClick()
        ui.onNodeWithText("Milk · Check 300 ml against the pantry units manually.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Add 1 missing for the week").performScrollTo().performClick()
        ready()
        ui.onNodeWithText("Everything for the week is on your list.").assertDoesNotExist()
        ui.onNodeWithText("Your list covers the week.").assertDoesNotExist()
        ui.onNodeWithText("Hide checks").performScrollTo().performClick()
        assertEquals("Flour", kitchen.state.value.items.single { it.shopping }.name)
    }

    @Test fun shoppingCountsUnresolvedMealsAndStacksTripAndWeekAtDoubleText() {
        val app = ui.activity.application
        KitchenStore(app).use {
            it.saveRecipe(dish)
            it.saveMeal(PlannedMeal(dish.id, day))
            it.saveMeal(PlannedMeal(newId(), day.plusDays(6)))
            it.saveMeal(PlannedMeal(dish.id, day, cookedAt = 1L))
            it.saveMeal(PlannedMeal(dish.id, day.plusWeeks(1)))
            it.save(Food(name = "Milk", unit = "ml", quantity = 300.toBigDecimal(), shopping = true, checked = true))
            it.save(Food(name = "Flour", unit = "g", quantity = 100.toBigDecimal(), shopping = true,
                source = "meal-plan", category = "Grains & Rice"))
        }
        kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ready()
        ui.setContent {
            val state by kitchen.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    ShoppingInsights(ShoppingList(state.items), state, kitchen, day, null, CookLayout.Single, false, {}, {})
                }
            }
        }
        val warning = "Some planned recipes are unavailable. Check the plan before shopping."
        ui.onNodeWithText(warning).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Everything for the week is on your list.").assertDoesNotExist()
        val meals = ui.onNodeWithText("meals to cook").assertTextContains("2")
        val needed = ui.onNodeWithText("item for them").assertTextContains("1")
        assertTrue(needed.getUnclippedBoundsInRoot().top >= meals.getUnclippedBoundsInRoot().bottom)
        val trip = ui.onNodeWithText("of 2 in the cart").assertTextContains("1")
        trip.performScrollTo().assertIsDisplayed()
        val ring = ui.onNodeWithTag("tripRing", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(trip.getUnclippedBoundsInRoot().top >= ring.bottom)
        ui.onNodeWithContentDescription("Grains & Rice, 1 item").performScrollTo().assertHeightIsAtLeast(48.dp)
        ui.waitUntil(10_000) { ui.onAllNodesWithText(dish.title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(dish.title).performScrollTo().assertIsDisplayed()
    }

    @Test fun doubleTextEditorKeepsAllFourMealSlotsAndNotesReachable() {
        display(2f)
        addLunch()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Edit meal"))
        ui.onNodeWithText("Edit meal").performScrollTo().performClick()
        for (choice in MealSlot.entries) {
            ui.onNodeWithText(choice.name).performScrollTo().assertIsDisplayed().performClick()
        }
        ui.onNodeWithContentDescription("Increase Servings").performScrollTo().performClick()
        ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("Picnic")
        ui.onNodeWithText("Save").assertIsDisplayed().performClick()
        ready()
        val saved = kitchen.state.value.meals.single()
        assertEquals("Picnic", saved.note)
        assertEquals(MealSlot.Snack, saved.slot)
        assertEquals(3, saved.servings)
    }

    @Test fun doubleTextPickerAndWeekControlsSurviveReflow() {
        display(2f)
        ui.onNodeWithContentDescription("Next week").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("This week").assertIsDisplayed().performClick()
        addLunch()
        ui.runOnIdle { kitchen.shopWeek(day, "former-kitchen") { fail("Unexpected kitchen update") } }
        ready()
        assertEquals("100 ml", kitchen.state.value.items.single().amount)
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add week to shopping"))
        ui.onNodeWithText("Add week to shopping").assertIsDisplayed().performClick()
        ready()
        assertEquals("Added 1 and topped up 1 on your list", ShadowToast.getTextOfLatestToast())
        ui.onNodeWithText("Everything for the week is on your list").performScrollTo().assertIsDisplayed()
        val saved = kitchen.state.value.items
        assertEquals(2, saved.size)
        assertEquals("300 ml", saved.single { it.name == "Milk" }.amount)
    }

    @Config(qualifiers = "w568dp-h320dp-land-mdpi")
    @Test fun landscapePickerScrollsPastMealChoicesToTheResults() {
        display(1.5f)
        addLunch()
    }
}
