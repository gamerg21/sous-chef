package com.georgevina.souschef

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Exercise the production form, stream preview, editor and SQLite write with
// isolated preferences and a deterministic response. No account or AI required.
@RunWith(AndroidJUnit4::class)
class DeviceIdeaUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun checkDeviceAvailabilityAndReturnToManualImport() {
        val history = IdeaHistory()
        val state = KitchenState(selected = "local")
        ui.setContent {
            MaterialTheme {
                RecipeImportFlow(null, state, RecipeInput.Text, history, null, close = {},
                    save = { _, _ -> fail("Unexpected recipe write") })
            }
        }
        val input = "Tea bread\nServes 3\nIngredients\n2 cups flour\nMethod\nMix flour.\nBake."
        ui.onNodeWithText("Recipe text").performTextReplacement(input)
        ui.onNodeWithText("Ideas").performScrollTo().performClick()
        ui.waitUntil(15_000) {
            ui.onAllNodesWithText("Checking Gemini Nano…").fetchSemanticsNodes().isEmpty()
        }
        val ready = ui.onAllNodesWithText("From my pantry").fetchSemanticsNodes().isNotEmpty()
        if (ready) {
            ui.onNodeWithText("Suggest a recipe").assertIsEnabled()
        } else {
            ui.onNodeWithText("On-device recipe ideas").assertExists()
            ui.onNodeWithText("Suggest a recipe").assertIsNotEnabled()
        }
        ui.onNodeWithText("Paste text").performScrollTo().performClick()
        ui.onNodeWithText(input).assertExists()
        ui.onNodeWithText("Review recipe").performClick()
        ui.waitUntil(if (ready) 50_000 else 8_000) { ui.onAllNodesWithText("Tea bread").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("2 cups flour").assertExists()
    }

    @Test fun pantryPreviewAnythingReviewEditAndReopen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val prefs = "device-ideas-${newId()}"
        val isolated = object : ContextWrapper(ui.activity) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "device-intelligence") prefs else name, mode)
        }
        val gate = CompletableDeferred<Unit>()
        val calls = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        val model = object : DeviceModel {
            override suspend fun status() = ModelStatus.Available
            override suspend fun download(progress: (Long) -> Unit) = error("Unexpected download")
            override suspend fun generate(prompt: String, tokens: Int) = error("Expected a streaming request")
            override suspend fun streamRecipe(prompt: String, onText: (String) -> Unit): String {
                calls.add(JSONObject(prompt.substringAfter("\nInput: ")))
                val response = """{"title":"Rice bowl","summary":"A simple supper.","servings":2,"totalTimeMinutes":20,"ingredients":[{"name":"Rice","quantity":1.5,"unit":"cup"}],"steps":["Cook rice.","Serve."],"tags":["Dinner","Quick"]}"""
                if (calls.size == 1) {
                    onText(response.substringBefore("\"steps\""))
                    gate.await()
                }
                return response
            }
        }
        val rice = Food(name = "Rice", note = "Fixture note")
        val shopping = Food(name = "Shopping only", shopping = true)
        val open = mutableStateOf(true)
        val history = IdeaHistory()
        val rules = Placement(app.assets)
        fun tap(label: String) = ui.onNodeWithText(label).assertIsEnabled().performClick()
        try {
            KitchenStore(app, key).use { db ->
                db.save(rice)
                db.save(shopping)
                val state = KitchenState(db.items(), placement = rules, selected = key.database)
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides isolated, LocalDeviceModel provides model) {
                        MaterialTheme {
                            if (open.value) RecipeImportFlow(null, state, RecipeInput.Ideas, history, null,
                                close = { open.value = false }, save = { recipe, finish ->
                                    db.importRecipe(recipe, null)
                                    finish()
                                    open.value = false
                                })
                        }
                    }
                }
                ui.onNodeWithText("From my pantry").assertIsSelected()
                tap("Suggest a recipe")
                ui.onNodeWithText("Drafting your recipe").assertIsDisplayed()
                ui.onNodeWithText("Rice bowl").assertIsDisplayed()
                ui.onNodeWithText("cup Rice", substring = true).assertIsDisplayed()
                assertEquals(1, calls.first().getJSONArray("pantry").length())
                assertFalse(calls.first().toString().contains("Fixture note"))
                gate.complete(Unit)
                ui.onNodeWithText("Review recipe").assertExists()
                tap("Cancel")
                tap("Discard recipe")
                assertTrue(db.recipes().isEmpty())
                tap("Anything")
                ui.onNodeWithText("What sounds good?").performTextReplacement("Simple supper")
                tap("Suggest a recipe")
                ui.onNodeWithText("Review recipe").assertExists()
                assertFalse(calls.last().has("pantry"))
                assertFalse(calls.last().has("alreadySuggested"))
                assertEquals("Simple supper", calls.last().getString("request"))
                ui.onNodeWithText("Recipe title").performTextReplacement("Fixture supper")
                tap("Save")
                ui.runOnIdle { assertFalse(open.value) }
            }
            KitchenStore(app, key).use { db ->
                val saved = db.recipes().single()
                assertEquals("Fixture supper", saved.title)
                assertEquals("Rice", saved.ingredients.single().name)
                assertEquals(listOf("dinner", "quick"), saved.tags)
                assertEquals(2, saved.steps.size)
                assertEquals(setOf(rice, shopping), db.items().toSet())
                assertEquals(3, CloudSync(db, rules).pending())
            }
        } finally {
            gate.complete(Unit)
            app.deleteSharedPreferences(prefs)
            app.deleteDatabase(key.database)
        }
    }
}
