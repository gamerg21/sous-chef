package com.georgevina.souschef

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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

    // Keep onboarding, saved sessions and device surfaces out of the real kitchen.
    private class CookApplication(base: Application, val source: HouseholdKey) : Application(), AutoCloseable {
        private val prefix = "cook-test-${newId()}"
        private val root = File(base.cacheDir, prefix)
        private val names = mutableSetOf<String>()

        init {
            check(root.mkdir())
            attachBaseContext(base)
        }

        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir() = root
        override fun getDatabasePath(name: String) =
            if (name == source.database) super.getDatabasePath(name) else File(root, name)
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "$prefix-$name"
            names.add(isolated)
            return super.getSharedPreferences(isolated, mode)
        }

        override fun close() {
            names.forEach { baseContext.deleteSharedPreferences(it) }
            root.deleteRecursively()
        }
    }

    private val model = object : DeviceModel {
        override suspend fun status() = ModelStatus.Unavailable
        override suspend fun download(progress: (Long) -> Unit) = error("Unexpected download")
        override suspend fun generate(prompt: String, tokens: Int) = error("Unexpected model request")
    }

    @Test fun plannedCookPausesReopensOfflineAndUpdatesStockOnce() = cook(ownerFinished = false)
    @Test fun ownerFinishedDuringPauseMovesTimersAndBlocksSecondDeduction() = cook(ownerFinished = true)

    private fun cook(ownerFinished: Boolean) {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val base = ui.activity.application
        check(!base.getDatabasePath(source.database).exists())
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
        CookApplication(base, source).use { app ->
            fun open() {
                val factory = viewModelFactory {
                    initializer { Kitchen(app, CompanionServer(app), KitchenEffects({}, {}, {}, {}), source) }
                }
                ui.runOnIdle { current.value = ViewModelProvider(models, factory)[Kitchen::class.java] }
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
                                    CookPlanner(state, meal.day, 3, kitchen, CookLayout.Single, false, {},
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
                tap("Next")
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
                ui.onNodeWithText(resume).assertIsDisplayed()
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
                    tap("Next")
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
                tap("Next")
                ready(2)
                ui.onNodeWithText("Step 1 running ·", substring = true).assertDoesNotExist()
                tap("Next")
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
                base.deleteDatabase(source.database)
            }
        }
    }
}
