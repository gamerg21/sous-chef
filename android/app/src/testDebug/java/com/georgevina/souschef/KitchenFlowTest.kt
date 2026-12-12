package com.georgevina.souschef

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class KitchenFlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun await(text: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        await(text)
        ui.onNodeWithText(text).performClick()
    }

    @Test fun groceriesSurviveRecreationAndMoveIntoTheFridge() {
        tap("Shopping")
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Add to list").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Add to list").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Milk")
        ui.onAllNodes(hasSetTextAction())[1].performTextReplacement("2")
        ui.onAllNodes(hasSetTextAction())[2].performTextReplacement("L")
        ui.onNodeWithText("Fridge").assertIsSelected()
        tap("Save")
        await("2 L")
        ui.activityRule.scenario.recreate()
        await("Milk")
        ui.onNode(isToggleable()).performClick()
        tap("Put away (1)")
        await("What do you need?")
        tap("Pantry")
        await("Milk")
        tap("Freezer")
        await("No matches")
        tap("Show all")
        tap("Milk")
        ui.onNodeWithText("2").assertExists()
        tap("Copy to shopping list")
        await("0 of 1 bought")
        tap("Pantry")
        tap("Milk")
        tap("Delete")
        tap("Remove")
        await("What’s in your kitchen?")
        tap("Household")
        ui.onNodeWithText("Open CloudKit test").assertExists()
    }

    @Test fun writeScaleFavoriteEditAndRemoveRecipe() {
        tap("Recipes")
        await("Your recipe book")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        ui.onNodeWithText("Recipe title").performTextInput("Sunday bread")
        ui.onNodeWithText("Servings").performTextInput("2")
        ui.onNodeWithText("One ingredient per line").performTextInput("1½ cups flour")
        ui.onNodeWithText("Add ingredient").performScrollTo().performClick()
        ui.onNodeWithText("One step per line").performScrollTo().performTextInput("Fold dough")
        ui.activityRule.scenario.recreate()
        await("New recipe")
        tap("Save")
        await("1½ cups flour")
        ui.onNodeWithText("Fold dough").assertExists()
        tap("+")
        await("2¼ cups flour")
        ui.onNodeWithContentDescription("Favorite Sunday bread").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Unfavorite Sunday bread").fetchSemanticsNodes().isNotEmpty() }
        tap("Edit")
        ui.onNodeWithText("Recipe title").performTextReplacement("Saturday bread")
        tap("Save")
        await("Saturday bread")
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        tap("Favorites")
        tap("Saturday bread")
        ui.onNodeWithText("Delete recipe").performScrollTo().performClick()
        tap("Delete")
        await("Your recipe book")
    }
}
