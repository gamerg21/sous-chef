package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Only run with the local provider fixture preloaded on a disposable server.
@RunWith(AndroidJUnit4::class)
class RecipeIdeaDeviceTest {
    @Test fun differentDefaultHouseholdReviewSaveAndOfflineReopen() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("disposableServer") == "true" && args.getString("mockIdeas") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val server = CompanionServer(app, vault)
        val client = CompanionClient.authenticate("http://127.0.0.1:18064",
            "idea-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            vault.save(client.session)
            assertThrows(ServerIssue::class.java) { server.previewIdea(key, home) }
            client.call("aiProviders:configure", JSONObject().put("providerId", "openai").put("model", "fixture-ideas")
                .put("apiKey", "fixture-only").put("isActive", true))
            val other = client.call("households:create", JSONObject().put("name", "Other kitchen")) as String
            client.call("households:select", JSONObject().put("householdId", other))
            client.call("inventory:create", JSONObject().put("householdId", other)
                .put("name", "Separate").put("quantity", 2).put("unit", "g").put("locationId", "pantry"))
            fun add(name: String) {
                client.call("inventory:create", JSONObject().put("householdId", home.id)
                    .put("name", name).put("quantity", 100).put("unit", "g").put("locationId", "pantry"))
            }
            add("Rice")
            val first = server.previewIdea(key, home)
            assertEquals(1, first.count)
            add("Beans")
            val changed = assertThrows(ServerIssue::class.java) {
                runBlocking { server.generateIdea(first, "Quick") }
            }
            assertTrue(changed.explanation.contains("changed"))
            val preview = server.previewIdea(key, home)
            assertEquals(2, preview.count)
            val draft = runBlocking { server.generateIdea(preview, "Quick") }
            assertEquals("Fixture bowls", draft.title)
            assertEquals("Rice", draft.ingredients.first().name)
            assertTrue(draft.notes.contains("fixture-ideas"))
            val rules = Placement(app.assets)
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                assertTrue(db.recipes().isEmpty())
                db.importRecipe(draft.copy(title = "Reviewed bowls"), null)
                assertEquals(0, client.rows(home, "recipes:list").getJSONArray("recipes").length())
                ServerSync(client, home).run(db, rules, true)
                assertEquals(1, client.rows(home, "recipes:list").getJSONArray("recipes").length())
                assertEquals(0, client.rows(client.homes().single { it.id == other }, "recipes:list")
                    .getJSONArray("recipes").length())
            }
            KitchenStore(app, key).use { db ->
                val recipe = db.recipes().single()
                assertEquals("Reviewed bowls", recipe.title)
                assertEquals(2, recipe.ingredients.size)
                assertEquals(1, recipe.steps.size)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
        } finally {
            try { client.signOut() } finally {
                vault.clear()
                file?.let { app.deleteDatabase(it) }
            }
        }
    }
}
