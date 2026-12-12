package com.georgevina.souschef

import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerImportDeviceTest {
    @Test fun importIntoPopulatedKitchenAndRecoverLostReply() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fixture-${newId()}.db"
        val isolated = object : ContextWrapper(app) {
            override fun getDatabasePath(db: String) = app.getDatabasePath(name)
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                app.openOrCreateDatabase(name, mode, factory)
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                              handler: DatabaseErrorHandler?) =
                app.openOrCreateDatabase(name, mode, factory, handler)
        }
        check(!app.getDatabasePath(name).exists())
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val client = CompanionClient.authenticate("http://127.0.0.1:18064",
            "import-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            vault.save(client.session)
            val rules = Placement(app.assets)
            val day = LocalDate.now()
            val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff438765.toInt())
            val bytes = PhotoCodec.encode(bitmap)
            bitmap.recycle()
            val digest = photoDigest(bytes)
            val recipe = Recipe(title = "Rice bowls", photo = digest, notes = "Local",
                ingredients = listOf(Ingredient("Rice", 50.0, "g")), steps = listOf(RecipeStep("Cook.")))
            val stock = Food(name = "Rice", quantity = 123.toBigDecimal(), unit = "g")
            KitchenStore(isolated).use { local ->
                local.photos.attach(local.photos.stage(bytes))
                local.saveRecipe(recipe)
                local.save(stock)
                local.save(Food(name = "Beans", shopping = true, recipeId = recipe.id))
                local.saveMeal(PlannedMeal(recipe.id, day))
                local.recordOutcome(PantryOutcome("Corn", true, day, day))
            }
            val server = CompanionServer(isolated, vault)
            val loseReply = object : ServerWriter by client {
                override fun commit(batch: JSONObject): JSONObject {
                    client.commit(batch)
                    throw IOException("Simulated interrupted reply")
                }
            }
            val interrupted = CompanionServer(isolated, vault) { loseReply }
            KitchenStore(app, key).use { db ->
                val sync = ServerSync(client, home)
                sync.run(db, rules, false)
                db.saveRecipe(recipe.copy(id = newId(), notes = "Server", photo = null))
                db.save(stock.copy(id = newId(), quantity = 500.toBigDecimal()))
                sync.run(db, rules, true)
                val review = runBlocking { server.importLocal(db, rules, ServerCommand.ReviewImport) }.importReview!!
                assertEquals(2, review.matched)
                assertEquals(3, review.added)
                assertEquals(1, review.images)
                assertTrue(client.rows(home, "mealPlan:list").getJSONArray("entries").length() == 0)
                assertThrows(IOException::class.java) {
                    runBlocking { interrupted.importLocal(db, rules, ServerCommand.ConfirmImport(review)) }
                }
                assertNotNull(db.readableDatabase.serverPending())
                assertEquals(1, client.rows(home, "mealPlan:list").getJSONArray("entries").length())
            }
            KitchenStore(app, key).use { db ->
                ServerSync(client, home).run(db, rules, false)
                assertNull(db.readableDatabase.serverPending())
                val repeat = runBlocking { server.importLocal(db, rules, ServerCommand.ReviewImport) }.importReview!!
                assertTrue(repeat.entries.isEmpty())
                assertEquals(5, repeat.skipped)
                assertEquals(1, client.rows(home, "shoppingList:get").getJSONArray("items").length())
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
            KitchenStore(app, key).use { db ->
                val saved = db.recipes().single()
                assertEquals("Server", saved.notes)
                assertNotNull(db.photos.read(requireNotNull(saved.photo)))
                assertEquals(saved.id, db.meals().single().recipeId)
                assertEquals(saved.id, db.items().single { it.shopping }.recipeId)
                assertEquals(500, db.items().single { !it.shopping }.quantity.toInt())
                assertTrue(db.outcomes().single().wasted)
            }
            KitchenStore(isolated).use { local ->
                assertEquals("Local", local.recipes().single().notes)
                assertEquals(123, local.items().single { !it.shopping }.quantity.toInt())
                assertEquals(recipe.id, local.meals().single().recipeId)
                assertArrayEquals(bytes, local.photos.read(digest))
                val newRecipe = recipe.copy(id = newId(), title = "New soup", favorited = true)
                local.saveRecipe(newRecipe)
                local.saveMeal(PlannedMeal(newRecipe.id, day.plusDays(1)))
                local.save(Food(name = "Carrots", shopping = true, recipeId = newRecipe.id))
                local.save(Food(name = "Corn", unit = "g", photo = digest))
            }
            KitchenStore(app, key).use { db ->
                val batch = runBlocking { server.importLocal(db, rules, ServerCommand.ReviewImport) }.importReview!!
                assertEquals(4, batch.added)
                assertEquals(5, batch.skipped)
                runBlocking { server.importLocal(db, rules, ServerCommand.ConfirmImport(batch)) }
                val soup = db.recipes().single { it.title == "New soup" }
                assertTrue(soup.favorited)
                assertEquals(soup.id, db.meals().single { it.day == day.plusDays(1) }.recipeId)
                assertEquals(soup.id, db.items().single { it.name == "Carrots" }.recipeId)
                assertNotNull(db.items().single { it.name == "Corn" }.photo)
                assertNotNull(soup.photo)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
        } finally {
            try { client.signOut() } finally {
                vault.clear()
                app.deleteDatabase(name)
                file?.let { app.deleteDatabase(it) }
            }
        }
    }
}
