package com.georgevina.souschef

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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeChatDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val prompts = mutableListOf<JSONObject>()
    private val resume = CompletableDeferred<Unit>()
    private val cancelled = CompletableDeferred<Unit>()
    private val model = object : DeviceModel {
        override suspend fun status() = ModelStatus.Available
        override suspend fun download(progress: (Long) -> Unit) = error("No download")
        override suspend fun generate(prompt: String, tokens: Int) = error("Expected streaming")
        override suspend fun streamChat(prompt: String, onText: (String) -> Unit): String {
            prompts.add(JSONObject(prompt.substringAfter("Context: ")))
            when (prompts.size) {
                1 -> {
                    onText("Mix the")
                    resume.await()
                    // Only the completed answer includes the final period.
                    // A stale partial must not satisfy the assertion below.
                    onText(" oats")
                    return "Mix the oats."
                }
                2 -> throw ModelIssue("Try once more.")
                3 -> return "Use two cups."
                else -> try {
                    onText("Working")
                    awaitCancellation()
                } finally { cancelled.complete(Unit) }
            }
        }
    }

    private fun waitFor(text: String) {
        ui.waitUntil(6_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun streamFollowUpRetryAndChangeKitchen() {
        val tag = "chat-${newId()}"
        val local = object : ContextWrapper(ui.activity) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "device-intelligence") tag else name, mode)
        }
        val selected = mutableStateOf("a")
        val compact = mutableStateOf(false)
        val recipe = Recipe(title = "Test oats", servings = 2, notes = "private",
            ingredients = listOf(Ingredient("oats", 1.0, "cup")), steps = listOf(RecipeStep("Mix.")))
        try {
            ui.setContent {
                CompositionLocalProvider(LocalContext provides local, LocalDeviceModel provides model) {
                    MaterialTheme { RecipeChatButton(recipe, selected.value, compact.value) }
                }
            }
            waitFor("Ask Sous Chef")
            ui.onNodeWithText("Ask Sous Chef").performClick()
            val starter = "How do I make this ahead?"
            ui.onNodeWithText(starter).performClick()
            waitFor("Mix the")
            ui.onNodeWithText("Send").assertIsNotEnabled()
            resume.complete(Unit)
            waitFor("Mix the oats.")
            ui.onNodeWithText("Mix the oats.").assertIsDisplayed()
            ui.onNodeWithText("…").assertDoesNotExist()
            val follow = "How much for four?"
            ui.onNode(hasSetTextAction()).performTextReplacement(follow)
            ui.onNodeWithText("Send").performClick()
            waitFor("Try once more.")
            ui.onNode(hasSetTextAction()).assertTextContains(follow)
            ui.onNodeWithText("Send").performClick()
            waitFor("Use two cups.")
            ui.runOnIdle {
                assertEquals(3, prompts.size)
                assertEquals(follow, prompts.last().getString("question"))
                val history = prompts.last().getJSONArray("conversation")
                assertEquals(1, history.length())
                assertEquals(starter, history.getJSONObject(0).getString("question"))
                assertEquals("Mix the oats.", history.getJSONObject(0).getString("answer"))
                assertFalse(prompts.any { "private" in it.toString() })
            }
            ui.onNodeWithContentDescription("Close chat").performClick()
            ui.runOnIdle { compact.value = true }
            ui.onNodeWithContentDescription("Ask Sous Chef").performClick()
            ui.onNodeWithText("Use two cups.").assertDoesNotExist()
            ui.onNodeWithText(starter).performClick()
            waitFor("Working")
            ui.runOnIdle { selected.value = "b" }
            ui.waitUntil(5_000) { cancelled.isCompleted }
            ui.onNodeWithText("Working").assertDoesNotExist()
            ui.onNodeWithContentDescription("Close chat").assertDoesNotExist()
            assertEquals(0, prompts.last().getJSONArray("conversation").length())
        } finally {
            local.deleteSharedPreferences(tag)
        }
    }
}
