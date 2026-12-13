package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.json.JSONArray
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
@OptIn(ExperimentalCoroutinesApi::class)
class ServerSyncFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun appRestoresAutomaticSyncAndSavesEditsDuringNetworkDelay() {
        val app = ui.activity.application
        val home = ServerHome("first", "Family kitchen", "member", true)
        val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43))
        val key = session.key(home)
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        vault.save(ServerSession(session.base, session.email, session.token, setOf(key.database)))
        val received = java.util.concurrent.LinkedBlockingQueue<Int>()
        val hold = java.util.concurrent.CountDownLatch(1)
        val api = object : ServerWriter {
            override val session = session
            @Volatile var amount = 500
            override fun homes() = listOf(home)
            override fun upload(bytes: ByteArray) = error("No photo")
            override fun photo(path: String) = error("No photo")
            override fun absent(home: ServerHome, records: JSONArray) = emptySet<String>()
            override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
                val empty = JSONArray()
                val result = JSONObject()
                return when (operation) {
                    "companion:capabilities" -> result.put("version", 1)
                    "inventory:list" -> result.put("items", empty.put(JSONObject()
                        .put("id", "stock").put("name", "Rice").put("unit", "g")
                        .put("quantity", amount).put("locationId", "pantry")))
                    "recipes:list" -> result.put("recipes", empty)
                    "shoppingList:get" -> result.put("items", empty)
                    "mealPlan:list" -> result.put("entries", empty)
                    "expiry:list" -> result.put("outcomes", empty)
                    else -> error(operation)
                }
            }
            override fun commit(batch: JSONObject): JSONObject {
                val op = batch.getJSONArray("changes").getJSONObject(0)
                val delta = op.getJSONObject("fields").getInt("quantityDelta")
                received.add(delta)
                check(hold.await(12, java.util.concurrent.TimeUnit.SECONDS))
                amount += delta
                return batch.put("applied", true).put("results", JSONArray().put(
                    JSONObject().put("localId", op.getString("localId")).put("id", "stock")))
            }
        }
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, Placement(app.assets))
            db.save(db.items().single().copy(quantity = 450.toBigDecimal()))
        }
        KitchenSelection(app).select(key)
        val vm = androidx.lifecycle.ViewModelStore()
        val kitchen = ui.runOnIdle {
            androidx.lifecycle.ViewModelProvider(vm, object : androidx.lifecycle.ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    modelClass.cast(Kitchen(app, CompanionServer(app, vault) { api }))!!
            })[Kitchen::class.java].also { it.setup.complete() }
        }
        fun waitFor(condition: () -> Boolean) = ui.waitUntil(8_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            condition()
        }
        try {
            ui.setContent { SousChef(kitchen) }
            waitFor { received.size == 1 }
            assertFalse(kitchen.state.value.busy)
            assertTrue(kitchen.serverStatus.value.syncing)
            ui.runOnIdle { kitchen.save(kitchen.state.value.items.single().copy(quantity = 400.toBigDecimal())) }
            waitFor { kitchen.state.value.items.single().quantity.toInt() == 400 }
            hold.countDown()
            waitFor { received.size == 2 && !kitchen.serverStatus.value.syncing }
            assertEquals(listOf(-50, -50), received.toList())
            assertEquals(400, api.amount)
            assertEquals(400, kitchen.state.value.items.single().quantity.toInt())
            assertFalse(kitchen.serverStatus.value.needsAttention)

            ui.runOnIdle { kitchen.server(ServerCommand.Automatic(home.id, true, background = true)) }
            waitFor { kitchen.serverStatus.value.background && !kitchen.state.value.busy }
            ui.runOnIdle { kitchen.save(kitchen.state.value.items.single().copy(quantity = 325.toBigDecimal())) }
            waitFor { kitchen.state.value.items.single().quantity.toInt() == 325 }
            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ui.runOnIdle { kitchen.setStopped(true) }
            assertFalse(kitchen.autoSync.active(key.database))
            val pass = ui.runOnIdle {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { kitchen.syncWhileAway() }
            }
            waitFor { pass.isCompleted }
            assertFalse(pass.isCancelled)
            assertEquals(listOf(-50, -50, -75), received.toList())
            assertEquals(325, api.amount)
            assertEquals(325, kitchen.state.value.items.single().quantity.toInt())
            assertFalse(kitchen.serverStatus.value.needsAttention)
        } finally {
            hold.countDown()
            ui.runOnIdle { vm.clear() }
        }
    }

    @Test fun backgroundNeedsSeparateConsentAndEncryptedTransport() {
        val home = ServerHome("first", "Test kitchen", "owner", true)
        val state = KitchenState(selected = "server-" + "a".repeat(64) + ".db", serverName = home.name)
        var status by mutableStateOf(ServerStatus(true, "https://example.org", "cook@example.org", home))
        val sent = mutableListOf<ServerCommand.Automatic>()
        ui.setContent {
            MaterialTheme {
                ServerSettings(state, status) { command ->
                    val change = command as ServerCommand.Automatic
                    sent.add(change)
                    status = status.copy(automatic = change.enabled, background = change.background)
                }
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
        val toggle = "Sync in background"
        ui.onNodeWithText(toggle).assertDoesNotExist()
        ui.runOnIdle { status = status.copy(automatic = true) }
        tap(toggle)
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { assertTrue(sent.isEmpty()) }
        tap(toggle)
        ui.onNodeWithText("Allow background sync").performClick()
        ui.runOnIdle { assertTrue(sent.single().background) }
        tap(toggle)
        ui.runOnIdle {
            assertTrue(status.automatic)
            assertFalse(status.background)
            status = status.copy(host = "http://kitchen.lan")
        }
        ui.onNodeWithText(toggle).assertDoesNotExist()
    }

    @Test fun automaticNeedsConfirmationAndStopsOnPauseOrDisable() = runTest {
        val key = "server-" + "a".repeat(64) + ".db"
        val home = ServerHome("first", "Test kitchen", "owner", true)
        val state = KitchenState(selected = key, serverName = home.name)
        var status by mutableStateOf(ServerStatus(true, "https://example.org", "cook@example.org", home))
        var calls = 0
        var refreshes = 0
        val scheduler = ServerAutoSync(this) { calls++; ServerAutoSync.Result.Done }
        ui.setContent {
            MaterialTheme {
                if (status.automatic) ServerSyncLifecycle(key, scheduler)
                KitchenRefresh(true, status.syncing, Modifier.testTag("pull"), {
                    if (status.automatic) scheduler.now(key) else refreshes++
                }) {
                    ServerSettings(state, status) {
                        val change = it as ServerCommand.Automatic
                        assertEquals(home.id, change.homeId)
                        status = status.copy(automatic = change.enabled)
                    }
                }
            }
        }
        fun tapSync() = ui.onNodeWithText("Sync automatically").performScrollTo().performClick()
        fun pullDown() {
            ui.onNodeWithTag("pull").performTouchInput { swipeDown() }
            ui.waitForIdle()
            runCurrent()
        }
        pullDown()
        assertEquals(1, refreshes)
        tapSync()
        ui.onNodeWithText("Cancel").performClick()
        ui.waitForIdle()
        assertFalse(status.automatic)
        assertFalse(scheduler.active(key))
        tapSync()
        ui.onNodeWithText("Turn on sync").performClick()
        ui.waitForIdle()
        assertTrue(status.automatic)
        assertTrue(scheduler.active(key))
        advanceTimeBy(1_501)
        assertEquals(1, calls)
        pullDown()
        assertEquals(2, calls)
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(scheduler.active(key))
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        ui.waitForIdle()
        assertTrue(scheduler.active(key))
        advanceTimeBy(1_501)
        assertEquals(3, calls)
        tapSync()
        ui.waitForIdle()
        assertFalse(status.automatic)
        assertFalse(scheduler.active(key))
        advanceUntilIdle()
        assertEquals(3, calls)
    }
}
