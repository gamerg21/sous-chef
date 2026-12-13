package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class SmartAislesFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val model = object : DeviceModel {
        var ready = ModelStatus.Available
        var downloads = 0
        var delayed: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()
        var answer: suspend (String) -> String = { error("Unexpected request") }
        override suspend fun status() = ready
        override suspend fun download(progress: (Long) -> Unit): ModelStatus {
            downloads++
            progress(4000000)
            delayed?.let { gate -> withContext(NonCancellable) { gate.await() } }
            ready = ModelStatus.Available
            return ready
        }
        override suspend fun generate(prompt: String, tokens: Int): String {
            calls.add(prompt)
            return answer(prompt)
        }
    }

    private fun node(label: String): SemanticsNodeInteraction {
        ui.waitUntil(8000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(label)
    }

    @Test fun sortingIsReviewableAndOnlyAppliesSelectedGroceries() {
        val app = ui.activity.application
        val milk = Food(name = "Milk", shopping = true, category = "Pantry", createdAt = 1)
        val pasta = Food(name = "Penne", shopping = true, createdAt = 2)
        val cart = Food(name = "Checked", shopping = true, checked = true)
        val stock = Food(name = "In stock")
        val original = listOf(milk, pasta, cart, stock)
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        KitchenStore(app, key).use { db -> original.forEach(db::save) }
        KitchenSelection(app).select(key)
        assertEquals(key, KitchenSelection(app).current())
        // Robolectric recreates the Application between tests. Bind the
        // ViewModel to the same instance that owns the fixture database.
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>) = modelClass.cast(Kitchen(app))!!
            })[Kitchen::class.java].also { it.setup.complete() }
        }
        model.answer = { """{"1":"Dairy","2":"Pasta & Noodles"}""" }
        // Load the isolated kitchen before the screen starts its foreground work.
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        assertFalse(kitchen.state.value.error)
        assertEquals(key.database, kitchen.state.value.selected)
        assertEquals(original.toSet(), kitchen.state.value.items.toSet())
        ui.setContent { CompositionLocalProvider(LocalDeviceModel provides model) { SousChef(kitchen) } }
        node("Shopping").performClick()
        fun sort() {
            ui.onNodeWithContentDescription("Shopping actions").performClick()
            node("Sort into aisles").assertIsEnabled().performClick()
            node("Apply (2)").assertExists()
        }
        sort()
        node("Cancel").performClick()
        assertEquals(original.toSet(), kitchen.state.value.items.toSet())
        sort()
        node("Pantry → Dairy").performClick()
        node("Apply (1)").performClick()
        ui.waitUntil(8000) {
            ui.waitForIdle()
            kitchen.state.value.items.any { it.id == pasta.id && it.category == "Pasta & Noodles" }
        }
        assertTrue(model.calls.all { "In stock" !in it && "Checked" !in it })
        assertEquals(setOf(milk, pasta.copy(category = "Pasta & Noodles"), cart, stock),
            kitchen.state.value.items.toSet())
    }

    private fun editor(save: (Food) -> Unit) {
        val state = KitchenState(placement = Placement(ui.activity.assets))
        ui.setContent {
            CompositionLocalProvider(LocalDeviceModel provides model) {
                MaterialTheme {
                    FoodEditor(null, false, null, state, LocalDate.now(), false, {}, { item, _, _ -> save(item) }, {}, {})
                }
            }
        }
    }

    @Test fun storageDebouncesAndNeverOverridesNewerRuleOrManualChoice() {
        val waiting = CompletableDeferred<Unit>()
        model.answer = { withContext(NonCancellable) { waiting.await() }; "Freezer" }
        var saved: Food? = null
        editor { saved = it }
        node("Food name").performTextReplacement("Xy")
        ui.mainClock.advanceTimeBy(850)
        assertTrue(model.calls.isEmpty())
        node("Food name").performTextReplacement("Xyzzy")
        ui.mainClock.advanceTimeBy(400)
        assertTrue(model.calls.isEmpty())
        ui.mainClock.advanceTimeBy(450)
        assertEquals(1, model.calls.size)
        node("Food name").performTextReplacement("Milk")
        waiting.complete(Unit)
        ui.mainClock.advanceTimeBy(900)
        node("Fridge").assertIsSelected()
        assertEquals(1, model.calls.size)
        node("Pantry").performScrollTo().performClick()
        node("Food name").performTextReplacement("Otherxyz")
        ui.mainClock.advanceTimeBy(900)
        assertEquals(1, model.calls.size)
        node("Save").performClick()
        assertEquals(Place.Pantry, saved?.place)
    }

    @Test fun storageSuggestionCanBeOverriddenOrSavedImmediately() {
        model.answer = { "Freezer" }
        var saved: Food? = null
        editor { saved = it }
        node("Food name").performTextReplacement("Xyzzy")
        ui.mainClock.advanceTimeBy(900)
        node("Suggested by Gemini Nano").assertExists()
        node("Freezer").assertIsSelected()
        node("Fridge").performScrollTo().performClick()
        ui.onNodeWithText("Suggested by Gemini Nano").assertDoesNotExist()
        node("Save").performClick()
        assertEquals(Place.Fridge, saved?.place)
    }

    @Test fun stopWaitingRechecksStatusAndIgnoresLateDownloadCallback() {
        val gate = CompletableDeferred<Unit>()
        model.ready = ModelStatus.Downloadable
        model.delayed = gate
        ui.setContent {
            CompositionLocalProvider(LocalDeviceModel provides model) {
                MaterialTheme { androidx.compose.foundation.layout.Column { DeviceIntelligenceSettings() } }
            }
        }
        try {
            node("Download model").performClick()
            node("Preparing model · 4 MB").assertExists()
            model.ready = ModelStatus.Downloading
            node("Stop waiting").performClick()
            node("Android is downloading the model.").assertExists()
            gate.complete(Unit)
            ui.waitForIdle()
            node("Android is downloading the model.").assertExists()
            node("Check again").performClick()
            node("Ready on this device").assertExists()
            assertEquals(1, model.downloads)
        } finally { gate.complete(Unit) }
    }

    @Test fun downloadNeedsAnExplicitTapAndCanBeDisabled() {
        model.ready = ModelStatus.Downloadable
        ui.setContent {
            CompositionLocalProvider(LocalDeviceModel provides model) {
                MaterialTheme { androidx.compose.foundation.layout.Column { DeviceIntelligenceSettings() } }
            }
        }
        node("Download model").assertIsEnabled()
        assertEquals(0, model.downloads)
        node("Download model").performClick()
        node("Ready on this device").assertIsDisplayed()
        assertEquals(1, model.downloads)
        node("Use Gemini Nano").performClick()
        ui.onNodeWithText("Ready on this device").assertDoesNotExist()
        assertTrue(model.calls.isEmpty())
    }
}
