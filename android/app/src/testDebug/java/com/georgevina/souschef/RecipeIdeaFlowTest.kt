package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import java.io.IOException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
class RecipeIdeaFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val home = ServerHome("rice", "Rice kitchen", "member", false)
    private val firstReply = CompletableDeferred<Unit>()
    @Volatile private var holdFirst = false
    @Volatile private var offline = false
    private val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val api = object : ServerWriter {
        override val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43))
        override fun homes() = listOf(home)
        override fun upload(bytes: ByteArray) = error("Unexpected upload")
        override fun photo(path: String) = error("Unexpected photo")
        override fun absent(home: ServerHome, records: JSONArray) = emptySet<String>()
        override fun commit(batch: JSONObject): JSONObject = error("Unexpected sync")
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            val result = JSONObject()
            return when (operation) {
                "recipeIdeas:preview" -> {
                    if (offline) throw IOException("Unavailable")
                    result.put("householdId", home.id).put("name", home.name).put("provider", "google")
                        .put("model", "test-model").put("count", 1).put("revision", "a".repeat(64))
                }
                "recipes:list" -> result.put("recipes", JSONArray())
                "inventory:list", "shoppingList:get" -> result.put("items", JSONArray())
                "mealPlan:list" -> result.put("entries", JSONArray())
                "expiry:list" -> result.put("outcomes", JSONArray())
                else -> error(operation)
            }
        }
        override suspend fun generateIdea(args: JSONObject): JSONObject {
            assertEquals(home.id, args.getString("householdId"))
            requests.add(args.getString("preferences"))
            val delayed = holdFirst && requests.size == 1
            if (delayed) withContext(NonCancellable) { firstReply.await() }
            return args.put("provider", "google").put("model", "test-model")
                .put("draft", JSONObject("""{"servings":2, "totalTimeMinutes":30,
                    "ingredients":[{"name":"Rice","quantity":1,"unit":"cup"}],
                    "steps":[{"text":"Simmer."}]}""").put("title", if (delayed) "Late reply" else "Bowl"))
        }
    }

    private val device = object : DeviceModel {
        var ready = ModelStatus.Unavailable
        var answer: suspend (String, (String) -> Unit) -> String = { _, _ -> error("Unexpected request") }
        override suspend fun status() = ready
        override suspend fun download(progress: (Long) -> Unit) = error("No implicit downloads")
        override suspend fun generate(prompt: String, tokens: Int) = error("Expected streaming generation")
        override suspend fun streamRecipe(prompt: String, onText: (String) -> Unit) = answer(prompt, onText)
    }

    private fun start(): Kitchen {
        val app = ui.activity.application
        val key = api.session.key(home)
        val secret = KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        vault.save(api.session)
        KitchenStore(app, key).use { ServerMirror(api, home).refresh(it, Placement(app.assets)) }
        KitchenSelection(app).select(key)
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>) =
                    modelClass.cast(Kitchen(app, CompanionServer(app, vault) { api }))!!
            })[Kitchen::class.java].also { it.setup.complete() }
        }
        ui.setContent { CompositionLocalProvider(LocalDeviceModel provides device) { SousChef(kitchen) } }
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded }
        return kitchen
    }

    private fun node(label: String): SemanticsNodeInteraction {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(label)
    }
    // The provider card and the parent action can recompose in different
    // frames, including when a discarded draft reopens the request.
    private fun readySuggestion(): SemanticsNodeInteraction {
        val ready = hasText("Suggest a recipe") and hasClickAction() and isEnabled()
        ui.waitUntil(8_000) { ui.onAllNodes(ready).fetchSemanticsNodes().size == 1 }
        return ui.onNode(ready).assertIsEnabled()
    }
    private fun tap(label: String) = node(label).performClick()

    @Test fun localFailureAndSwitchingSourcesNeverSendPrivatePrompt() {
        device.ready = ModelStatus.Available
        device.answer = { _, _ -> throw ModelIssue("Fixture failure") }
        val kitchen = start()
        tap("Cook")
        readySuggestion().performClick()
        node("Anything in mind?").performTextReplacement("Private request")
        readySuggestion().performClick()
        node("Fixture failure").assertExists()
        assertTrue(requests.isEmpty())
        tap("Your server")
        node("Google AI · test-model").assertExists()
        ui.onNodeWithText("Private request").assertDoesNotExist()
        node("Anything in mind?").performTextReplacement("Server request")
        tap("On device")
        node("Private request").assertExists()
        tap("Your server")
        node("Server request").assertExists()
        node("Google AI · test-model").assertExists()
        readySuggestion().performClick()
        node("Review recipe").assertExists()
        assertEquals(listOf("Server request"), requests.toList())
        assertTrue(kitchen.state.value.recipes.isEmpty())
    }

    @Test fun lateDeviceReplyCannotReplaceANewerDraft() {
        device.ready = ModelStatus.Available
        val reply = """{"title":"Rice bowl","summary":"A simple supper.","servings":2,"totalTimeMinutes":20,"ingredients":[{"name":"Rice","quantity":1.5,"unit":"cup"}],"steps":["Cook rice.","Serve."],"tags":["Dinner","Quick"]}"""
        var calls = 0
        device.answer = { _, show ->
            calls++
            if (calls == 1) {
                show("""{"title":"Still cooking","summary":"Working on it.","servings":""")
                withContext(NonCancellable) { firstReply.await() }
                show("""2,"ingredients":[],"steps":""")
                reply.replace("Rice bowl", "Late draft")
            } else reply
        }
        val kitchen = start()
        try {
            tap("Cook")
            readySuggestion().performClick()
            node("Anything in mind?").performTextReplacement("Soup")
            readySuggestion().performClick()
            node("Still cooking").assertExists()
            tap("Stop")
            node("Soup").assertExists()
            readySuggestion().performClick()
            node("Rice bowl").assertExists()
            firstReply.complete(Unit)
            ui.waitForIdle()
            ui.onNodeWithText("Late draft").assertDoesNotExist()
            node("Rice bowl").assertExists()
            assertTrue(kitchen.state.value.recipes.isEmpty())
            assertTrue(requests.isEmpty())
        } finally { firstReply.complete(Unit) }
    }

    @Test fun keepsPromptThroughReviewAndOnlySavesAfterEdit() {
        val kitchen = start()
        tap("Cook")
        readySuggestion().performClick()
        node("Google AI · test-model").assertExists()
        node("+ Vegetarian").performScrollTo().performClick()
        assertTrue(requests.isEmpty())
        readySuggestion().performClick()
        node("Review recipe").assertExists()
        assertTrue(kitchen.state.value.recipes.isEmpty())
        tap("Cancel")
        tap("Discard recipe")
        node("Vegetarian").assertExists()
        node("Google AI · test-model").assertExists()
        readySuggestion().performClick()
        node("Recipe title").performTextReplacement("Rice bowl")
        tap("Save")
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.recipes.size == 1 }
        val recipe = kitchen.state.value.recipes.single()
        assertEquals("Rice bowl", recipe.title)
        assertEquals("Rice", recipe.ingredients.single().name)
        assertTrue(recipe.notes.contains("Google AI"))
        assertEquals(listOf("Vegetarian", "Vegetarian"), requests.toList())
    }

    @Test fun intelligenceSettingsShowCurrentEngineAndNeverGenerate() {
        start()
        ui.onNodeWithContentDescription("Settings").performClick()
        node("Intelligence and Lookups").performScrollTo().performClick()
        node("Google AI · test-model").assertExists()
        node("Open Food Facts lookups").performScrollTo().assertIsDisplayed()
        assertTrue(requests.isEmpty())
    }

    @Test fun stoppedRequestCannotReplaceNewerDraft() {
        holdFirst = true
        val kitchen = start()
        try {
            ui.onNodeWithContentDescription("Kitchen assistant").performClick()
            node("Recipe ideas").performScrollTo().performClick()
            node("Google AI · test-model").assertExists()
            readySuggestion().performClick()
            ui.waitUntil(8_000) { requests.size == 1 }
            tap("Stop")
            node("Anything in mind?").performTextInput("New idea")
            readySuggestion().performClick()
            node("Bowl").assertExists()
            firstReply.complete(Unit)
            ui.waitForIdle()
            node("Bowl").assertExists()
            ui.onNodeWithText("Late reply").assertDoesNotExist()
            assertEquals(listOf("", "New idea"), requests.toList())
            assertTrue(kitchen.state.value.recipes.isEmpty())
        } finally { firstReply.complete(Unit) }
    }

    @Test fun offlinePreviewDoesNotGenerateOrPreventManualImport() {
        offline = true
        start()
        tap("Recipes")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        tap("Paste recipe text")
        node("Ideas").performScrollTo().performClick()
        node("Can’t reach the server. Check your connection. Saved recipes still work offline.").assertExists()
        node("Suggest a recipe").assertIsNotEnabled()
        offline = false
        tap("Refresh details")
        node("Google AI · test-model").assertExists()
        readySuggestion()
        node("Paste text").performScrollTo().performClick()
        node("Recipe text").assertExists()
        assertTrue(requests.isEmpty())
    }
}
