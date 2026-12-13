package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import javax.crypto.KeyGenerator
import kotlinx.coroutines.*
import okio.Buffer
import org.json.JSONObject
import org.junit.After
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
class PublishingFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @After fun clean() { scope.cancel() }

    private fun await(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun tap(label: String) {
        // The account and publication flows can deliver their results in different frames.
        val ready = hasText(label) and hasClickAction() and isEnabled()
        ui.waitUntil(10_000) { ui.onAllNodes(ready).fetchSemanticsNodes().size == 1 }
        ui.onNode(ready).performClick()
    }

    @Test fun companionReviewConsentUnlistedUpdateAndRemoval() {
        val api = CommunityKitchen()
        val config = CommunityConfig(ui.activity.application, newId())
        val publisher = ServerPublishing(scope, config)
        val recipe = Recipe(title = "Pear pie", notes = "Private", sourceURL = "https://example.org/pie")
        var state by mutableStateOf(KitchenState(selected = api.key.database, recipes = listOf(recipe)))
        var show by mutableStateOf(true)
        ui.setContent {
            MaterialTheme {
                if (show) ServerShareForm(api.route, recipe, state, config, publisher, false, null,
                    { state = state.copy(serverRecipes = mapOf("serverPie" to recipe.id)) },
                    { error("Photo") }, { true }, { error("Direct") }, { show = false })
                else Button({ show = true }) { Text("Open sharing") }
            }
        }
        await("Agree and continue")
        assertTrue(api.calls.isEmpty())
        ui.onNodeWithText("Agree and continue").performScrollTo().performClick()
        await("Sync kitchen")
        ui.onNodeWithText("Sync kitchen").performScrollTo().performClick()
        tap("Cancel")
        assertTrue(state.serverRecipes.isEmpty())
        tap("Sync kitchen")
        tap("Sync now")
        await("Publish recipe")
        ui.onNodeWithText("Unlisted").performScrollTo().performClick()
        ui.onNodeWithText("Publish recipe").performScrollTo().performClick()
        await("Published to the community")
        assertEquals("unlisted", api.publication)
        assertFalse(api.publishBody!!.getBoolean("includeUrl"))
        tap("Done")
        tap("Open sharing")
        await("Update recipe")
        ui.onNodeWithText("Include source link\nhttps://example.org/pie").performScrollTo().performClick()
        ui.onNodeWithText("Public").performScrollTo().performClick()
        ui.onNodeWithText("Update recipe").performScrollTo().performClick()
        await("Published to the community")
        assertEquals("public", api.publication)
        assertTrue(api.publishBody!!.getBoolean("includeUrl"))
        tap("Done")
        tap("Open sharing")
        await("Unpublish")
        ui.onNodeWithText("Unpublish").performScrollTo().performClick()
        tap("Cancel")
        assertEquals("public", api.publication)
        tap("Unpublish")
        await("Unpublish this recipe?")
        ui.onNode(hasText("Unpublish") and hasAnyAncestor(isDialog()) and
            hasAnySibling(hasText("Cancel"))).performClick()
        await("Removed from the community")
        assertEquals("private", api.publication)
        assertEquals(recipe, state.recipes.single())
        assertFalse(config.accepted(config.origin))
    }

    @Test fun optOutUpdateUnpublishCancelAndConfirm() {
        val app = ui.activity.application
        val config = CommunityConfig(app)
        val owner = Publisher(config.origin, "cook")
        val key = KeyGenerator.getInstance("AES").generateKey()
        val store = CommunityVault(app, newId()) { key }
        store.save(CommunityConnection(owner.origin, "b".repeat(64), PublicCook(owner.cook, "Baker"), false))
        val recipe = Recipe(title = "Fennel soup", sourceURL = "https://example.com/fennel",
            notes = "Secret", ingredients = listOf(Ingredient("Fennel")), steps = listOf(RecipeStep("Boil.")))
        val source = ShareSource("local", recipe.id)
        val requests = mutableListOf<JSONObject>()
        var reads = 0
        var deleted = false
        val account = CommunityAccount(config, store, scope) { request ->
            val bytes = Buffer()
            requireNotNull(request.body).writeTo(bytes)
            val body = JSONObject(bytes.readUtf8())
            val data = when (request.url.encodedPath) {
                "/api/v1/publish" -> {
                    requests.add(body)
                    JSONObject().put("id", "publication").put("revision", requests.size)
                }
                "/api/v2/me/recipes" -> {
                    reads++
                    JSONObject("""{"recipes":[{"id":"publication","revision":2,"title":"Fennel soup $reads",
                    "author":{"id":"cook","name":"Baker"},"visibility":"unlisted","removed":false,"underReview":false,
                    "shareUrl":"https://example.com/shared/publication"}]}""")
                }
                "/api/v1/unpublish" -> {
                    deleted = true
                    JSONObject().put("success", true)
                }
                else -> error("Unexpected request")
            }
            CommunityReply(200, data)
        }
        ui.setContent {
            MaterialTheme {
                Column {
                    var show by remember { mutableStateOf(true) }
                    Button({ show = true }) { Text("Open sharing") }
                    AccountButton(account)
                    if (show) ShareRecipeForm(account, recipe, "local", false, { null }, { true }) { show = false }
                }
            }
        }
        await("Agree and continue")
        ui.onNodeWithText("Publish recipe").assertDoesNotExist()
        tap("Agree and continue")
        tap("Unlisted")
        ui.onNodeWithText("Include source link", substring = true).performClick()
        tap("Publish recipe")
        tap("Done")
        assertEquals("unlisted", requests.single().getString("visibility"))
        assertFalse(requests.single().getJSONObject("snapshot").has("sourceUrl"))
        assertFalse(requests.single().toString().contains("Secret"))
        tap("Open sharing")
        ui.onNodeWithText("Unlisted").assertIsSelected()
        ui.onNodeWithText("Include source link", substring = true).assertIsOff()
        tap("Update recipe")
        tap("Done")
        assertEquals("publication", requests.last().getString("id"))
        assertEquals(2, config.publications.lookup(owner, source)?.revision)
        tap("My profile")
        tap("My shared recipes")
        try { await("Share link") }
        catch (e: ComposeTimeoutException) {
            for (root in ui.onAllNodes(isRoot()).fetchSemanticsNodes().indices)
                println(ui.onAllNodes(isRoot())[root].printToString())
            throw e
        }
        repeat(3) {
            tap("Refresh shared recipes")
            await("Refresh shared recipes")
            await("Fennel soup ${it + 2}")
            await("Share link")
        }
        assertEquals(4, reads)
        tap("Unpublish")
        tap("Cancel")
        assertFalse(deleted)
        tap("Unpublish")
        await("Unpublish this recipe?")
        ui.onNode(hasText("Unpublish") and hasAnyAncestor(hasAnyDescendant(hasText("Unpublish this recipe?")))).performClick()
        await("Nothing shared yet")
        tap("Close")
        await("Edit profile")
        assertTrue(deleted)
        assertNull(config.publications.lookup(owner, source))
    }
}
