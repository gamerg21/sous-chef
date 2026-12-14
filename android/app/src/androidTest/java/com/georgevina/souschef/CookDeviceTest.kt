package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CookDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun nextStep() {
        ui.onNode(hasContentDescription("Next") or hasText("Next")).assertIsDisplayed().assertIsEnabled().performClick()
    }

    private val model = object : DeviceModel {
        override suspend fun status() = ModelStatus.Unavailable
        override suspend fun download(progress: (Long) -> Unit) = error("Unexpected download")
        override suspend fun generate(prompt: String, tokens: Int) = error("Unexpected model request")
    }

    @Test fun plannedCookPausesReopensOfflineAndUpdatesStockOnce() = cook(ownerFinished = false)
    @Test fun ownerFinishedDuringPauseMovesTimersAndBlocksSecondDeduction() = cook(ownerFinished = true)

    @Test fun pausedCountdownFinishesOverAPantryDraftAndReopensTheSavedStep() {
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val recipe = Recipe(title = "Lemon rice", steps = listOf(RecipeStep("Rest for 8 seconds.")))
        val models = ViewModelStore()
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
                // Exercise the in-app fallback even on test devices with alerts enabled.
                override fun getSystemService(name: String): Any? =
                    if (name == android.content.Context.NOTIFICATION_SERVICE) null else super.getSystemService(name)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            KitchenStore(app, key).use { db ->
                db.saveRecipe(recipe)
                // A second countdown must retain its deadline through both pauses.
                db.updateSession(CookSession(recipe.id, 1.0, page = 1, showing = false,
                    timers = listOf(CookTimer("Stock", 600))))
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun await(text: String) = ui.waitUntil(14_000) {
                ui.waitForIdle()
                check(!kitchen.state.value.error)
                !kitchen.state.value.busy && ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(text: String) {
                await(text)
                ui.onNodeWithText(text).assertIsEnabled().performClick()
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalDeviceModel provides model) {
                        if (visible) SousChef(kitchen)
                    }
                }
                tap("Resume · Step 1 of 1")
                tap("Start 8-second timer")
                ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.session?.timers?.size == 2 }
                val timers = requireNotNull(kitchen.state.value.session).timers
                val deadline = timers.single { it.label == "Step 1" }.ends
                ui.onNodeWithContentDescription("Close").assertIsEnabled().performClick()
                await("Resume · Step 1 of 1")
                ui.onNodeWithContentDescription("Add food").performClick()
                ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved basil")
                assertTrue(System.currentTimeMillis() < deadline)
                await("Step 1 done")
                assertTrue(System.currentTimeMillis() >= deadline)
                ui.onNodeWithText("Unsaved basil").assertExists()
                ui.onNodeWithText("Step 1 done").assertIsDisplayed()
                val alert = ui.onNodeWithContentDescription("Dismiss timer alert").assertIsDisplayed()
                val save = ui.onNodeWithText("Save").assertIsDisplayed()
                assertTrue(alert.fetchSemanticsNode().boundsInRoot.top > save.fetchSemanticsNode().boundsInRoot.bottom)
                if (InstrumentationRegistry.getArguments().getString("captureTimerBanner") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "timer-banner-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Open Cook")
                await("Timer done")
                ui.onNodeWithText("Step 1 of 1").assertIsDisplayed()
                ui.onNodeWithText("Open Cook").assertDoesNotExist()
                ui.onNodeWithContentDescription("Close").performClick()
                await("Unsaved basil")
                ui.onNodeWithText("Open Cook").assertDoesNotExist()
                KitchenStore(app, key).use { db ->
                    assertTrue(db.items().isEmpty())
                    val saved = requireNotNull(db.cookSession())
                    assertEquals(timers, saved.timers)
                    assertFalse(saved.showing)
                    assertEquals(1, saved.page)
                }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun syncWhilePausedMovesTheTimerButDoesNotRetimeIt() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val rice = Ingredient("Rice", 100.0, "g")
        val simmer = RecipeStep("Simmer for 5 minutes.")
        val recipe = Recipe(title = "Lemon rice", servings = 2, ingredients = listOf(rice),
            steps = listOf(simmer, RecipeStep("Season the rice.")))
        val meal = PlannedMeal(recipe.id, LocalDate.now(), servings = 4)
        fun snapshot(dish: Recipe, plan: PlannedMeal) = listOf(CloudRecords.recipe(dish), CloudRecords.meal(plan))
            .associate { it.id to it.copy(tag = newId()) }
        var rows = snapshot(recipe, meal)
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                error("Local timers and checkmarks must stay on this phone")
        }
        val host = ui.activity
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            KitchenStore(app, key).use { db ->
                assertEquals(0, CloudSync(db, Placement(app.assets)).sync(gateway))
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun ready() = ui.waitUntil(12_000) {
                ui.waitForIdle()
                val state = kitchen.state.value
                check(!state.error)
                !state.busy && state.placement != null
            }
            fun tap(text: String) {
                ui.onNodeWithText(text).assertIsEnabled().performClick()
                ready()
            }
            fun session() = requireNotNull(kitchen.state.value.session)
            fun pause() {
                ui.onNodeWithContentDescription("Close").performClick()
                ready()
            }
            val revised = simmer.copy(text = "Simmer for 8 minutes.")
            val remaining: CookTimer
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalDeviceModel provides model,
                        LocalCloudConnection provides { _, requested ->
                            assertEquals(key, requested)
                            object : HouseholdConnection {
                                override fun open() = gateway
                                override fun finish(success: Boolean) { assertTrue(success) }
                                override fun close() {}
                            }
                        }) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.onNode(hasText("Cook") and hasClickAction()).performClick()
                tap("Cook meal")
                tap("200 g Rice")
                nextStep()
                ready()
                tap("Start 5-minute timer")
                val original = session().timers.single()
                pause()
                ui.onNodeWithText("Resume · Step 1 of 2").assertIsDisplayed()
                rows = snapshot(recipe.copy(steps = listOf(recipe.steps.last(), revised), updatedAt = recipe.updatedAt + 1),
                    meal.copy(servings = 6, updatedAt = meal.updatedAt + 1))
                ui.onNodeWithContentDescription("Household sync").performClick()
                ui.onNodeWithText("Sync with iCloud").performScrollTo().performClick()
                ui.waitUntil(12_000) { ui.onAllNodesWithText("Test kitchen synced.").fetchSemanticsNodes().isNotEmpty() }
                tap("Close")
                tap("Resume · Step 2 of 2")
                assertEquals(setOf(rice.id), session().gathered)
                assertEquals(3.0, session().scale, 0.0)
                assertEquals(original.copy(label = "Step 2"), session().timers.single())
                ui.onNodeWithText(revised.text).assertIsDisplayed()
                val earlier = ui.onNodeWithText("Earlier 5-minute timer running", substring = true)
                earlier.assertIsDisplayed()
                tap("Start 8-minute timer")
                earlier.assertIsDisplayed()
                ui.onNodeWithText("Step 2 (5 min) ·", substring = true).assertIsDisplayed()
                ui.onNodeWithText("Step 2 (8 min) ·", substring = true).assertExists()
                if (InstrumentationRegistry.getArguments().getString("captureCook") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "cook-fixture-edited.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                remaining = session().timers.single { it.seconds == 480 }
                ui.onNodeWithContentDescription("Cancel Step 2 5-minute timer").performClick()
                ready()
                earlier.assertDoesNotExist()
                assertEquals(listOf(remaining), session().timers)
                pause()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                val saved = requireNotNull(db.cookSession())
                assertFalse(saved.showing)
                assertEquals(2, saved.page)
                assertEquals(listOf(remaining), saved.timers)
                assertEquals(0, CloudSync(db, Placement(app.assets)).pending())
            }
        }
    }

    @Test fun mealChangesDuringSwitchRequireNewReviewAndNeverClearTheWrongTimers() {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val app = ui.activity.application
        val day = LocalDate.now()
        val breakfast = Recipe(title = "Berry oatmeal", servings = 2,
            ingredients = listOf(Ingredient("Oats", 60.0, "g")), steps = listOf(RecipeStep("Simmer.")))
        val lunch = Recipe(title = "Lemon rice", servings = 2,
            ingredients = listOf(Ingredient("Rice", 50.0, "g")), steps = listOf(RecipeStep("Steam.")))
        val previous = Recipe(title = "Roast vegetables", ingredients = listOf(Ingredient("Carrots")),
            steps = listOf(RecipeStep("Roast.")))
        val timer = CookTimer("Roast", 1200)
        val paused = CookSession(previous.id, 1.0, page = 1, showing = false,
            timers = listOf(timer, CookTimer("Rest", 1500), CookTimer("Done", 60, timer.started - 120000)))
        val planned = PlannedMeal(lunch.id, day, MealSlot.Lunch, servings = 4)
        val stock = Food(name = "Rice", quantity = 350.toBigDecimal(), unit = "g")
        val models = ViewModelStore()
        FixtureApplication(app, source).use { fixture ->
            KitchenStore(fixture, source).use { db ->
                db.save(stock)
                listOf(previous, breakfast, lunch).forEach { db.saveRecipe(it) }
                db.saveMeal(PlannedMeal(breakfast.id, day, MealSlot.Breakfast))
                db.saveMeal(planned)
                db.updateSession(paused)
            }
            val kitchen = ui.runOnIdle { fixture.open(models) }
            var visible by mutableStateOf(true)
            var now by mutableStateOf(day.atTime(10, 0))
            fun state() = kitchen.state.value
            fun ready() {
                ui.waitUntil(10000) { ui.waitForIdle(); !state().busy && state().placement != null }
                assertFalse(state().error)
            }
            fun tap(label: String) = ui.onNodeWithText(label).assertIsEnabled().performClick()
            try {
                ui.setContent {
                    if (visible) MaterialTheme(colorScheme = kitchenColors()) {
                        val state by kitchen.state.collectAsState()
                        Column(Modifier.safeDrawingPadding()) {
                            ResumeBar(state, kitchen)
                            if (state.placement != null) CookPlanner(state, now, 3, kitchen,
                                CookLayout.Single, false, {}, false, {}, {}, null, {}, {}, {})
                        }
                    }
                }
                ready()
                ui.onNodeWithText("This morning").assertIsDisplayed()
                ui.onNodeWithText("Planned · Breakfast").assertIsDisplayed()
                ui.onNodeWithContentDescription("Stop cooking").performClick()
                ui.onNodeWithText("2 running timers will stop", substring = true).assertIsDisplayed()
                tap("Keep cooking")
                ui.runOnIdle { now = day.atTime(11, 0) }
                ui.onNodeWithText("This afternoon").assertIsDisplayed()
                ui.onNodeWithText("Planned · Lunch").assertIsDisplayed()
                tap("Cook meal")
                ui.onNodeWithText("Start Lemon rice instead?").assertIsDisplayed()
                ui.onNodeWithText("Serves 4", substring = true).assertIsDisplayed()
                ui.runOnIdle {
                    val meal = state().meals.single { it.id == planned.id }
                    kitchen.commitMeal(source.database, meal, meal.copy(servings = 6))
                }
                ready()
                ui.onNodeWithText("Stop and switch").assertDoesNotExist()
                tap("OK")
                assertEquals(paused, state().session)
                ui.runOnIdle { now = day.plusDays(1).atStartOfDay() }
                ui.onNodeWithText("Cook meal").assertDoesNotExist()
                ui.runOnIdle { now = day.atTime(11, 0) }
                tap("Cook meal")
                ui.onNodeWithText("Serves 6", substring = true).assertIsDisplayed()
                ui.onNodeWithText("2 running timers will stop", substring = true).assertIsDisplayed()
                tap("Stop and switch")
                ready()
                val active = requireNotNull(state().session)
                assertEquals(CookSession(lunch.id, 3.0, mealId = planned.id, touchedAt = active.touchedAt), active)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(fixture, source).use { db ->
                assertEquals(planned.id, db.cookSession()?.mealId)
                assertTrue(requireNotNull(db.cookSession()).timers.isEmpty())
                assertEquals(listOf(stock), db.items())
                assertTrue(db.meals().none { it.cookedAt != null })
            }
        }
    }

    @Test fun customTimerAdjustsInMinutesAndRetainsWholeCharacters() {
        var started: CookTimer? = null
        ui.setContent {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(androidx.compose.ui.platform.LocalDensity.current.density, 2f)) {
                MaterialTheme(colorScheme = kitchenColors()) { CustomTimer(3, {}) { started = it } }
            }
        }
        val dial = ui.onNodeWithContentDescription("Timer length")
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
        tap("Clear")
        ui.onNodeWithText("Set a time").performScrollTo().assertIsNotEnabled()
        tap("+30s")
        val actions = dial.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
        ui.runOnIdle { assertTrue(actions.single { it.label == "Add one minute" }.action()) }
        dial.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
            "1 minute 30 seconds"))
        ui.onNodeWithTag("timerCaption").performScrollTo().assertIsDisplayed()
        if (InstrumentationRegistry.getArguments().getString("captureCook") == "true") {
            val bitmap = ui.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File(ui.activity.cacheDir, "cook-fixture-dial.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val label = "A".repeat(39) + "👩🏽‍🍳"
        ui.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(label + "!")
        tap("Start timer · 1:30")
        val timer = requireNotNull(started)
        assertEquals(label, timer.label)
        assertEquals(90, timer.seconds)
        assertEquals(2, timer.customStep)
        assertFalse(timer.defaultLabel)
        assertEquals(timer, CookTimer.decode(CookTimer.encode(listOf(timer))).single())
    }

    private fun cook(ownerFinished: Boolean) {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val base = ui.activity.application
        val recipe = Recipe(title = "Rice and beans", servings = 2,
            ingredients = listOf(Ingredient("Rice", 100.0, "g"), Ingredient("White beans", 60.0, "g")),
            steps = listOf(RecipeStep("Simmer the rice for 5 minutes."), RecipeStep("Fold in the beans.")))
        val meal = PlannedMeal(recipe.id, LocalDate.now(), servings = 4)
        val rice = Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g")
        val current = mutableStateOf<Kitchen?>(null)
        val models = ViewModelStore()
        // Opt-in captures include only this test's Compose content.
        fun capture(name: String) {
            if (ownerFinished || InstrumentationRegistry.getArguments().getString("captureCook") != "true") return
            val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
            File(base.cacheDir, "cook-fixture-$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun state() = requireNotNull(current.value).state.value
        fun ready(page: Int? = null) {
            ui.waitUntil(12_000) {
                ui.waitForIdle()
                val state = state()
                check(!state.error)
                !state.busy && state.placement != null && (page == null || state.session?.page == page)
            }
            assertEquals(source.database, state().selected)
        }
        fun stop() {
            ui.runOnIdle { current.value = null }
            ui.runOnIdle { models.clear() }
        }
        fun tap(label: String) = ui.onNodeWithText(label).assertIsEnabled().performClick()
        FixtureApplication(base, source).use { app ->
            fun open() {
                ui.runOnIdle { current.value = app.open(models) }
                ready()
            }
            fun receive(dish: Recipe, planned: PlannedMeal, stock: Food) {
                val owner = object : CloudGateway {
                    override val key = source
                    override fun snapshot() = listOf(CloudRecords.recipe(dish), CloudRecords.meal(planned),
                        CloudRecords.food(stock)).map { it.copy(tag = newId()) }.associateBy { it.id }
                    override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                        error("Cooking progress must stay on the device")
                }
                KitchenStore(app, source).use { db ->
                    assertEquals(0, CloudSync(db, Placement(app.assets)).sync(owner))
                }
            }
            try {
                receive(recipe, meal, rice)
                ui.setContent {
                    CompositionLocalProvider(LocalDeviceModel provides model) {
                        MaterialTheme(colorScheme = kitchenColors()) {
                            current.value?.let { kitchen ->
                                val state by kitchen.state.collectAsState()
                                val session = state.session
                                if (session?.showing == true) {
                                    CookMode(session, state.recipes.single(), state, kitchen)
                                } else if (state.placement != null) Column(Modifier.safeDrawingPadding()) {
                                    ResumeBar(state, kitchen)
                                    CookPlanner(state, meal.day.atTime(18, 0), 3, kitchen, CookLayout.Single, false, {},
                                        false, {}, {}, null, {}, {}, {})
                                }
                            }
                        }
                    }
                }
                open()
                tap("Cook meal")
                ready(0)
                assertEquals(meal.id, state().session!!.mealId)
                assertEquals(2.0, state().session!!.scale, 0.0)
                tap("200 g Rice")
                ready()
                nextStep()
                ready(1)
                tap("Start 5-minute timer")
                ready()
                ui.onNodeWithText("Timer running ·", substring = true).assertIsDisplayed()
                ui.onNodeWithContentDescription("Add a custom timer").performClick()
                tap("+30s")
                ui.onNodeWithText("Start timer · 5:30").performScrollTo().performClick()
                ready()
                ui.onNodeWithText("Step 1 running ·", substring = true).performScrollTo().assertIsDisplayed()
                capture("timers")
                val timers = state().session!!.timers
                assertEquals(listOf(300, 330), timers.map { it.seconds })
                ui.onNodeWithContentDescription("Close").performClick()
                ready()
                val resume = "Resume · Step 1 of 2"
                ui.onNode(hasText(resume) and hasText("Step 1 (5 min) timer,", substring = true)).assertIsDisplayed()
                capture("paused")
                stop()
                if (ownerFinished) {
                    val cooked = System.currentTimeMillis()
                    receive(recipe.copy(steps = recipe.steps.reversed(), lastCookedAt = cooked, updatedAt = cooked),
                        meal.copy(cookedAt = cooked, updatedAt = cooked), rice.copy(quantity = 300.toBigDecimal()))
                }
                open()
                val restored = state().session!!
                if (ownerFinished) {
                    assertEquals(listOf(timers[0].copy(label = "Step 2"), timers[1].copy(label = "Step 2", customStep = 1)), restored.timers)
                    tap("Resume · Step 2 of 2")
                    ready(2)
                    ui.onNodeWithText(recipe.steps.first().text).assertIsDisplayed()
                    ui.onNodeWithText("Timer running ·", substring = true).assertIsDisplayed()
                    ui.onNodeWithText("Step 2 running ·", substring = true).performScrollTo().assertIsDisplayed()
                    nextStep()
                    ready(3)
                    ui.onNodeWithText("The planned meal changed").assertIsDisplayed()
                    ui.onNodeWithText("Update my pantry").assertDoesNotExist()
                    tap("Finish")
                    ready()
                    stop()
                    open()
                    assertNull(state().session)
                    assertEquals(300, state().items.single().quantity.toInt())
                    assertEquals(0, state().pending)
                    return
                }
                assertFalse(restored.showing)
                assertEquals(setOf(recipe.ingredients.first().id), restored.gathered)
                assertEquals(timers, restored.timers)
                assertEquals(meal.id, restored.mealId)
                tap(resume)
                ready(1)
                ui.onNodeWithText("Timer running ·", substring = true).assertIsDisplayed()
                nextStep()
                ready(2)
                ui.onNodeWithText("Step 1 running ·", substring = true).assertDoesNotExist()
                nextStep()
                ready(3)
                capture("review")
                for (label in listOf("Enjoy your meal", "This will use", "−200 g", "500 g → 300 g",
                        "You didn’t have", "120 g White beans"))
                    ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
                val shopping = ui.onNodeWithText("Add missing items to shopping")
                shopping.performScrollTo().assertIsOn().performClick()
                ready()
                shopping.assertIsOff().performClick()
                ready()
                tap("Update my pantry")
                ready()
                ui.onNodeWithText("Your pantry is updated.").assertIsDisplayed()
                capture("complete")
                assertEquals(1, state().session!!.added)
                tap("Finish")
                ready()
                stop()
                open()
                assertNull(state().session)
                ui.onNodeWithText("Cook meal").assertDoesNotExist()
                ui.onNodeWithText(resume).assertDoesNotExist()
                val saved = state()
                assertNotNull(saved.meals.single().cookedAt)
                assertEquals(saved.meals.single().cookedAt, saved.recipes.single().lastCookedAt)
                assertEquals(300, saved.items.single { it.id == rice.id }.quantity.toInt())
                assertEquals(120, saved.items.single { it.shopping && it.name == "White beans" }.quantity.toInt())
                assertEquals(2, saved.items.size)
                assertEquals(4, saved.pending) // Recipe, meal, stock and shopping row.
            } finally {
                stop()
            }
        }
    }
}
