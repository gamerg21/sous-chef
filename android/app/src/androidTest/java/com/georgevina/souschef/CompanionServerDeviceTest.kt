package com.georgevina.souschef

import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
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

// Only run with a fresh disposable Sous Chef server forwarded to device
// loopback. Never open the app's default database, vault or selection file.
@RunWith(AndroidJUnit4::class)
class CompanionServerDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun connectRefreshSwitchReopenAndSignOutOnIsolatedWebServer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "cook-${newId().lowercase()}@example.org"
        val password = newId()
        val address = "http://127.0.0.1:18064"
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
            ui.runOnIdle { status = result; state = refreshed }
        }
        val local = Food(name = "Local only")
        db.save(local)
        try {
            ui.runOnIdle {
                ui.activity.window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            ui.setContent { MaterialTheme { ServerSettings(state, status) { commands.add(it) } } }
            tap("Create an account")
            val fields = ui.onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement(address)
            fields[1].performTextReplacement(email)
            fields[2].performTextReplacement("Fixture")
            fields[3].performTextReplacement(password)
            tap("Create server account")
            runCommand()
            val session = requireNotNull(ServerVault(EncryptedAccountFile(app, alias)).load())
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
            tap("Second kitchen · owner")
            runCommand()
            assertTrue(db.items().isEmpty() && db.recipes().isEmpty() && db.meals().isEmpty())
            tap(home.name + " · owner")
            runCommand()
            assertEquals(changed, db.items().single { !it.shopping })
            tap("Disconnect")
            ui.onNodeWithText("Disconnect server").performClick()
            runCommand()
            assertEquals(listOf(local), db.items())
            assertNull(vault.load())
            assertThrows(ServerSessionEnded::class.java) { client.homes() }
            val signedIn = CompanionClient.authenticate(address, email, password, false, "")
            try { assertEquals(2, signedIn.homes().size) } finally { signedIn.signOut() }
        } finally {
            db.close()
            vault.clear()
            files.forEach { app.deleteDatabase(it) }
        }
    }
}
