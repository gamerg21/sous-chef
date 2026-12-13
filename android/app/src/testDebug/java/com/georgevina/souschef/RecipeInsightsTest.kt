package com.georgevina.souschef

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalDate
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
class RecipeInsightsTest {
    @get:Rule val ui = createComposeRule()
    private val today = LocalDate.now()
    private val pear = Recipe(title = "Roasted pears with cinnamon and toasted almonds", tags = listOf("Dessert"),
        ingredients = listOf(Ingredient("Pears", 120.0, "g")))
    private val rest = List(4) { Recipe(title = "Plate $it") }
    private val state = KitchenState(recipes = listOf(pear) + rest,
        plans = mapOf(pear.id to CookingPlan(emptyList(), listOf("Check weight"), emptyList(), 1)),
        meals = List(10) { PlannedMeal(pear.id, today.minusDays(it.toLong())) })
    private var selected by mutableStateOf("")
    private var opened: Recipe? = null

    private fun show(scale: Float, direction: LayoutDirection = LayoutDirection.Ltr) {
        var period by mutableStateOf(RecipePeriod.Month)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalLayoutDirection provides direction) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    val stats = remember(period) { RecipeStats(state, today, 3, period) }
                    RecipeInsights(stats, CookLayout.Single, {}, selected,
                        { selected = if (selected == it) "" else it }, period, { period = it }, { opened = it })
                }
            }
        }
    }

    @Test fun aQuantityCheckStaysInTheReadyFilterWithAWarning() {
        show(1f)
        val ready = ui.onNodeWithText("recipe ready to cook")
        ready.assertTextContains("1").assertTextContains("Check amounts for 1 recipe.").assertIsNotSelected()
        ready.performClick().assertIsSelected()
        assertEquals("ready", selected)
        ready.performClick().assertIsNotSelected()
        assertEquals("", selected)
    }

    @Config(sdk = [34], qualifiers = "w450dp-h900dp-mdpi")
    @Test fun expiryCaptionFitsInsideTheTappableCard() {
        show(1f)
        val expiry = "use food expiring soon"
        val tile = ui.onNodeWithText(expiry).getUnclippedBoundsInRoot()
        val label = ui.onNodeWithText(expiry, useUnmergedTree = true)
        label.assertIsDisplayed().assertHeightIsAtLeast(16.dp)
        assertTrue(label.getUnclippedBoundsInRoot().bottom <= tile.bottom)
    }

    @Test fun narrowTilesStackBeforeTextReachesDoubleSize() {
        show(1.3f)
        val first = ui.onNodeWithText("almost there")
        val second = ui.onNodeWithText("use food expiring soon")
        assertTrue(second.getUnclippedBoundsInRoot().top >= first.getUnclippedBoundsInRoot().bottom)
        second.performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        assertEquals("expiring", selected)
    }

    @Test fun largeRtlRowsKeepCountsBelowTitlesAndThePeriodAndTagReachable() {
        show(2f, LayoutDirection.Rtl)
        val title = ui.onNodeWithText(pear.title, useUnmergedTree = true)
        val count = ui.onNodeWithText("10×", useUnmergedTree = true)
        count.performScrollTo().assertIsDisplayed()
        assertTrue(count.getUnclippedBoundsInRoot().top >= title.getUnclippedBoundsInRoot().bottom)
        ui.onNodeWithText("This week").performScrollTo().assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        ui.onNodeWithText("This month").assertIsNotSelected()
        ui.onNodeWithContentDescription("Rank 1, ${pear.title}, 8 times").performScrollTo().performClick()
        assertEquals(pear, opened)
        ui.onNodeWithText("Show all 1 popular").performScrollTo().performClick()
        ui.onNodeWithText("Showing popular recipes").assertIsSelected().performClick()
        ui.onNodeWithText("Newly added").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("Dessert · 1").performScrollTo().assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        assertEquals("tag:Dessert", selected)
    }
}
