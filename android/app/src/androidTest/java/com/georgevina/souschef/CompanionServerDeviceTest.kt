package com.georgevina.souschef

import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal fun fixtureClient(address: String, email: String, password: String, create: Boolean, name: String): CompanionClient {
    require(address == "http://127.0.0.1:18064")
    return CompanionClient.authenticate(address, email, password, create, name, "$address/")
}

// Only run with a fresh disposable Sous Chef server forwarded to device
// loopback. Never open the app's default database, vault or selection file.
@RunWith(AndroidJUnit4::class)
class CompanionServerDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun serverPolicyIsLimitedToTheHomeTransport() {
        val policy = android.security.NetworkSecurityPolicy.getInstance()
        assertFalse(policy.isCleartextTrafficPermitted("example.org"))
        assertFalse(policy.isCleartextTrafficPermitted("kitchen.lan"))
        assertFalse(policy.isCleartextTrafficPermitted("192.168.1.20"))
        val tls = InstrumentationRegistry.getInstrumentation().targetContext.packageName ==
            "com.georgevina.souschef.companioncheck"
        assertEquals(!tls, policy.isCleartextTrafficPermitted(HOME_TRANSPORT))
        if (!tls) return
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableTls") == "true")
        val failure = assertThrows(javax.net.ssl.SSLException::class.java) {
            CompanionClient.authenticate("https://127.0.0.1:18066", "test@example.org", newId(), true, "Fixture")
        }
        assertTrue(serverError(failure).contains("HTTPS certificate"))
    }

    @Test fun connectRefreshSwitchReopenAndSignOutOnIsolatedWebServer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "cook-${newId().lowercase()}@example.org"
        val password = newId()
        val tls = app.packageName == "com.georgevina.souschef.companioncheck"
        val address = if (tls) "https://127.0.0.1:18065" else "http://127.0.0.1:18064"
        val alias = "fixture-${newId()}"
        val vault = ServerVault(EncryptedAccountFile(app, alias))
        val files = mutableSetOf<String>()
        val fixture = object : ContextWrapper(app) {
            fun file(db: String) = "$alias-$db".also(files::add)
            override fun getDatabasePath(db: String) = app.getDatabasePath(file(db))
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                app.openOrCreateDatabase(file(db), mode, factory)
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                              handler: DatabaseErrorHandler?) =
                app.openOrCreateDatabase(file(db), mode, factory, handler)
        }
        val rules = Placement(app.assets)
        val server = CompanionServer(fixture, vault)
        var db = KitchenStore(fixture)
        val commands = LinkedBlockingQueue<ServerCommand>()
        var status by mutableStateOf(ServerStatus(true))
        fun snapshot() = KitchenState(db.items(), db.recipes(), meals = db.meals(), selected = db.scopeId)
        var state by mutableStateOf(snapshot())
        fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()
        fun runCommand() {
            val cmd = requireNotNull(commands.poll(3, TimeUnit.SECONDS))
            val result = server.run(cmd, db, rules) { target ->
                if (target !== db) db.close()
                db = target
            }
            val refreshed = snapshot()
            ui.runOnIdle {
                status = if (cmd is ServerCommand.Automatic) result.copy(homes = status.homes) else result
                state = refreshed
            }
        }
        val local = Food(name = "Local only")
        db.save(local)
        try {
            ui.runOnIdle {
                ui.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                ui.activity.window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            val exchanges = LinkedBlockingQueue<Result<Unit>>()
            val phase = java.util.concurrent.atomic.AtomicReference("timer")
            val scope = ui.runOnIdle { ui.activity.lifecycleScope }
            val scheduler = ServerAutoSync(scope) { selected ->
                phase.set("entered")
                val outcome = runCatching {
                    check(selected == db.scopeId)
                    status = status.copy(syncing = true)
                    val synced = withContext(Dispatchers.IO) {
                        phase.set("network")
                        server.automatic(db, rules) { apply ->
                            phase.set("publish")
                            apply()
                        }
                    }
                    status = synced
                    state = snapshot()
                }
                exchanges.add(outcome)
                ServerAutoSync.Result.Done
            }
            fun awaitExchange() {
                ui.waitForIdle()
                assertTrue("Expected enabled server sync", status.automatic)
                assertTrue("Expected active foreground lifecycle", ui.runOnIdle { scheduler.active(db.scopeId) })
                try { ui.waitUntil(15_000) { exchanges.isNotEmpty() } } catch (e: ComposeTimeoutException) {
                    val foreground = ui.runOnIdle { scheduler.active(db.scopeId) }
                    throw AssertionError("Sync timed out during ${phase.get()}, active=${scope.isActive}, foreground=$foreground", e)
                }
                exchanges.remove().getOrThrow()
                ui.waitForIdle()
            }
            ui.setContent {
                MaterialTheme {
                    if (status.automatic) ServerSyncLifecycle(state.selected, scheduler)
                    KitchenRefresh(status.automatic, status.syncing, Modifier.testTag("pull"), {
                        scheduler.now(state.selected)
                    }) {
                        ServerSettings(state, status) { commands.add(it) }
                    }
                }
            }
            tap("Create an account")
            val fields = ui.onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement(address)
            fields[1].performTextReplacement(email)
            fields[2].performTextReplacement("Fixture")
            fields[3].performTextReplacement(password)
            tap("Create server account")
            if (tls) {
                ui.onNodeWithText("Use local HTTP").assertDoesNotExist()
            } else {
                ui.onNodeWithText("$address/").assertIsDisplayed()
                ui.onNodeWithText("Cancel").performClick()
                assertTrue(commands.isEmpty())
                assertNull(vault.load())
                tap("Create server account")
                ui.onNodeWithText("Use local HTTP").performClick()
            }
            runCommand()
            if (tls) ui.onNodeWithText("Unencrypted connection", substring = true).assertDoesNotExist()
            else ui.onNodeWithText("Unencrypted connection · $address/").performScrollTo().assertIsDisplayed()
            val session = requireNotNull(ServerVault(EncryptedAccountFile(app, alias)).load())
            assertEquals(if (tls) null else "$address/", session.confirmedHttp)
            val client = CompanionClient(session)
            val home = client.homes().single()
            assertEquals(session.key(home), db.source)
            assertTrue(db.items().isEmpty())
            val encrypted = app.noBackupFilesDir.resolve(alias).readBytes().toString(Charsets.UTF_8)
            assertFalse(encrypted.contains(session.token) || encrypted.contains(password) || encrypted.contains(email))
            val date = LocalDate.now()
            fun args() = JSONObject().put("householdId", home.id)
            val item = client.call("inventory:create", args().put("name", "Carrots").put("unit", "g")
                .put("locationId", "fridge").put("quantity", 300).put("expiresOn", date.toString())) as JSONObject
            val recipe = client.call("recipes:create", args().put("title", "Test soup").put("servings", 2)
                .put("ingredients", JSONArray().put(JSONObject().put("name", "Carrots").put("quantity", 100).put("unit", "g")))
                .put("steps", JSONArray().put(JSONObject().put("text", "Simmer.")))) as String
            client.call("shoppingList:addItem", args().put("name", "Broth").put("recipeId", recipe))
            client.call("mealPlan:add", args().put("recipeId", recipe).put("date", date.toString()).put("slot", "lunch"))
            client.call("expiry:record", args().put("name", "Mint").put("clientId", newId())
                .put("on", date.toString()).put("outcome", "used"))
            client.call("households:create", JSONObject().put("name", "Second kitchen"))
            tap("Refresh from server")
            runCommand()
            val soup = db.recipes().single()
            assertEquals("Simmer.", soup.steps.single().text)
            assertEquals(soup.id, db.meals().single().recipeId)
            assertEquals(soup.id, db.items().single { it.shopping }.recipeId)
            assertEquals("Mint", db.outcomes().single().name)
            val carrots = db.items().single { !it.shopping }
            assertEquals(Place.Fridge, carrots.place)
            db.save(carrots.copy(note = "Offline edit"))
            val original = db.source
            db.close()
            db = KitchenStore(fixture, original)
            assertEquals("Offline edit", db.items().single { !it.shopping }.note)
            assertEquals(email, server.restore(db).email)
            assertEquals(home.id, server.restore(db).selected?.id)
            client.call("inventory:update", JSONObject().put("id", item.id()).put("quantity", 450))
            tap("Refresh from server")
            runCommand()
            val changed = db.items().single { !it.shopping }
            assertEquals(450, changed.quantity.toInt())
            assertEquals("Offline edit", changed.note)
            fun sync() {
                tap("Sync now")
                ui.onNodeWithText("Send changes").performClick()
                runCommand()
            }
            db.save(changed.copy(quantity = 400.toBigDecimal()))
            val bytes = PhotoCodec.encode(android.graphics.Bitmap.createBitmap(60, 60, android.graphics.Bitmap.Config.ARGB_8888))
            val digest = db.photos.stage(bytes)
            val stew = Recipe(title = "Offline stew", favorited = true, photo = digest,
                ingredients = listOf(Ingredient("Lentils", 2.0, "cup", mappingLabel = "Dry lentils")),
                steps = listOf(RecipeStep("Cook slowly.")))
            db.saveRecipe(stew)
            db.saveMeal(PlannedMeal(stew.id, date, servings = 3, note = "For dinner"))
            db.save(Food(name = "Lentils", shopping = true, recipeId = stew.id, checked = true))
            db.recordOutcome(PantryOutcome("Parsley", true, date, date))
            client.call("inventory:update", JSONObject().put("id", item.id()).put("quantityDelta", -50))
            tap("Sync now")
            ui.onNodeWithText("Cancel").performClick()
            assertTrue(commands.isEmpty())
            sync()
            fun serverCarrots() = client.rows(home, "inventory:list").getJSONArray("items").getJSONObject(0)
            assertEquals(350, serverCarrots().getInt("quantity"))
            assertEquals("Offline edit", serverCarrots().getString("notes"))
            val downloaded = db.recipes().single { it.id == stew.id }
            assertTrue(downloaded.favorited)
            assertEquals("Dry lentils", downloaded.ingredients.single().mappingLabel)
            assertArrayEquals(bytes, db.photos.read(requireNotNull(downloaded.photo)))
            assertEquals(3, db.meals().single { it.recipeId == stew.id }.servings)
            val lentils = db.items().single { it.recipeId == stew.id }
            assertTrue(lentils.checked)
            assertEquals(2, db.outcomes().size)
            assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())

            // Lose the reply after a real committed deduction. Edit again,
            // close SQLite and recover using only durable data and the server.
            val failing = object : ServerWriter by client {
                override fun commit(batch: JSONObject): JSONObject {
                    client.commit(batch)
                    throw java.io.IOException("Interrupted reply")
                }
            }
            val saved = db.items().single { !it.shopping }
            db.save(saved.copy(quantity = 325.toBigDecimal()))
            assertThrows(java.io.IOException::class.java) { ServerSync(failing, home).run(db, rules, true) }
            assertEquals(325, serverCarrots().getInt("quantity"))
            db.save(saved.copy(quantity = 300.toBigDecimal()))
            db.remove(lentils)
            db.close()
            db = KitchenStore(fixture, original)
            sync()
            assertEquals(300, serverCarrots().getInt("quantity"))
            assertEquals(1, client.rows(home, "shoppingList:get").getJSONArray("items").length())
            val remaining = db.items().single { !it.shopping }
            assertEquals(300, remaining.quantity.toInt())
            val broth = client.rows(home, "shoppingList:get").getJSONArray("items").getJSONObject(0)
            client.call("shoppingList:deleteItem", JSONObject().put("id", broth.id()))
            sync()
            assertTrue(db.items().none { it.shopping })
            assertEquals(300, serverCarrots().getInt("quantity"))
            tap("Sync automatically")
            ui.onNodeWithText("Cancel").performClick()
            assertTrue(commands.isEmpty())
            db.save(remaining.copy(note = "Automatic edit"))
            tap("Sync automatically")
            ui.onNodeWithText("Turn on sync").performClick()
            runCommand()
            awaitExchange()
            assertTrue(server.restore(db).automatic)
            assertEquals("Automatic edit", serverCarrots().getString("notes"))
            db.save(remaining.copy(note = "Latest edit"))
            ui.runOnIdle { repeat(3) { scheduler.edited(db.scopeId) } }
            awaitExchange()
            assertEquals("Latest edit", serverCarrots().getString("notes"))
            client.call("inventory:update", JSONObject().put("id", item.id()).put("quantity", 285))
            ui.onNodeWithTag("pull").performTouchInput { swipeDown() }
            awaitExchange()
            assertEquals(285, db.items().single().quantity.toInt())
            ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            client.call("inventory:update", JSONObject().put("id", item.id()).put("quantity", 275))
            ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            awaitExchange()
            assertEquals(275, db.items().single().quantity.toInt())
            tap("Second kitchen · owner")
            runCommand()
            assertTrue(db.items().isEmpty() && db.recipes().isEmpty() && db.meals().isEmpty())
            assertFalse(server.restore(db).automatic)
            assertFalse(ui.runOnIdle { scheduler.active(db.scopeId) })
            tap(home.name + " · owner")
            runCommand()
            awaitExchange()
            assertTrue(server.restore(db).automatic)
            assertEquals(275, db.items().single { !it.shopping }.quantity.toInt())
            tap("Sync automatically")
            runCommand()
            assertFalse(server.restore(db).automatic)
            assertFalse(ui.runOnIdle { scheduler.active(db.scopeId) })
            tap("Disconnect")
            ui.onNodeWithText("Disconnect server").performClick()
            runCommand()
            assertEquals(listOf(local), db.items())
            assertNull(vault.load())
            assertThrows(ServerSessionEnded::class.java) { client.homes() }
            val signedIn = if (tls) CompanionClient.authenticate(address, email, password, false, "")
                else fixtureClient(address, email, password, false, "")
            try { assertEquals(2, signedIn.homes().size) } finally { signedIn.signOut() }
        } finally {
            db.close()
            vault.clear()
            files.forEach { app.deleteDatabase(it) }
        }
    }
}
