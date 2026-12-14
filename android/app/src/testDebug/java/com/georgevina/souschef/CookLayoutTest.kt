package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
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
@Config(sdk = [34], qualifiers = "w820dp-h1180dp")
class CookLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val recipe = Recipe(title = "Tossed salad",
        ingredients = listOf(Ingredient("Lemons"), Ingredient("Potatoes")),
        steps = listOf(RecipeStep("Zest a lemon for 5 minutes."), RecipeStep("Toss the potatoes in oil.")))

    // Keep layout fixtures out of the local kitchen restored by MainActivity.
    private val key = HouseholdKey(recipe.id, recipe.id, TEST_ZONE, false, "development")
    private lateinit var selection: KitchenSelection
    private var previous: KitchenSource? = null

    @org.junit.Before fun isolateFixture() {
        selection = KitchenSelection(ui.activity.application)
        previous = selection.current()
        selection.select(key)
    }

    @org.junit.After fun removeFixture() {
        selection.select(previous)
        val app = ui.activity.application
        ui.activityRule.scenario.close()
        app.deleteDatabase(key.database)
    }

    private fun display(layout: CookLayout, timers: List<CookTimer> = emptyList(),
                        details: androidx.compose.runtime.State<Boolean>? = null): Kitchen {
        // The default AndroidViewModelFactory can cache an Application from
        // an earlier Robolectric sandbox. Bind to this activity's storage.
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity,
                ViewModelProvider.AndroidViewModelFactory(ui.activity.application))[Kitchen::class.java]
        }
        assertEquals(key, kitchen.currentHousehold)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.session(CookSession(recipe.id, 1.0, page = 1, timers = timers)) }
        ready()
        ui.setContent {
            val state by kitchen.state.collectAsState()
            androidx.compose.runtime.CompositionLocalProvider(LocalDeviceModel provides model) {
                MaterialTheme {
                    if (details?.value == true) RecipeDetail(recipe, state, kitchen, {}, {})
                    else state.session?.let { CookPages(it, recipe, state, kitchen, layout, 12.dp) }
                }
            }
        }
        return kitchen
    }

    private val model = object : DeviceModel {
        var available = false
        override suspend fun status() = if (available) ModelStatus.Available else ModelStatus.Unavailable
        override suspend fun download(progress: (Long) -> Unit) = error("No download")
        override suspend fun generate(prompt: String, tokens: Int): String {
            check(recipe.title in prompt && "Lemons" in prompt)
            return "Add the lemon zest."
        }
    }

    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    @Test fun askFromRecipeAndCookingDoesNotChangeTheSession() {
        val detail = androidx.compose.runtime.mutableStateOf(true)
        model.available = true
        val kitchen = display(CookLayout.Single, details = detail)
        val before = kitchen.state.value.session
        ui.onNodeWithContentDescription("Recipe actions").performClick()
        ui.onNodeWithText("Ask Sous Chef").performClick()
        ui.onNodeWithText("Add to Plan").assertDoesNotExist()
        ui.onNodeWithText("How do I make this ahead?").performClick()
        ui.onNodeWithText("Add the lemon zest.").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close chat").performClick()
        ui.runOnIdle { detail.value = false }
        ui.onNodeWithContentDescription("Ask Sous Chef").assertIsDisplayed().performClick()
        ui.onNodeWithText("Add the lemon zest.").assertDoesNotExist()
        ui.onNodeWithText("Ask about Tossed salad").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close chat").performClick()
        ui.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        assertEquals(before, kitchen.state.value.session)
    }

    @Config(sdk = [34], qualifiers = "w320dp-h640dp")
    @Test fun smallPhoneKeepsTheStepBetweenBothControlsWhileTheInstructionsScroll() {
        val kitchen = display(CookLayout.Single)
        val back = ui.onNodeWithContentDescription("Back")
        val next = ui.onNodeWithContentDescription("Next")
        val counter = ui.onNodeWithText("Step 1 of 2")
        val center = counter.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val left = back.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val right = next.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(center.x > left.right && center.x < right.left)
        assertTrue(center.y in left.top..left.bottom && center.y in right.top..right.bottom)
        next.performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.page == 2 }
        ui.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        back.performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.page == 1 }
        counter.assertIsDisplayed()
    }

    private var now = System.currentTimeMillis()

    private fun paused(vararg timers: CookTimer): Kitchen {
        val app = ui.activity.application
        org.robolectric.Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity,
                ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle {
            kitchen.setup.complete()
            kitchen.session(CookSession(recipe.id, 1.0, page = 1, showing = false, timers = timers.toList()))
        }
        ready()
        ui.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalTimerNow provides { now }) { SousChef(kitchen) }
        }
        ui.waitForIdle()
        return kitchen
    }

    private fun elapse(seconds: Long) {
        ui.runOnIdle { now += seconds * 1_000L }
        ui.mainClock.advanceTimeBy(1_100)
        ui.waitForIdle()
    }

    @Test fun pausedTimersAlertOverAnEditorAndOpenWithoutLosingTheDraft() {
        val rice = CookTimer("Rice", 60, now, 0)
        val beans = CookTimer("Beans", 60, now, 0)
        val later = CookTimer("Stock", 180, now, 0)
        val kitchen = paused(rice, beans, later)
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved basil")
        elapse(61)
        ui.onNodeWithText("2 timers done").assertIsDisplayed()
        ui.onNodeWithText("Unsaved basil").assertExists()
        ui.onNodeWithContentDescription("Dismiss timer alert").assertIsDisplayed().performClick()
        ui.onNodeWithText("2 timers done").assertDoesNotExist()
        assertEquals(listOf(rice, beans, later), kitchen.state.value.session!!.timers)
        elapse(120)
        ui.onNodeWithText("Stock done").assertIsDisplayed()
        ui.onNodeWithText("Open Cook").assertIsEnabled().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Step 1 of 2").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Open Cook").assertDoesNotExist()
        ui.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Unsaved basil").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Open Cook").assertDoesNotExist()
        assertTrue(kitchen.state.value.items.isEmpty())
    }

    @Test fun mutedTimersDoNotReplayAcrossStopOrHideAReplacementDeadline() {
        val first = CookTimer("Pasta", 60, now, 0)
        val second = CookTimer("Pasta", 120, now, 0)
        val third = CookTimer("Stock", 180, now, 0)
        val kitchen = paused(first, second, third)
        ui.onNodeWithContentDescription("Settings").performClick()
        elapse(61)
        ui.onNodeWithText("Pasta (1 min) done").assertIsDisplayed()
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        now += 65_000L
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.waitForIdle()
        ui.onNodeWithText("Open Cook").assertDoesNotExist()
        elapse(60)
        ui.onNodeWithText("Stock done").assertIsDisplayed()
        ui.runOnIdle { kitchen.session(null) }
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session == null }
        ui.onNodeWithText("Open Cook").assertDoesNotExist()
    }

    @Config(sdk = [34], qualifiers = "w320dp-h640dp")
    @Test fun timerBannerReflowsAtDoubleTextSizeAndDismissesWithoutOpeningCook() {
        var dismissed = false
        ui.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(density.density, 2f)) {
                MaterialTheme {
                    TimerBanner("Rice done", "Lemon rice", enabled = true,
                        dismiss = { dismissed = true }, open = { error("Unexpected resume") })
                }
            }
        }
        val title = ui.onNodeWithText("Rice done").assertIsDisplayed()
        val open = ui.onNodeWithText("Open Cook").assertIsDisplayed()
        assertTrue(open.fetchSemanticsNode().boundsInRoot.top >= title.fetchSemanticsNode().boundsInRoot.bottom)
        ui.onNodeWithContentDescription("Dismiss timer alert").assertIsDisplayed().performClick()
        assertTrue(dismissed)
    }

    @Test fun resumeBarNamesTheNextTimerAndAnnouncesItsRemainingTimeInWords() {
        paused(CookTimer("Rice", 120, now, 0), CookTimer("Rice", 60, now, 0))
        ui.onNode(hasText("Tossed salad") and hasText("Resume · Step 1 of 2") and
            hasText("Rice (1 min) timer, 1 minute left")).assertIsDisplayed()
        elapse(61)
        ui.onNodeWithContentDescription("Dismiss timer alert").performClick()
        ui.onNode(hasText("Rice (2 min) timer, 59 seconds left") and hasText("1 done")).assertIsDisplayed()
        elapse(60)
        ui.onNodeWithContentDescription("Dismiss timer alert").performClick()
        ui.onNodeWithText("2 done").assertIsDisplayed()
        ui.onNodeWithText("seconds left", substring = true).assertDoesNotExist()
    }

    @Test fun enabledFinishChannelUsesTheSystemInsteadOfShowingTwoAlerts() {
        paused(CookTimer("Peas", 60, now, 0))
        val app = ui.activity.application
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java)!!)
            .setNotificationsEnabled(true)
        assertTrue(app.alertAccess().canFinish)
        elapse(61)
        ui.onNodeWithText("1 done").assertIsDisplayed()
        ui.onNodeWithText("Open Cook").assertDoesNotExist()
    }

    @Test fun editedStepShowsTheEarlierTimerUntilDismissedEvenOnTheFold() {
        val earlier = CookTimer("Step 1", 120, System.currentTimeMillis() - 130_000)
        val current = CookTimer("Step 1", 300)
        val kitchen = display(CookLayout.Stacked, listOf(earlier, current))
        ui.onNodeWithText("Earlier 2-minute timer done").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Timer running ·", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Step 1 (5 min)").assertExists()
        ui.onNodeWithContentDescription("Remove Step 1 (2 min) timer").performScrollTo().performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.timers == listOf(current) }
        ui.onNodeWithText("Earlier 2-minute timer done").assertDoesNotExist()
        ui.onNodeWithContentDescription("Remove Step 1 timer").assertExists()
    }

    @Test fun wideCookingShowsGatheringAndSwipeableStepsTogether() {
        val kitchen = display(cookLayout(820f, false))
        ui.onNodeWithContentDescription("Ask Sous Chef").assertDoesNotExist()
        ui.onNodeWithText("Gather 2 ingredients").assertIsDisplayed()
        ui.onNodeWithText("Up next").assertIsDisplayed()
        ui.onNodeWithText("Lemons").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.onNodeWithText("1 more to gather").assertIsDisplayed()
        ui.onNodeWithText(recipe.steps.first().text).performTouchInput { swipeLeft() }
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.page == 2 }
        ui.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        ui.onNodeWithText("1 more to gather").assertIsDisplayed()
    }

    @Config(sdk = [34], qualifiers = "w669dp-h951dp")
    @Test fun horizontalFoldHasStepsAboveBoardAndRestoresGatheringAfterDismissal() {
        val timer = CookTimer("Zest", 30, started = System.currentTimeMillis() - 60_000, customStep = 0)
        val kitchen = display(cookLayout(669f, true), listOf(timer))
        ui.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        ui.onNodeWithText("Done").assertIsDisplayed()
        ui.onNodeWithText("Zest done").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Up next").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Remove Zest timer").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.timers?.isEmpty() == true }
        ui.onNodeWithText("Gather 2 ingredients").assertIsDisplayed()
    }

    @Config(sdk = [34], qualifiers = "w669dp-h951dp")
    @Test fun stackedInsightsShowBothGroupsAboveTheListAndRelayTaps() {
        val layout = cookLayout(669f, true)
        val choice = androidx.compose.runtime.mutableStateOf("")
        val state = KitchenState(recipes = listOf(recipe),
            plans = mapOf(recipe.id to CookingPlan(recipe.ingredients, emptyList(), emptyList(), 0)))
        val stats = RecipeStats(state, java.time.LocalDate.now(), 3, RecipePeriod.Week)
        ui.setContent {
            MaterialTheme {
                GlancePanes(layout, false, {}, insights = {
                    RecipeInsights(stats, layout, {}, choice.value, { choice.value = it }, RecipePeriod.Week, {}, {})
                }) {
                    androidx.compose.material3.Text("Library " + choice.value)
                }
            }
        }
        ui.onNodeWithText("Popular").assertIsDisplayed()
        ui.onNodeWithText("almost there").assertIsDisplayed().performClick()
        ui.onNodeWithText("Library almost").assertIsDisplayed()
    }

    @Test fun windowAndIngredientRulesMatchTheReferenceExamples() {
        assertEquals(CookLayout.Single, cookLayout(440f, false))
        assertEquals(CookLayout.Single, cookLayout(466f, true))
        assertEquals(CookLayout.Single, cookLayout(678f, false))
        assertEquals(CookLayout.Beside, cookLayout(951f, false))
        assertEquals(CookLayout.Stacked, cookLayout(669f, true))
        assertEquals(CookLayout.Stacked, cookLayout(820f, true))
        val step = RecipeStep("Toss the potatoes with olive oil, zest a lemon and add the berries.")
        for (name in listOf("Potatoes", "Olive oil", "Lemons", "berry")) assertTrue(step.mentions(Ingredient(name)))
        assertFalse(step.mentions(Ingredient("Garlic")))
    }
}
