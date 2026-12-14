package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
                EditConflictDialog(listOf(EditConflict("Notes", "Fresh leaves", "Mint tea"),
                    EditConflict("Amount", "3 boxes", "1 bag")), false, {}, { mine = it })
            }
        }
        for (text in listOf("Review changes", "Fresh leaves", "1 bag", "Use my changes",
                            "Use household changes", "Keep editing")) {
            ui.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithText("Use household changes").performScrollTo().performClick()
        assertEquals(false, mine)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun customTimerFitsAtDoubleSizeAndCanAdjustByMinutesWithHalfMinuteOffsets() {
        var started: CookTimer? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                androidx.compose.material3.MaterialTheme { CustomTimer(2, {}) { started = it } }
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
        for (label in listOf("+30s", "+1m", "+5m", "+15m", "Clear")) {
            val node = ui.onNodeWithText(label, useUnmergedTree = true).performScrollTo()
            val layouts = mutableListOf<TextLayoutResult>()
            node.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(2f, layout.layoutInput.density.fontScale)
            assertEquals(label, 1, layout.lineCount)
            // Wrap-content buttons can report the parent's available width.
            // Check the actual glyph bounds against the measured button label.
            assertTrue(label, !layout.isLineEllipsized(0) && !layout.didOverflowHeight &&
                layout.getLineLeft(0) >= -1 && layout.getLineRight(0) <= layout.size.width + 1)
        }
        val dial = ui.onNodeWithContentDescription("Timer length")
        fun adjust(label: String) {
            val changes = dial.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            ui.runOnIdle { assertTrue(changes.single { it.label == label }.action()) }
        }
        dial.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5 minutes"))
        tap("Clear")
        ui.onNodeWithText("Clear").assertIsNotEnabled()
        ui.onNodeWithText("Set a time").performScrollTo().assertIsNotEnabled()
        dial.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not set"))
        tap("+30s")
        adjust("Add one minute")
        dial.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 minute 30 seconds"))
        adjust("Subtract one minute")
        dial.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "30 seconds"))
        dial.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(43200f)) }
        dial.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "12 hours"))
        ui.onNodeWithText("+15m").performScrollTo().assertIsNotEnabled()
        tap("Start timer · 12:00:00")
        assertEquals("Step 2", started?.label)
        assertEquals(43200, started?.seconds)
        assertEquals(1, started?.customStep)
    }

    private fun tour(scale: Float, stacked: Boolean = scale > 1f) {
        display(scale)

        ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 to buy")).assertIsDisplayed()
        ui.onNodeWithContentDescription("Add food").assertIsDisplayed()
        ui.onNodeWithText("Freezer · 1").assertIsDisplayed()
        val preview = hasTestTag("soon-${beans.id}")
        ui.onNodeWithTag("pantryList").performScrollToNode(preview)
        ui.onNode(preview).performScrollTo().assertTextContains("Expires tomorrow")
        assertPlacement(beans.name, beans.amount, stacked, preview)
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
                    ui.onNodeWithContentDescription("Add recipe").performClick()
                    ui.onNodeWithText("Scan a recipe").performScrollTo().assertIsDisplayed()
                    ui.onNodeWithText("Recipe ideas").performScrollTo().assertIsDisplayed()
                    ui.onNodeWithText("Paste recipe text").performScrollTo().performClick()
                    ui.onNodeWithText("Recipe text").assertExists()
                    ui.onNodeWithText("Cancel").performClick()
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

    private fun assertPlacement(name: String, detail: String, stacked: Boolean, row: SemanticsMatcher? = null) {
        fun inRow(text: String) = if (row == null) hasText(text) else hasText(text) and hasAnyAncestor(row)
        val title = ui.onAllNodes(inRow(name), useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val label = ui.onNode(inRow(detail), useUnmergedTree = true)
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
                "Exact alarms", "Daily expiry reminder", "Lock screen countdown", "Repeat timer sound", "Android notification settings")) {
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

    @Config(qualifiers = "w669dp-h1100dp-mdpi")
    @Test fun mediumPantryWithoutDatesCountsOnlyStockAndDoesNotRateFreshness() {
        val today = LocalDate.now()
        val state = KitchenState(items = listOf(Food(name = "Tea"), Food(name = "Coffee"),
            Food(name = "Gone", quantity = java.math.BigDecimal.ZERO, expires = today),
            Food(name = "Cart", shopping = true, expires = today)))
        val stats = PantryStats(state, today, 3)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                PantryGlanceStrip(stats, null, false) { _, _ -> }
            }
        }
        ui.onNodeWithTag("glanceStock").assertTextContains("2")
        ui.onNodeWithTag("glanceSoon").assertTextContains("0")
        ui.onNodeWithTag("glanceFresh").assertTextContains("2").assertTextContains("without a date")
        ui.onNodeWithText("0%").assertDoesNotExist()
    }

    @Config(qualifiers = "w669dp-h680dp-mdpi")
    @Test fun mediumPantryReturnsToTheSameExpiryRowAfterCancel() {
        display(2f)
        ui.onNodeWithText("See all").performClick()
        fun panel(label: String) = ui.onNode(hasText(label) and hasAnyAncestor(isDialog()))
        val start = panel(beans.name).getUnclippedBoundsInRoot()
        val before = panel(beans.name).performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Scroll should move the expiry row", before.top < start.top)
        panel(beans.name).performClick()
        ui.onNodeWithText("Food name").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        val after = panel(beans.name).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(before.top.value, after.top.value, 1f)
    }

    @Config(qualifiers = "w320dp-h640dp-mdpi")
    @Test fun narrowPantryMovesDatesBelowNamesAndKeepsTheFifthLotReachable() {
        val today = LocalDate.now()
        val foods = (1..6).map { Food(name = "Sourdough loaf $it", expires = today.plusDays(1)) }
        val stats = PantryStats(KitchenState(items = foods), today, 3)
        var tapped: Food? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                PantryInsights(stats, true, today, 3, CookLayout.Single, {}, null, false, { _, _ -> }, { tapped = it })
            }
        }
        val title = "Sourdough loaf 5"
        ui.onNodeWithText("Sourdough loaf 6").assertDoesNotExist()
        ui.onNodeWithText(title).performScrollTo().assertTextContains("Tomorrow")
        val name = ui.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val date = ui.onAllNodesWithText("Tomorrow", useUnmergedTree = true)[4].getUnclippedBoundsInRoot()
        assertTrue(date.top >= name.bottom)
        ui.onNodeWithText(title).performClick()
        assertEquals(foods[4], tapped)
        ui.onNodeWithText("Freezer · 0").performScrollTo().assertIsDisplayed()
    }

    @Config(qualifiers = "w669dp-h1100dp-mdpi")
    @Test fun mediumPantrySummarySwitchesScopesAndKeepsSearchWhenCleared() {
        display(1f)
        val stock = ui.onNodeWithTag("glanceStock").assertTextContains("4")
        val soon = ui.onNodeWithTag("glanceSoon").assertTextContains("2")
        val ready = ui.onNodeWithTag("glanceReady").assertTextContains("1")
        val fresh = ui.onNodeWithTag("glanceFresh").assertTextContains("0%")
        val bounds = listOf(stock, soon, ready, fresh).map { it.assertIsDisplayed().getUnclippedBoundsInRoot() }
        assertEquals(1, bounds.map { it.top }.distinct().size)
        assertTrue(bounds.zipWithNext().all { (a,b) -> a.right < b.left })
        soon.performClick().assertIsSelected()
        ui.onNodeWithText("Showing what to use soon").assertIsDisplayed()
        ui.onNodeWithTag("stock-${beans.id}").assertIsDisplayed()
        ui.onNodeWithTag("soon-${beans.id}").assertDoesNotExist()
        val fridge = ui.onNodeWithText("Fridge · 1").performClick().assertIsSelected()
        soon.assertIsNotSelected()
        ui.onNodeWithText("Showing Fridge").assertIsDisplayed()
        ui.onNodeWithTag("pantrySearch").performTextReplacement("cannellini")
        ui.onNodeWithText("No matches").assertExists()
        ui.onNodeWithText("Show all").performClick()
        fridge.assertIsNotSelected()
        ui.onNodeWithTag("pantrySearch").assertTextContains("cannellini")
        ui.onNodeWithTag("stock-${beans.id}").assertIsDisplayed()
        ui.onNodeWithText("See all").performClick()
        ui.onNode(isDialog()).assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithTag("pantrySearch").assertTextContains("cannellini")
    }

    @Config(qualifiers = "w669dp-h1100dp-mdpi")
    @Test fun mediumWindowPairsEachGroupAndProtectsCellsFromSwipes() {
        val kitchen = display(1f)
        val foods = kitchen.state.value.items
        val spinach = foods.single { it.name == "Baby spinach" }
        val bread = foods.single { it.name == "Sourdough bread" }
        fun cell(section: String, food: Food) = ui.onNodeWithTag("$section-${food.id}").assertIsDisplayed()
        fun pair(section: String, a: Food, b: Food) {
            val left = cell(section, a).getUnclippedBoundsInRoot()
            val right = cell(section, b).getUnclippedBoundsInRoot()
            assertEquals(left.top, right.top)
            assertTrue(left.right < right.left)
            assertTrue((left.right - left.left).value >= 250f)
        }
        pair("soon", spinach, beans)
        pair("stock", beans, bread)
        val single = cell("stock", spinach).getUnclippedBoundsInRoot()
        val pairStart = cell("stock", beans).getUnclippedBoundsInRoot()
        assertEquals(pairStart.right - pairStart.left, single.right - single.left)
        cell("soon", beans).performTouchInput { swipeLeft() }
        ui.waitForIdle()
        cell("soon", beans).performTouchInput { longClick() }
        ui.onNodeWithText("Use 50 g").performClick()
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.items.single { it.id == beans.id }.amount == "1150 g" }
        cell("stock", beans).assertTextContains("1150 g")
        cell("soon", beans).assertTextContains("1150 g")
        assertEquals(spinach, kitchen.state.value.items.single { it.id == spinach.id })
        assertEquals(bread, kitchen.state.value.items.single { it.id == bread.id })
    }

    @Config(qualifiers = "w669dp-h1100dp-mdpi")
    @Test fun mediumWindowUsesSingleRowsAtLargeTextSizes() {
        val kitchen = display(1.5f)
        val spinach = kitchen.state.value.items.single { it.name == "Baby spinach" }
        val first = ui.onNodeWithTag("soon-${spinach.id}").getUnclippedBoundsInRoot()
        val second = ui.onNodeWithTag("soon-${beans.id}").getUnclippedBoundsInRoot()
        assertEquals(first.left, second.left)
        assertTrue(second.top > first.bottom)
    }

    @Test fun locationSelectionScopesNewFoodAndTogglesOff() {
        display(2f)
        val freezer = ui.onNodeWithText("Freezer · 1")
        freezer.performClick().assertIsSelected()
        ui.onNodeWithText(beans.name).assertDoesNotExist()
        freezer.performClick().assertIsNotSelected()
        ui.onNodeWithTag("pantryList").performScrollToNode(hasTestTag("stock-${beans.id}"))
        ui.onNodeWithTag("stock-${beans.id}").assertTextContains(beans.name)
        ui.onNodeWithTag("pantryList").performScrollToIndex(0)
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

    @Test fun groceriesRevealOnlyDeleteAndDropStaleActionsInBothDirections() {
        val app = ui.activity.application
        val milk = Food(name = "Milk", shopping = true, unit = "ml", quantity = 300.toBigDecimal())
        val oats = Food(name = "Oats", shopping = true, checked = true)
        KitchenStore(app).use { it.save(milk); it.save(oats) }
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
                .also { it.setup.complete() }
        }
        var rtl by androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides
                    if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, if (rtl) 2f else 1f),
            ) { SousChef(kitchen) }
        }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Shopping, kitchen = "local")) }
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Milk").fetchSemanticsNodes().isNotEmpty() }
        fun reveal(name: String, right: Boolean) {
            ui.onNodeWithText(name).performScrollTo().performTouchInput {
                swipe(center, center.copy(x = width * if (right) .88f else .12f), 400)
            }
            ui.waitForIdle()
        }
        val remove = ui.onNodeWithContentDescription("Delete Milk")
        reveal("Milk", true)
        remove.assertDoesNotExist()
        reveal("Milk", false)
        remove.assertIsDisplayed()
        reveal("Oats", false)
        remove.assertDoesNotExist()
        ui.onNodeWithContentDescription("Delete Oats").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close actions for Oats").performClick()
        reveal("Milk", false)
        val changed = milk.copy(quantity = 600.toBigDecimal())
        ui.runOnIdle { kitchen.save(changed) }
        ready()
        remove.assertDoesNotExist()
        assertEquals(setOf(changed, oats), kitchen.state.value.items.toSet())
        ui.runOnIdle { rtl = true }
        reveal("Milk", false)
        remove.assertDoesNotExist()
        reveal("Milk", true)
        remove.assertIsDisplayed().performClick()
        ready()
        assertEquals(listOf(oats), kitchen.state.value.items)
    }

    @Test fun partialPantrySwipeOffersBothChoicesAndReversesInRtl() {
        val app = ui.activity.application
        val milk = Food(name = "Milk", unit = "ml", quantity = 300.toBigDecimal(), expires = LocalDate.now())
        KitchenStore(app).use { it.save(milk) }
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
                .also { it.setup.complete() }
        }
        var rtl by androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides
                    if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, if (rtl) 2f else 1f),
            ) { SousChef(kitchen) }
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun swipe(prefix: String, right: Boolean) {
            val target = hasTestTag("$prefix-${milk.id}")
            ui.onNodeWithTag("pantryList").performScrollToNode(target)
            ui.onNode(target).performScrollTo().performTouchInput {
                swipe(center, center.copy(x = width * if (right) .87f else .13f), 380)
            }
            ui.waitForIdle()
        }
        val use = ui.onNodeWithContentDescription("Use 50 ml of Milk")
        val add = ui.onNodeWithContentDescription("Add 50 ml to Milk")
        val toList = ui.onNodeWithContentDescription("Add Milk to shopping list")
        val remove = ui.onNodeWithContentDescription("Delete Milk")
        swipe("soon", true)
        use.assertIsDisplayed()
        add.assertIsDisplayed()
        assertEquals(listOf(milk), kitchen.state.value.items)
        swipe("stock", false)
        use.assertDoesNotExist()
        remove.assertIsDisplayed()
        toList.assertIsDisplayed()
        ui.runOnIdle { kitchen.save(milk.copy(note = "Edited elsewhere")) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        remove.assertDoesNotExist()
        assertEquals("Edited elsewhere", kitchen.state.value.items.single().note)
        ui.runOnIdle { rtl = true }
        swipe("soon", false)
        use.assertIsDisplayed()
        add.assertIsDisplayed().performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.items.single().amount == "350 ml" }
        swipe("soon", true)
        remove.assertIsDisplayed()
        toList.assertIsDisplayed().performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.items.size == 2 }
        assertTrue(kitchen.state.value.items.single { it.shopping }.unspecified)
        assertEquals("350 ml", kitchen.state.value.items.single { !it.shopping }.amount)
    }

    @Test fun accessibleActionsChangeOnlyTheSelectedFoodAndGrocery() {
        val kitchen = display(2f)
        fun action(name: String, label: String) {
            val target = if (name == beans.name) {
                val match = hasTestTag("stock-${beans.id}") and hasText(name)
                ui.onNodeWithTag("pantryList").performScrollToNode(match)
                match
            } else hasText(name)
            val node = ui.onNode(target).performScrollTo().fetchSemanticsNode()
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
