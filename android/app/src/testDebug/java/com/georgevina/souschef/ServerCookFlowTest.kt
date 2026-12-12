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
    @Volatile private var requests = 0
    private val api = object : ServerWriter {
        override val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43))
        override fun homes() = listOf(home)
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
                    .put("steps", JSONArray().put(JSONObject().put("id", "step").put("text", "Simmer")))))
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

    private fun start(): Kitchen {
        val app = ui.activity.application
        val key = api.session.key(home)
        val secret = KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        vault.save(api.session)
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, Placement(app.assets))
            db.updateSession(CookSession(db.recipes().single().id, 1.0, page = 2))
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

    @Test fun confirmLostReceiptCheckAndFinish() {
        val kitchen = start()
        tap("Update my pantry")
        tap("Cancel")
        assertEquals(0, requests)
        tap("Update my pantry")
        tap("Cook on server")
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
