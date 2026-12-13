package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.lifecycleScope
import java.io.IOException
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
class CommunityUpdatesFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private fun await(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun tap(label: String) { await(label); ui.onNodeWithText(label).performClick() }

    @Test fun sharedSkipAndReplacementRequireConfirmationForTheWholeKitchen() {
        val app = ui.activity.application
        val api = CommunityKitchen().apply { saved = true }
        val config = CommunityConfig(app, newId())
        val rules = Placement(app.assets)
        KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            val id = db.recipes().single().id
            var state by mutableStateOf(KitchenState(recipes = db.recipes(), selected = db.scopeId,
                serverRecipes = db.serverRecipeIds()))
            var detail by mutableStateOf(false)
            val updates = ServerUpdates(ui.activity.lifecycleScope, config, { state }, { api.route }) { route, update, replace ->
                route.resolve(db, rules, update, replace).also { state = state.copy(recipes = db.recipes()) }
            }
            ui.setContent {
                MaterialTheme {
                    Column {
                        if (detail) {
                            Text(state.recipes.single().title)
                            SavedCopyNotice(updates, state, config, id)
                        } else CommunityUpdatesBanner(updates, state, config)
                    }
                }
            }
            ui.runOnIdle { updates.check() }
            assertTrue(api.calls.isEmpty())
            config.accept(api.route.origin)
            ui.runOnIdle { updates.check() }
            tap("A saved recipe has an update")
            tap("Not now")
            tap("Cancel")
            assertEquals(0, api.dismissed)
            tap("Not now")
            tap("Skip for kitchen")
            await("No updates available for this kitchen.")
            assertEquals(2, api.dismissed)
            api.revision++
            tap("Check for updates")
            await("Pear pie")
            tap("Close")
            ui.runOnIdle { detail = true }
            tap("Update")
            tap("Cancel")
            assertEquals(1, api.savedRevision)
            tap("Update")
            api.droppedReply = true
            tap("Replace shared copy")
            await("New pie")
            await("Couldn’t confirm the response. Check for updates before trying again.")
            val requests = api.calls.count { it == "updates" }
            tap("Check for updates")
            ui.waitUntil(10_000) {
                ui.waitForIdle()
                !updates.changes.value.checking && updates.changes.value.message == null
            }
            assertEquals(requests + 1, api.calls.count { it == "updates" })
            ui.onNodeWithText("The community recipe was updated").assertDoesNotExist()
            assertEquals(3, api.savedRevision)
            assertEquals(id, db.recipes().single().id)
        }
    }

    @Test fun skipRefreshConfirmCancelRetryAndReplace() {
        val app = ui.activity.application
        val config = CommunityConfig(app)
        val origin = config.origin
        config.accept(origin)
        val recipe = Recipe(title = "Personal soup", notes = "My notes", favorited = true)
        val copy = CommunityCopy(origin, "soup", 1, recipe.id)
        var state by mutableStateOf(KitchenState(recipes = listOf(recipe), copies = mapOf((origin to "soup") to copy)))
        var savedScreen by mutableStateOf(false)
        var revision = 2
        var attempts = 0
        val client = CommunityClient(origin, app.cacheDir) { url ->
            when (url.pathSegments.last()) {
                "revisions" -> JSONObject("""{"revisions":{"soup":$revision}}""")
                "soup" -> {
                    if (++attempts == 1) throw IOException("Offline")
                    JSONObject("""{"id":"soup","title":"New soup","revision":3,"author":{"id":"cook","name":"Baker"},
                    "snapshot":{"title":"New soup","version":1,"ingredients":[{"name":"Fennel"}],"steps":[{"text":"Boil."}]}}""")
                }
                else -> error("Unexpected request")
            }
        }
        val db = KitchenStore(app)
        try {
            db.saveRecipe(recipe)
            db.writableDatabase.execSQL("INSERT INTO community_links(origin,remote,revision,recipe) VALUES(?,?,?,?)",
                arrayOf<Any>(origin, "soup", 1, recipe.id))
            val updates = CommunityUpdates(ui.activity.lifecycleScope, config, { state }, { client }) { update, detail, done ->
                db.resolveUpdate(update, detail)
                state = state.copy(recipes = db.recipes(), copies = db.communityCopies())
                done(true)
            }
            ui.setContent {
                MaterialTheme {
                    Column {
                        if (savedScreen) {
                            Text(state.recipes.single().title)
                            SavedCopyNotice(updates, state, config, recipe.id)
                        } else CommunityUpdatesBanner(updates, state, config)
                    }
                }
            }
            ui.runOnIdle { updates.check() }
            tap("A saved recipe has an update")
            tap("Not now")
            await("Everything is up to date")
            ui.runOnIdle {
                assertEquals(recipe, state.recipes.single())
                assertEquals(2, state.copies.values.single().dismissed)
                revision = 3
            }
            tap("Check for updates")
            await("Personal soup")
            tap("Close")
            ui.runOnIdle { savedScreen = true }
            await("The community recipe was updated")
            tap("Update")
            tap("Cancel")
            assertEquals(0, attempts)
            tap("Update")
            tap("Replace my copy")
            await("Couldn’t load the update. Your saved copy is unchanged.")
            assertEquals(recipe, db.recipes().single())
            tap("Update")
            tap("Replace my copy")
            await("New soup")
            ui.onNodeWithText("The community recipe was updated").assertDoesNotExist()
            assertEquals(2, attempts)
            assertEquals(recipe.notes, db.recipes().single().notes)
            assertTrue(db.recipes().single().favorited)
        } finally { db.close() }
    }
}
