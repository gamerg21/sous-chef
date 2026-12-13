package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import java.io.IOException
import javax.crypto.KeyGenerator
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
class ServerCookFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val home = ServerHome("first", "Test kitchen", "member", true)
    @Volatile private var amount = 500
    @Volatile private var expired = false
    @Volatile private var requests = 0
    @Volatile private var steps = listOf("Simmer")
    private val api = object : ServerWriter {
        override val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43))
        override fun homes() = if (expired) throw ServerSessionEnded() else listOf(home)
        override fun upload(bytes: ByteArray) = error("Unexpected upload")
        override fun photo(path: String) = error("Unexpected photo")
        override fun absent(home: ServerHome, records: JSONArray) = emptySet<String>()
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            val result = JSONObject()
            return when (operation) {
                "companion:capabilities" -> result.put("version", 1).put("cooking", true)
                "inventory:list" -> result.put("items", JSONArray().put(JSONObject()
                    .put("id", "stock").put("name", "Rice").put("unit", "g")
                    .put("locationId", "pantry").put("quantity", amount)))
                "recipes:list" -> result.put("recipes", JSONArray().put(JSONObject()
                    .put("id", "recipe").put("title", "Rice bowl")
                    .put("ingredients", JSONArray().put(JSONObject().put("id", "line").put("name", "Rice")
                        .put("quantity", 100).put("unit", "g")))
                    .put("steps", JSONArray(steps.map { JSONObject().put("id", it).put("text", it) }))))
                "shoppingList:get" -> result.put("items", JSONArray())
                "mealPlan:list" -> result.put("entries", JSONArray())
                "expiry:list" -> result.put("outcomes", JSONArray())
                else -> error(operation)
            }
        }
        override fun commit(batch: JSONObject): JSONObject {
            assertEquals("recipe", batch.getJSONObject("cook").getString("recipe"))
            assertEquals(0, batch.getJSONArray("changes").length())
            if (!batch.optBoolean("settle")) {
                requests++
                amount -= 100
                throw IOException("Lost reply")
            }
            return batch.put("applied", true).put("results", JSONArray()).put("shoppingChanges", 0)
        }
    }

    private fun start(paused: Boolean = false): Kitchen {
        val app = ui.activity.application
        val key = api.session.key(home)
        val secret = KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        vault.save(api.session)
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, Placement(app.assets))
            db.updateSession(CookSession(db.recipes().single().id, 1.0, page = 2, showing = !paused))
        }
        KitchenSelection(app).select(key)
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>) =
                    modelClass.cast(Kitchen(app, CompanionServer(app, vault) { api }))!!
            })[Kitchen::class.java].also { it.setup.complete() }
        }
        ui.setContent { SousChef(kitchen) }
        return kitchen
    }

    private fun tap(label: String) {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label).performClick()
    }

    @Test fun expiredSignInWhilePausedKeepsTheCookAndRestrictsTheForm() {
        steps = listOf("Wash", "Simmer")
        val kitchen = start(paused = true)
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded && !kitchen.state.value.busy }
        val before = kitchen.state.value
        expired = true
        ui.runOnIdle { kitchen.server(ServerCommand.Refresh) }
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.busy && kitchen.serverStatus.value.host == null }
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Companion server")
        ui.onNodeWithText("Reconnect to Test kitchen").assertExists()
        ui.onNodeWithText("Create an account").assertDoesNotExist()
        val inputs = ui.onAllNodes(hasSetTextAction())
        inputs[0].performTextReplacement("example.org")
        inputs[1].performTextReplacement("other@example.org")
        inputs[2].performTextReplacement("temporary")
        ui.onNodeWithText("Sign in to server").performScrollTo().performClick()
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.onNodeWithText("Use the original server address and email for this kitchen.", substring = true).assertExists()
        ui.onNodeWithText("Sign in to server").assertIsNotEnabled()
        ui.onNodeWithText("Disconnect").assertIsNotEnabled()
        assertEquals(before.selected, kitchen.state.value.selected)
        assertEquals(before.session, kitchen.state.value.session)
        assertEquals(0, requests)
    }

    @Test fun manualRefreshKeepsThePausedStepAndRejectsSwitchingKitchens() {
        steps = listOf("Wash", "Simmer")
        val kitchen = start(paused = true)
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded && !kitchen.state.value.busy }
        val before = kitchen.state.value
        assertFalse(before.canSyncServer(before.selected))
        steps = steps.reversed()
        ui.runOnIdle { kitchen.server(ServerCommand.Refresh) }
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        assertEquals(before.session!!.copy(page = 1), kitchen.state.value.session)
        assertEquals(0, requests)
        ui.runOnIdle { kitchen.server(ServerCommand.Disconnect) }
        assertEquals(before.selected, kitchen.state.value.selected)
        assertTrue(kitchen.serverStatus.value.message.orEmpty().contains("Finish cooking"))
        tap("Resume · Step 1 of 2")
        ui.onNodeWithText("Simmer").assertExists()
    }

    @Test fun confirmLostReceiptCheckAndFinish() {
        val kitchen = start()
        tap("Update my pantry")
        tap("Cancel")
        assertEquals(0, requests)
        tap("Update my pantry")
        tap("Cook on server")
        ui.waitUntil(8_000) {
            ui.waitForIdle()
            kitchen.state.value.serverCook == ServerCookState.Unconfirmed && !kitchen.state.value.busy
        }
        val token = requireNotNull(kitchen.state.value.session?.serverToken)
        ui.onNodeWithContentDescription("Close").performClick()
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.session?.showing == false }
        val paused = kitchen.state.value
        val dish = paused.recipes.single()
        assertTrue(paused.canStartCook(dish))
        assertFalse(paused.canStartCook(Recipe(title = "Another dish")))
        assertFalse(paused.canStartCook(dish, PlannedMeal(dish.id, java.time.LocalDate.now())))
        ui.onNodeWithContentDescription("Stop cooking").assertDoesNotExist()
        tap("Resume to check the server result")
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.session?.showing == true }
        assertEquals(token, kitchen.state.value.session?.serverToken)
        tap("Check result")
        tap("Finish")
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.session == null }
        assertEquals(1, requests)
        assertEquals(400, kitchen.state.value.items.single().quantity.toInt())
        assertEquals(400, amount)
    }

    @Test fun offlineChoiceUsesLocalPreviewOnly() {
        val kitchen = start()
        tap("Update my pantry")
        tap("Update offline")
        tap("Finish")
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.session == null }
        assertEquals(0, requests)
        assertEquals(400, kitchen.state.value.items.single().quantity.toInt())
        assertEquals(500, amount)
    }
}
