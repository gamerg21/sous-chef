package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerImportTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val home = ServerHome("kitchen", "Main", "owner", true)
    private val session = ServerSession(serverAddress("https://server.example.org")!!, "member@example.org", "A".repeat(43))
    private val key = session.key(home)
    private val entries = JSONArray()
    private val batches = mutableListOf<JSONObject>()
    private var revision = "a".repeat(64)
    private var failDownload = false
    private var applied = true
    private val api = object : ServerWriter {
        override val session = this@ServerImportTest.session
        override fun homes() = listOf(home)
        override fun upload(bytes: ByteArray) = error("Unexpected image")
        override fun photo(path: String) = error("Unexpected download")
        override fun absent(home: ServerHome, records: JSONArray) = emptySet<String>()
        override fun commit(batch: JSONObject): JSONObject {
            batches.add(batch)
            val ops = batch.getJSONArray("changes")
            val results = JSONArray()
            if (applied) for (i in 0 until ops.length()) {
                val id = ops.getJSONObject(i).getString("localId")
                results.put(JSONObject().put("localId", id).put("id", "server-$id").put("merged", false))
            }
            return JSONObject().put("householdId", home.id).put("sequence", batch.getLong("sequence"))
                .put("device", batch.getString("device")).put("applied", applied).put("results", results)
        }
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            if (operation == "companion:importPreview")
                return JSONObject().put("householdId", home.id).put("name", home.name)
                    .put("revision", revision).put("entries", entries)
            if (failDownload) throw IOException("Interrupted")
            return JSONObject().put(when (operation) {
                "inventory:list", "shoppingList:get" -> "items"
                "recipes:list" -> "recipes"
                "mealPlan:list" -> "entries"
                "expiry:list" -> "outcomes"
                else -> error(operation)
            }, JSONArray())
        }
    }

    private fun fixture(body: (KitchenStore, KitchenStore, ServerImport) -> Unit) {
        KitchenStore(app).use { local ->
            KitchenStore(app, key).use { db ->
                ServerMirror(api, home).refresh(db, rules)
                body(local, db, ServerImport(local, db, api, home))
            }
        }
    }

    @Test fun pairsOneToOneAndKeepsIndependentLotsAndCheckedItems() = fixture { local, db, importer ->
        val rice = Food(name = "Rice", quantity = 3.toBigDecimal(), unit = "kg")
        local.save(rice)
        local.save(rice.copy(id = newId()))
        local.save(rice.copy(id = newId(), unit = "g"))
        local.save(Food(name = "Rice", shopping = true))
        local.save(Food(name = "Rice", shopping = true, checked = true))
        entries.put(JSONObject().put("kind", "PantryItem").put("id", "stock").put("name", " RICE ")
            .put("unit", "KG").put("location", "pantry"))
        entries.put(JSONObject().put("kind", "ShoppingItem").put("id", "list").put("name", "Rice").put("checked", true))
        val review = importer.review()
        assertEquals(2, review.matched)
        assertEquals(3, review.added)
        assertTrue(review.changes.all { !it.op.has("remoteId") })
        assertFalse(review.changes.single { it.op.has("checked") }.op.getBoolean("checked"))
        assertTrue(batches.isEmpty())
        runBlocking { importer.confirm(review, rules) }
        assertEquals(5, importer.review().skipped)
        assertEquals(5, local.items().size)
        assertNull(db.readableDatabase.serverPending())
    }

    @Test fun matchUsesMealSlotRecipeDateAndHistoryAndProtectsSharedNutrition() = fixture { local, _, importer ->
        val day = LocalDate.now()
        val recipe = Recipe(title = "Beans")
        local.saveRecipe(recipe)
        local.saveMeal(PlannedMeal(recipe.id, day, MealSlot.Dinner))
        local.saveMeal(PlannedMeal(recipe.id, day, MealSlot.Lunch))
        local.recordOutcome(PantryOutcome("Leek", true, day, null))
        local.save(Food(name = "Rice", unit = "g", nutritionJSON = """{"proteinG":5}"""))
        entries.put(JSONObject().put("kind", "Recipe").put("id", "beans").put("name", "beans").put("photo", true))
        entries.put(JSONObject().put("kind", "PlannedMeal").put("id", "plan").put("name", day.toString())
            .put("recipeId", "beans").put("slot", "dinner"))
        entries.put(JSONObject().put("kind", "PantryOutcome").put("id", "event").put("name", "Leek")
            .put("on", day.toString()).put("outcome", "wasted"))
        entries.put(JSONObject().put("kind", "PantryItem").put("id", "stock").put("name", "Rice")
            .put("unit", "kg").put("location", "pantry"))
        val review = importer.review()
        assertEquals(3, review.matched)
        assertEquals(2, review.added)
        assertEquals(1, review.sharedLabels)
        assertFalse(review.changes.first().op.getJSONObject("fields").has("nutritionPer100g"))
        assertEquals("lunch", review.changes.last().op.getJSONObject("fields").getString("slot"))
        assertTrue(local.items().single().nutritionJSON!!.contains("proteinG"))
    }

    @Test fun abortsBeforeUploadOnStaleSourceCatalogWrongKitchenOrUnsentEdits() = fixture { local, db, importer ->
        val recipe = Recipe(title = "Beans")
        local.saveRecipe(recipe)
        val review = importer.review()
        local.saveRecipe(recipe.copy(notes = "New instructions"))
        assertThrows(ServerIssue::class.java) { runBlocking { importer.confirm(review, rules) } }
        val current = importer.review()
        revision = "b".repeat(64)
        assertThrows(ServerIssue::class.java) { runBlocking { importer.confirm(current, rules) } }
        assertThrows(IllegalArgumentException::class.java) { ServerImport(db, db, api, home) }
        assertThrows(IllegalArgumentException::class.java) { ServerImport(local, db, api, home.copy(id = "other")) }
        db.save(Food(name = "Unsynced"))
        assertThrows(ServerIssue::class.java) { importer.review() }
        assertTrue(batches.isEmpty())
    }

    @Test fun recordsMatchOnlyReceiptAndDoesNotResurrectRemovedRecipe() = fixture { local, _, importer ->
        val recipe = Recipe(title = "Beans")
        local.saveRecipe(recipe)
        entries.put(JSONObject().put("kind", "Recipe").put("id", "beans").put("name", "beans").put("photo", true))
        val review = importer.review()
        assertEquals(1, review.matched)
        runBlocking { importer.confirm(review, rules) }
        assertEquals(0, batches.single().getJSONArray("changes").length())
        entries.remove(0)
        local.saveMeal(PlannedMeal(recipe.id, LocalDate.now()))
        val next = importer.review()
        assertTrue(next.entries.isEmpty())
        assertEquals(1, next.missingRecipes)
        assertEquals(1, next.skipped)
    }

    @Test fun carriesRecipeLinkAcrossReviewBoundaryAndSuppressesReplaysOnDownloadFailure() = fixture { local, _, importer ->
        val recipe = Recipe(title = "Beans")
        local.saveRecipe(recipe)
        repeat(179) { local.save(Food(name = "Stock $it")) }
        local.saveMeal(PlannedMeal(recipe.id, LocalDate.now()))
        val first = importer.review()
        assertEquals(180, first.added)
        assertEquals(1, first.remaining)
        failDownload = true
        assertThrows(ServerIssue::class.java) { runBlocking { importer.confirm(first, rules) } }
        failDownload = false
        val id = "server-" + first.entries.first().copyId
        entries.put(JSONObject().put("kind", "Recipe").put("id", id).put("name", "Beans").put("photo", false))
        val second = importer.review()
        assertEquals(180, second.skipped)
        assertEquals(id, second.changes.single().op.getJSONObject("fields").getString("recipeId"))
        runBlocking { importer.confirm(second, rules) }
        assertTrue(importer.review().entries.isEmpty())
    }

    @Test fun interruptedReceiptRollsBackAndSettlesOnceAfterSchemaUpgrade() {
        val food = Food(name = "Kale")
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, rules)
            db.writableDatabase.execSQL("DROP TABLE server_imports")
            db.writableDatabase.version = 14
        }
        fixture { local, db, importer ->
            local.save(food)
            local.save(Food(name = "Corn"))
            val review = importer.review()
            db.writableDatabase.execSQL("""CREATE TRIGGER stopImport BEFORE INSERT ON server_imports
                WHEN (SELECT count(*) FROM server_imports) = 1 BEGIN SELECT RAISE(ABORT,'interrupted'); END""")
            assertThrows(android.database.SQLException::class.java) { runBlocking { importer.confirm(review, rules) } }
            assertNotNull(db.readableDatabase.serverPending())
            assertEquals(0L, android.database.DatabaseUtils.queryNumEntries(db.readableDatabase, "server_imports"))
            db.writableDatabase.execSQL("DROP TRIGGER stopImport")
            assertThrows(ServerIssue::class.java) { importer.review() }
        }
        KitchenStore(app, key).use { db ->
            ServerSync(api, home).run(db, rules, false)
            assertTrue(batches.last().getBoolean("settle"))
            assertEquals(batches.first().getString("device"), batches.last().getString("device"))
            assertEquals(2L, android.database.DatabaseUtils.queryNumEntries(db.readableDatabase, "server_imports"))
            assertNull(db.readableDatabase.serverPending())
        }
    }

    @Test fun cancelledSequenceNeverClaimsAnythingAndLinkedCreatesUseBatchIds() = fixture { local, db, importer ->
        val recipe = Recipe(title = "Kale")
        local.saveRecipe(recipe)
        local.saveMeal(PlannedMeal(recipe.id, LocalDate.now()))
        local.save(Food(name = "Kale", shopping = true, recipeId = recipe.id))
        val review = importer.review()
        assertTrue(review.changes.drop(1).all { it.op.getString("recipeLocalId") == review.entries.first().copyId })
        applied = false
        assertThrows(ServerIssue::class.java) { runBlocking { importer.confirm(review, rules) } }
        assertNull(db.readableDatabase.serverPending())
        assertEquals(review, importer.review())
    }
}
