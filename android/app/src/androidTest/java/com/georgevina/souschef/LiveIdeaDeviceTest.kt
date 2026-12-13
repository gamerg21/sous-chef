package com.georgevina.souschef

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Optional integration check. Use a real foreground model, fixed sample
// foods and a fresh offline database. Never connect to a user account.
@RunWith(AndroidJUnit4::class)
class LiveIdeaDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun generateReviewSaveAndReopen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRecipe") == "true")
        assertEquals(ModelStatus.Available, runBlocking { GeminiNano.status() })
        val app = ui.activity.application
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val prefs = "live-ideas-${newId()}"
        val isolated = object : ContextWrapper(ui.activity) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "device-intelligence") prefs else name, mode)
        }
        val rules = Placement(app.assets)
        val rice = Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g")
        val carrots = Food(name = "Carrots", quantity = 4.toBigDecimal())
        val history = IdeaHistory()
        val open = mutableStateOf(true)
        val edited = "Test kitchen dinner"
        fun showing(label: String) = ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        try {
            KitchenStore(app, key).use { db ->
                db.save(rice)
                db.save(carrots)
                val state = KitchenState(db.items(), placement = rules, selected = key.database)
                ui.runOnIdle { ui.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides isolated) {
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
                ui.waitUntil(15_000) { showing("From my pantry") }
                ui.onNodeWithText("From my pantry").assertIsSelected()
                ui.onNodeWithText("Anything in mind?").performTextReplacement("A simple vegetarian dinner for two")
                ui.onNodeWithText("Suggest a recipe").performClick()
                ui.onNodeWithText("Drafting your recipe").assertIsDisplayed()
                ui.waitUntil(130_000) { showing("Review recipe") || showing("Suggest a recipe") }
                ui.onNodeWithText("Review recipe").assertExists()
                assertTrue(db.recipes().isEmpty())
                ui.onNodeWithText("Recipe title").performTextReplacement(edited)
                ui.onNodeWithText("Save").performClick()
                ui.runOnIdle { assertFalse(open.value) }
            }
            KitchenStore(app, key).use { db ->
                val saved = db.recipes().single()
                assertEquals(edited, saved.title)
                assertTrue(saved.ingredients.isNotEmpty() && saved.steps.isNotEmpty())
                assertTrue(saved.notes.contains("Gemini Nano"))
                assertEquals(setOf(rice, carrots), db.items().toSet())
                assertEquals(3, CloudSync(db, rules).pending())
            }
        } finally {
            app.deleteSharedPreferences(prefs)
            app.deleteDatabase(key.database)
        }
    }
}
