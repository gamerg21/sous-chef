package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import java.time.LocalDate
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
class ServerSyncTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val home = ServerHome("kitchen", "Main", "owner", true)
    private val session = ServerSession(serverAddress("https://server.example.org")!!, "member@example.org", "A".repeat(43))
    private val key = session.key(home)

    private inner class Api : ServerWriter {
        override val session = this@ServerSyncTest.session
        var expiry: String? = null
        var barcode: String? = null
        var facts: JSONObject? = null
        var quantity = 500
        var unit = "g"
        var hide = false
        var removed = false
        var supportsSync = true
        var recipeReview = false
        var bread: JSONObject? = null
        var cooking = true
        var failPull = false
        var calls = 0
        val batches = mutableListOf<JSONObject>()
        var answer: (JSONObject) -> JSONObject = { error("Unexpected commit") }
        override fun homes() = listOf(home)
        override fun upload(bytes: ByteArray): String = error("Unexpected image")
        override fun photo(path: String): ByteArray = error("Unexpected download")
        override fun absent(home: ServerHome, records: JSONArray) = if (removed) setOf("stock") else emptySet()
        override fun commit(batch: JSONObject): JSONObject {
            batches.add(batch)
            return answer(batch)
        }
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            calls++
            if (failPull && operation == "inventory:list") throw IOException("Lost download")
            val result = JSONObject()
            return when (operation) {
                "companion:capabilities" -> result.put("version", if (supportsSync) 1 else 0).put("cooking", cooking).put("recipeReview", recipeReview)
                "inventory:list" -> result.put("items", JSONArray().apply {
                    if (!hide) put(JSONObject().put("id", "stock").put("name", "Oats").put("unit", unit)
                        .put("barcode", barcode).put("foodFacts", facts)
                        .put("locationId", "pantry").put("expiresOn", expiry).put("quantity", quantity).put("notes", "From server"))
                })
                "recipes:list" -> result.put("recipes", JSONArray().apply { bread?.let { put(it) } })
                "shoppingList:get" -> result.put("items", JSONArray())
                "mealPlan:list" -> result.put("entries", JSONArray())
                "expiry:list" -> result.put("outcomes", JSONArray())
                else -> error(operation)
            }
        }
    }

    private fun bread(step: String, grams: Int = 300, suffix: String = "") = JSONObject()
        .put("id", "bread").put("title", "Bread").put("notes", "Note $suffix")
        .put("steps", JSONArray().put(JSONObject().put("id", "rest${suffix.length}").put("text", step)))
        .put("ingredients", JSONArray().put(JSONObject().put("id", "flour${suffix.length}").put("name", "Flour")
            .put("quantity", grams).put("unit", "g").put("mapping", JSONObject().put("inventoryItemLabel", "AP"))))

    @Test fun serverRefreshKeepsPackageFactsOnlyForTheSelectedBarcode() {
        val api = Api().apply { barcode = "049000028911" }
        val mirror = ServerMirror(api, home)
        KitchenStore(app, key).use { db ->
            mirror.refresh(db, rules)
            db.save(db.items().single().copy(foodFactsJSON = """{"brand":"Old"}"""))
            api.barcode = "0049000028911"
            mirror.refresh(db, rules)
            assertNotNull(db.items().single().foodFactsJSON)
            api.barcode = "96385074"
            mirror.refresh(db, rules)
            val row = db.items().single()
            assertEquals(api.barcode, row.barcode)
            assertNull(row.foodFactsJSON)
            db.save(row.copy(barcode = "3017620422003"))
            api.facts = JSONObject().put("brand", "Another")
            mirror.refresh(db, rules)
        }
        KitchenStore(app, key).use { db ->
            mirror.refresh(db, rules)
            assertEquals("3017620422003", db.items().single().barcode)
            assertNull(db.items().single().foodFactsJSON)
            assertEquals(1, serverChanges(db.serverBase(), db.serverRows()).size)
        }
    }

    @Test fun legacyRecipeRefreshHoldsCompetingStepsAndPreservesIndependentChanges() {
        val api = Api().apply { bread = bread("Rest") }
        val sync = ServerSync(api, home)
        val first = KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val row = db.recipes().single()
            db.saveRecipeEdit(row, row.copy(steps = listOf(row.steps.single().copy(text = "Rest 10 minutes"))))
            api.bread = bread("Rest 15 minutes", 400, "from owner")
            sync.run(db, rules, false)
            val review = db.syncOverview(rules)!!.recipes.single()
            assertEquals(setOf(RecipePart.Steps), review.parts)
            assertEquals(400.0, review.mine.ingredients.single().quantity!!, 0.0)
            assertEquals("Note from owner", review.mine.notes)
            assertEquals("Rest 10 minutes", review.mine.steps.single().text)
            assertEquals("Rest 15 minutes", review.theirs.steps.single().text)
            assertEquals(RECIPE_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
            review
        }
        KitchenStore(app, key).use { db ->
            assertEquals(first, db.recipeReviews().single())
            db.resolveRecipe(first, RecipeChoice.Device)
            api.bread = bread("Rest 20 minutes", 400, "changed again")
            assertEquals(RECIPE_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
            assertTrue(api.batches.isEmpty())
            assertThrows(StalePlan::class.java) { db.resolveRecipe(first, RecipeChoice.Device) }
            db.resolveRecipe(db.recipeReviews().single(), RecipeChoice.Both)
            assertEquals("Rest 20 minutes", db.storedRecipe(first.mine.id)!!.steps.single().text)
            assertEquals("Rest 10 minutes", db.recipes().single { it.id != first.mine.id }.steps.single().text)
            val change = serverChanges(db.serverBase(), db.serverRows()).single()
            assertFalse(change.op.has("remoteId"))
        }
    }

    @Test fun recipeGuardUsesOnlyChangedListsAndRechecksAfterInterruptedDownload() {
        val api = Api().apply { recipeReview = true; bread = bread("Rest") }
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val dish = db.recipes().single()
            db.saveRecipeEdit(dish, dish.copy(ingredients = emptyList()))
            api.answer = { input ->
                val op = input.getJSONArray("changes").getJSONObject(0)
                val expected = op.getJSONObject("expectedRecipe")
                assertFalse(expected.has("steps"))
                val flour = expected.getJSONArray("ingredients").getJSONObject(0)
                assertEquals("AP", flour.getJSONObject("mapping").getString("inventoryItemLabel"))
                assertEquals(300, flour.getInt("quantity"))
                assertEquals(0, op.getJSONObject("fields").getJSONArray("ingredients").length())
                api.bread = bread("Knead", 450, "owner")
                reply(input, false)
            }
            api.failPull = true
            assertEquals("Lost download", assertThrows(IOException::class.java) { sync.run(db, rules, true) }.message)
            assertNull(db.readableDatabase.serverPending())
            api.failPull = false
            assertEquals(RECIPE_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
            val review = db.recipeReviews().single()
            assertEquals(setOf(RecipePart.Ingredients), review.parts)
            assertEquals("Knead", review.mine.steps.single().text)
            assertEquals(450.0, review.theirs.ingredients.single().quantity!!, 0.0)
            assertTrue(review.mine.ingredients.isEmpty())
            assertNull(review.attempted)
            assertEquals(2, api.batches.size)
            // An incomplete list is not a decision. A later complete
            // refresh with matching values may settle it automatically.
            api.bread = null
            sync.run(db, rules, false)
            assertEquals(review, db.recipeReviews().single())
            api.bread = bread("Knead", 450, "new").put("ingredients", JSONArray())
            sync.run(db, rules, false)
            assertTrue(db.recipeReviews().isEmpty())
            assertEquals(0, db.syncOverview(rules)!!.total)
            assertThrows(StalePlan::class.java) { db.resolveRecipe(review, RecipeChoice.Device) }
        }
    }

    @Test fun regeneratedServerRowIdsDoNotReplaceDeviceIdsOrSendAnotherUpdate() {
        val api = Api().apply { bread = bread("Rest") }
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val dish = db.recipes().single()
            val edited = dish.copy(steps = listOf(RecipeStep("Fold")))
            db.saveRecipeEdit(dish, edited)
            api.answer = { input ->
                val op = input.getJSONArray("changes").getJSONObject(0)
                assertFalse(op.has("expectedRecipe"))
                assertEquals(setOf("steps"), op.getJSONObject("fields").keys().asSequence().toSet())
                api.bread = bread("Fold", 300, "again")
                reply(input).also { it.getJSONArray("results").getJSONObject(0).put("id", "bread") }
            }
            sync.run(db, rules, true)
            sync.run(db, rules, true)
            assertEquals(1, api.batches.size)
            val current = db.recipes().single()
            assertEquals(edited.steps, current.steps)
            assertEquals(edited.ingredients, current.ingredients)
            assertEquals(CloudRecords.recipe(current), db.serverBase().getValue(dish.id).row)
            assertTrue(db.recipeReviews().isEmpty())
        }
    }

    @Test fun acceptingHouseholdListsReattachesAPausedTimerAndCheckedIngredient() {
        val api = Api().apply { bread = bread("Bake") }
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val dish = db.recipes().single()
            val local = dish.copy(steps = dish.steps + RecipeStep("Serve"),
                ingredients = dish.ingredients + Ingredient("Salt"))
            db.saveRecipeEdit(dish, local)
            val timer = CookTimer("Step 1", 600)
            val pause = CookSession(dish.id, 1.0, page = 1, showing = false,
                gathered = setOf(dish.ingredients.single().id), timers = listOf(timer))
            db.updateSession(pause)
            val changed = bread("Bake", suffix = "owner")
            changed.getJSONArray("ingredients").put(JSONObject().put("id", "oil").put("name", "Oil"))
            changed.put("steps", JSONArray().put(JSONObject().put("id", "preheat").put("text", "Preheat"))
                .put(changed.getJSONArray("steps").getJSONObject(0)))
            api.bread = changed
            sync.run(db, rules, false)
            val review = db.recipeReviews().single()
            assertEquals(RecipePart.entries.toSet(), review.parts)
            db.resolveRecipe(review, RecipeChoice.Household)
            assertEquals(pause.copy(page = 2, timers = listOf(timer.copy(label = "Step 2")),
                gathered = setOf(review.theirs.ingredients.first().id)), db.cookSession())
        }
    }

    private fun reply(input: JSONObject, applied: Boolean = true): JSONObject {
        val result = JSONArray()
        if (applied) {
            val op = input.getJSONArray("changes").getJSONObject(0)
            result.put(JSONObject().put("localId", op.getString("localId")).put("id", "stock").put("merged", false))
        }
        return JSONObject().put("householdId", home.id).put("sequence", input.getLong("sequence"))
            .put("device", input.getString("device")).put("applied", applied).put("results", result)
    }

    @Test fun downloadDoesNotRelabelGroceryAndKeepsTheRemoteCheckmarkAndLocalNote() {
        val api = Api()
        var changed = false
        val grocery = object : ServerWriter by api {
            override fun rows(home: ServerHome, operation: String, month: String?) =
                if (operation != "shoppingList:get") api.rows(home, operation, month)
                else JSONObject().put("items", JSONArray().put(JSONObject()
                    .put("id", "tea").put("name", "Tea").put("checked", changed)
                    .put("unit", if (changed) "bag" else "box").put("quantity", if (changed) 20 else 2)))
        }
        val sync = ServerSync(grocery, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val row = db.items().single { it.shopping }
            db.save(row.copy(quantity = 3.toBigDecimal(), note = "Green"))
            changed = true
            sync.run(db, rules, false)
            val local = db.items().single { it.shopping }
            assertEquals("3 box", local.amount)
            assertEquals("Green", local.note)
            assertTrue(local.checked)
            val review = db.syncOverview(rules)!!.amounts.single()
            assertEquals("20 bag", review.theirs.amount)
            db.resolveAmount(review, false)
            assertEquals("20 bag", db.items().single { it.shopping }.amount)
            val op = serverChanges(db.serverBase(), db.serverRows()).single().op
            assertEquals(setOf("note"), op.getJSONObject("fields").keys().asSequence().toSet())
            assertTrue(api.batches.isEmpty())
        }
    }

    @Test fun legacySyncChecksBeforeSendingAndRejectsDecisionsAboutStaleAmounts() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(quantity = "0.4".toBigDecimal(), unit = "kg"))
            api.quantity = 425
            val issue = assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }
            assertEquals(AMOUNT_NOTICE, issue.explanation)
            val first = db.amountReviews().single()
            assertEquals("425 g", first.theirs.amount)
            api.quantity = 450
            sync.run(db, rules, false)
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(first, true) }
            assertTrue(api.batches.isEmpty())
            assertNull(db.readableDatabase.serverPending())
        }
        KitchenStore(app, key).use { db ->
            val review = db.amountReviews().single()
            assertEquals("450 g", review.theirs.amount)
            db.resolveAmount(review, true)
            api.answer = {
                val op = it.getJSONArray("changes").getJSONObject(0)
                assertFalse(op.has("expectedAmount"))
                assertEquals(0.4, op.getJSONObject("fields").getDouble("quantity"), 0.0)
                assertEquals("kg", op.getJSONObject("fields").getString("unit"))
                throw IOException("Dropped response")
            }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            assertEquals(1, api.batches.size)
        }
    }

    @Test fun travelDoesNotTurnANoteIntoAnExpiryEditOrHideANewerHouseholdDate() {
        val api = Api().apply { expiry = "2030-03-10" }
        val sync = ServerSync(api, home)
        inZone("America/New_York") {
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, false)
                db.save(db.items().single().copy(note = "Use first"))
                api.answer = { throw IOException("Lost reply") }
                assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            }
        }
        inZone("America/Los_Angeles") {
            KitchenStore(app, key).use { db ->
                api.answer = {
                    assertTrue(it.optBoolean("settle"))
                    assertEquals(1, it.getJSONArray("changes").getJSONObject(0).getJSONObject("fields").length())
                    reply(it)
                }
                api.expiry = "2030-03-12"
                sync.run(db, rules, true)
                assertEquals("2030-03-12", db.items().single().expires.toString())
                db.save(db.items().single().copy(expires = null))
            }
        }
        inZone("Asia/Kathmandu") {
            KitchenStore(app, key).use { db ->
                api.answer = {
                    val fields = it.getJSONArray("changes").getJSONObject(0).getJSONObject("fields")
                    assertTrue(fields.has("expiresOn") && fields.isNull("expiresOn"))
                    api.expiry = null
                    reply(it)
                }
                sync.run(db, rules, true)
                assertNull(db.items().single().expires)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                assertEquals(3, api.batches.size)
            }
        }
    }

    @Test fun refreshKeepsOriginalDeltaAndExplicitClearsAfterVersionTwelveMigration() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(note = "", quantity = 375.toBigDecimal()))
            db.writableDatabase.execSQL("DROP TABLE server_sent")
            db.writableDatabase.execSQL("DROP TABLE server_writes")
            db.writableDatabase.version = 12
        }
        KitchenStore(app, key).use { db ->
            api.quantity = 450
            sync.run(db, rules, false)
            assertEquals(375, db.items().single().quantity.toInt())
            api.answer = { batch ->
                val op = batch.getJSONArray("changes").getJSONObject(0)
                val fields = op.getJSONObject("fields")
                assertEquals(-125, fields.getInt("quantityDelta"))
                assertEquals("g", op.getString("expectedUnit"))
                assertTrue(fields.has("notes") && fields.isNull("notes"))
                assertEquals(2, fields.length())
                api.quantity = 325
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(325, db.items().single().quantity.toInt())
            sync.run(db, rules, true)
            assertEquals(1, api.batches.size)
        }
    }

    @Test fun expiredSessionRejectsOtherAccountsAndPathsBeforeAuthentication() {
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        val server = CompanionServer(app, vault)
        KitchenStore(app, key).use { db ->
            ServerMirror(Api(), home).refresh(db, rules)
            db.save(Food(name = "Phone only"))
            val address = session.base.toString()
            fun reject(url: String = address, email: String = session.email, create: Boolean = false) {
                val error = assertThrows(ServerIssue::class.java) {
                    server.run(ServerCommand.Connect(url, email, "", create, ""), db, rules) { fail() }
                }
                assertTrue(error.explanation.contains("original server address"))
                assertNull(vault.load())
                assertEquals(home.id, server.restore(db).selected?.id)
                assertEquals(SyncOverview(1, 0, 0, false), db.syncOverview(rules))
            }
            reject("other.example.org")
            reject(address + "mirror")
            reject(email = "other@example.org")
            reject(create = true)
            db.writableDatabase.delete("server_refresh", null, null)
            assertThrows(ServerIssue::class.java) {
                server.run(ServerCommand.Connect(address, session.email, "", false, ""), db, rules) { fail() }
            }
        }
    }

    @Test fun lateUnauthorizedReplyDoesNotForgetAReplacementSession() {
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        val initial = ServerSession(session.base, session.email, session.token, setOf(key.database))
        val replacement = ServerSession(session.base, session.email, "R".repeat(43))
        vault.save(initial)
        val api = Api()
        val stale = object : ServerWriter by api {
            override fun homes(): List<ServerHome> {
                vault.save(replacement)
                throw ServerSessionEnded()
            }
        }
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, rules)
            val server = CompanionServer(app, vault) { stale }
            assertThrows(ServerSessionEnded::class.java) {
                kotlinx.coroutines.runBlocking { server.automatic(db, rules) { it() } }
            }
            assertTrue(vault.load()?.token == replacement.token)
            assertFalse(server.restore(db).automatic)
        }
    }

    @Test fun restoringKitchenListDoesNotUploadOrSettleAndRejectsChangedAccount() {
        val api = Api()
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        val other = home.copy(id = "second", name = "Second kitchen", current = false)
        var changeAccount = false
        var lists = 0
        val reader = object : ServerWriter by api {
            override fun homes(): List<ServerHome> {
                lists++
                if (changeAccount) vault.save(ServerSession(session.base, session.email, "B".repeat(43)))
                return listOf(home, other)
            }
        }
        val server = CompanionServer(app, vault) { reader }
        vault.save(session)
        KitchenStore(app, key).use { db ->
            ServerMirror(api, home).refresh(db, rules)
            val food = db.items().single()
            db.save(food.copy(brand = "Phone only"))
            assertEquals(SyncOverview(0, 0, 0, false), db.syncOverview(rules))
            db.save(food.copy(quantity = 425.toBigDecimal()))
            db.saveRecipe(Recipe(title = "Test recipe"))
            assertEquals(SyncOverview(1, 1, 0, false), db.syncOverview(rules))
            val sync = ServerSync(api, home)
            api.answer = { throw IOException("Lost receipt") }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            val pending = db.readableDatabase.serverPending()
            assertNotNull(pending)
            assertEquals(SyncOverview(1, 1, 0, true), db.syncOverview(rules))
            val calls = api.calls
            assertEquals(listOf(home, other), server.availableHomes(key, home))
            assertEquals(calls, api.calls)
            assertEquals(1, api.batches.size)
            assertEquals(pending, db.readableDatabase.serverPending())
            assertThrows(ServerIssue::class.java) { server.availableHomes(session.key(other), home) }
            assertEquals(1, lists)
            changeAccount = true
            assertThrows(ServerSessionEnded::class.java) { server.availableHomes(key, home) }
            assertEquals(2, lists)
            db.remove(food)
            assertEquals(SyncOverview(1, 0, 1, true), db.syncOverview(rules))
        }
        KitchenStore(app, session.key(other)).use { db ->
            assertEquals(SyncOverview(0, 0, 0, false), db.syncOverview(rules))
        }
        KitchenStore(app).use { db -> assertNull(db.syncOverview(rules)) }
    }

    @Test fun interruptedRequestSettlesBeforeRefreshAndNeverUploadsLaterEditsWithoutConsent() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(quantity = 400.toBigDecimal()))
            api.answer = { throw IOException("lost request") }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            assertThrows(IllegalStateException::class.java) { ServerMirror(api, home).refresh(db, rules) }
            db.save(db.items().single().copy(quantity = 375.toBigDecimal()))
        }
        KitchenStore(app, key).use { db ->
            api.answer = { reply(it).put("device", newId()) }
            assertThrows(IllegalArgumentException::class.java) { sync.run(db, rules, false) }
            assertNotNull(db.readableDatabase.serverPending())
            api.answer = {
                assertTrue(it.getBoolean("settle"))
                assertEquals(api.batches.first().getJSONArray("changes").toString(), it.getJSONArray("changes").toString())
                reply(it, false)
            }
            sync.run(db, rules, false)
            assertEquals(3, api.batches.size)
            assertNull(db.readableDatabase.serverPending())
            assertEquals(375, db.items().single().quantity.toInt())
            api.answer = {
                assertEquals(2, it.getInt("sequence"))
                assertEquals(-125, it.getJSONArray("changes").getJSONObject(0).getJSONObject("fields").getInt("quantityDelta"))
                api.quantity = 375
                reply(it)
            }
            sync.run(db, rules, true)
            assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
        }
    }

    @Test fun noUploadFromDifferentHouseholdsOrToLegacyServers() {
        val api = Api()
        val sync = ServerSync(api, home)
        for (source in listOf(null, session.key(home.copy(id = "other")))) KitchenStore(app, source).use { db ->
            assertThrows(IllegalArgumentException::class.java) { sync.run(db, rules, true) }
        }
        assertEquals(0, api.calls)
        KitchenStore(app, key).use { db ->
            api.supportsSync = false
            db.save(Food(name = "Offline"))
            assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }
            assertNull(db.readableDatabase.serverPending())
            sync.run(db, rules, false)
            assertEquals(2, db.items().size)
            assertTrue(api.batches.isEmpty())
        }
    }

    @Test fun incompleteListsAndRefreshCannotEraseOfflineRecords() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            api.hide = true
            sync.run(db, rules, true)
            assertEquals(1, db.items().size)
            api.removed = true
            sync.run(db, rules, false)
            assertEquals(1, db.items().size)
            sync.run(db, rules, true)
            assertTrue(db.items().isEmpty())
            assertTrue(db.serverBase().isEmpty())
        }
    }

    @Test fun localEditsDuringTransferKeepTheirOwnDeltaAndReceiveOtherFields() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val oats = db.items().single()
            db.save(oats.copy(quantity = 450.toBigDecimal()))
            api.answer = { batch ->
                // Another member also used 50g. A local edit races the reply.
                api.quantity = 400
                db.save(oats.copy(quantity = 425.toBigDecimal()))
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(425, db.items().single().quantity.toInt())
            api.answer = { batch ->
                val patch = batch.getJSONArray("changes").getJSONObject(0).getJSONObject("fields")
                assertEquals(-25, patch.getInt("quantityDelta"))
                api.quantity = 375
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(375, db.items().single().quantity.toInt())
            val publish = ServerMirror(api, home).stage(db, rules, prune = true)
            db.save(db.items().single().copy(note = "During download"))
            publish()
            assertEquals("During download", db.items().single().note)
        }
    }

    @Test fun deferringPublishWithAnOpenEditorPreservesReceiptAndOfflineData() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(quantity = 450.toBigDecimal()))
            api.answer = { api.quantity = 450; reply(it) }
            assertThrows(ServerDeferred::class.java) {
                kotlinx.coroutines.runBlocking {
                    sync.exchange(db, rules, true) { throw ServerDeferred() }
                }
            }
            assertNotNull(db.readableDatabase.serverPending())
            assertEquals(500, db.serverBase().values.single().row.number("quantity")!!.toInt())
            api.answer = { assertTrue(it.getBoolean("settle")); reply(it) }
            sync.run(db, rules, true)
            assertNull(db.readableDatabase.serverPending())
            assertEquals(2, api.batches.size)
            assertEquals(450, db.items().single().quantity.toInt())
        }
    }

    private val porridge = Recipe(title = "Porridge", ingredients = listOf(Ingredient("Oats", 100.0, "g")))
    private val serving = CookSession(porridge.id, 1.0, page = 1)

    private fun startCook(db: KitchenStore, api: Api): CookingPlan {
        ServerMirror(api, home).refresh(db, rules)
        db.saveRecipe(porridge)
        db.updateSession(serving)
        return db.planner.plan(porridge.ingredients, db.items(), 1.0)
    }

    @Test fun oldServersAndStalePreviewsCannotSendCooks() {
        val api = Api()
        KitchenStore(app, key).use { db ->
            val plan = startCook(db, api)
            fun send() = kotlinx.coroutines.runBlocking {
                ServerSync(api, home).cook(db, rules, porridge, serving, plan)
            }
            api.cooking = false
            assertThrows(ServerIssue::class.java) { send() }
            api.cooking = true
            db.save(db.items().single().copy(quantity = 300.toBigDecimal()))
            assertThrows(StalePlan::class.java) { send() }
            assertTrue(api.batches.isEmpty())
            assertEquals(ServerCookState.None, db.serverCookState())
            assertNull(db.cookSession()?.serverToken)
        }
    }

    @Test fun committedCookWithFailedDownloadSurvivesReopenAndOnlyRefreshes() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            val plan = startCook(db, api)
            api.answer = {
                val receipt = reply(it).put("shoppingChanges", 2)
                receipt.getJSONArray("results").getJSONObject(0).put("id", "remoteRecipe")
                api.quantity = 400
                api.failPull = true
                receipt
            }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking { sync.cook(db, rules, porridge, serving, plan) }
            }
            assertEquals(ServerCookState.Refreshing, db.serverCookState())
            assertEquals(2, db.cookSession()?.added)
            assertThrows(StalePlan::class.java) { db.applyPlan(porridge, 1.0, plan, true, true, rules, true) }
        }
        KitchenStore(app, key).use { db ->
            assertTrue(requireNotNull(db.cookSession()).keep)
            api.failPull = false
            sync.run(db, rules, false)
            assertEquals(1, api.batches.size)
            assertEquals(400, db.items().single().quantity.toInt())
            assertEquals(ServerCookState.None, db.serverCookState())
            assertEquals(2, db.cookSession()?.added)
        }
    }

    @Test fun pendingCookCanResumeButCannotBeReplacedStoppedOrAssignedToDinner() {
        val api = Api()
        KitchenStore(app, key).use { db ->
            val plan = startCook(db, api)
            api.answer = { throw IOException("Lost request") }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking { ServerSync(api, home).cook(db, rules, porridge, serving, plan) }
            }
            val dinner = PlannedMeal(porridge.id, LocalDate.now())
            val other = Recipe(title = "Soup")
            db.saveMeal(dinner)
            db.saveRecipe(other)
            val queued = requireNotNull(db.cookSession())
            val state = KitchenState(selected = key.database, recipes = db.recipes(), meals = db.meals(),
                session = queued, serverCook = db.serverCookState())
            db.saveCookProgress(state, queued.copy(showing = false))
            val paused = requireNotNull(db.cookSession())
            val review = state.copy(session = paused)
            val pending = db.readableDatabase.serverPending()
            assertNotNull(pending)
            for (request in listOf(paused.copy(showing = true, mealId = dinner.id),
                paused.copy(scale = 2.0), CookSession(other.id, 1.0), null)) {
                assertThrows(StalePlan::class.java) { db.saveCookProgress(review, request) }
                assertEquals(paused, db.cookSession())
                assertEquals(pending, db.readableDatabase.serverPending())
            }
            db.saveCookProgress(review, paused.copy(showing = true))
            val resumed = requireNotNull(db.cookSession())
            assertEquals(queued.copy(touchedAt = resumed.touchedAt), resumed)
            assertEquals(1, api.batches.size)
        }
    }

    @Test fun cancelledCookAllowsAnOfflineUpdateOnlyAfterSettlement() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            val plan = startCook(db, api)
            api.answer = { throw IOException("Lost request") }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking { sync.cook(db, rules, porridge, serving, plan) }
            }
            assertEquals(ServerCookState.Unconfirmed, db.serverCookState())
            assertTrue(requireNotNull(db.cookSession(Long.MAX_VALUE)).keep)
            assertThrows(StalePlan::class.java) { db.applyPlan(porridge, 1.0, plan, true, true, rules, true) }
            api.answer = { assertTrue(it.getBoolean("settle")); reply(it, false) }
            sync.run(db, rules, false)
            assertNull(db.cookSession()?.serverToken)
            db.applyPlan(porridge, 1.0, plan, true, true, rules, true)
            assertEquals(400, db.items().single().quantity.toInt())
        }
    }

    @Test fun sendsAbsoluteQuantityForNewUnitAndNoDeviceOnlyFields() {
        val oats = Food(name = "Oats", quantity = 500.toBigDecimal(), unit = "g", brand = "Store",
            expires = LocalDate.now(), barcode = "123", photo = "a".repeat(64))
        val base = mapOf(oats.id to ServerBase("stock", CloudRecords.food(oats)))
        val edited = oats.copy(unit = "kg", brand = "Other", photo = null, expires = null)
        val change = serverChanges(base, mapOf(edited.id to CloudRecords.food(edited))).single()
        val fields = change.op.getJSONObject("fields")
        assertEquals(500, fields.getInt("quantity"))
        assertEquals("kg", fields.getString("unit"))
        assertFalse(fields.has("brand") || fields.has("quantityDelta"))
        assertTrue(fields.has("photoUrl") && fields.isNull("photoUrl"))
        assertTrue(fields.has("expiresOn") && fields.isNull("expiresOn"))
        assertTrue(serverChanges(base, mapOf(oats.id to CloudRecords.food(oats.copy(brand = "New")))).isEmpty())
    }

    private fun acknowledge(batch: JSONObject): JSONObject {
        val results = JSONArray()
        val changes = batch.getJSONArray("changes")
        for (i in 0 until changes.length()) {
            val change = changes.getJSONObject(i)
            val local = change.getString("localId")
            results.put(JSONObject().put("localId", local).put("id", change.optString("remoteId", "srv-$local")))
        }
        return reply(batch, false).put("applied", true).put("results", results)
    }

    @Test fun largeUploadSettlesOnlyTheLostPageAndKeepsLaterEditsPrivateOnRefresh() {
        val api = Api()
        val sync = ServerSync(api, home)
        val rows = List(405) { Food(name = "Offline $it") }
        KitchenStore(app, key).use { db ->
            rows.forEach(db::save)
            api.answer = {
                assertFalse(it.has("settle"))
                assertEquals(200, it.getJSONArray("changes").length())
                if (it.getInt("sequence") == 2) throw IOException("Lost second reply")
                acknowledge(it)
            }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            assertEquals(200, db.serverBase().size)
            assertNotNull(db.readableDatabase.serverPending())
        }
        KitchenStore(app, key).use { db ->
            val interrupted = api.batches.last()
            val edited = interrupted.getJSONArray("changes").getJSONObject(0).getString("localId")
            db.save(rows.single { it.id == edited }.copy(note = "Later edit"))
            api.answer = {
                assertTrue(it.getBoolean("settle"))
                assertEquals(interrupted.getJSONArray("changes").toString(), it.getJSONArray("changes").toString())
                assertEquals(2, it.getInt("sequence"))
                acknowledge(it)
            }
            sync.run(db, rules, false)
            assertEquals(3, api.batches.size)
            assertEquals(6, serverChanges(db.serverBase(), db.serverRows()).size)
            api.answer = {
                assertEquals(3, it.getInt("sequence"))
                val changes = it.getJSONArray("changes")
                assertEquals(6, changes.length())
                val change = (0 until 6).map(changes::getJSONObject).single { op -> op.has("remoteId") }
                assertEquals("srv-$edited", change.getString("remoteId"))
                assertEquals("Later edit", change.getJSONObject("fields").getString("notes"))
                acknowledge(it)
            }
            sync.run(db, rules, true)
            assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            assertEquals(406, db.items().size)
        }
    }

    @Test fun longPlanResolvesRecipeIdsAcrossPagesAndSettlesWithoutRepeatingChildren() {
        val api = Api()
        val sync = ServerSync(api, home)
        val meals = List(404) { PlannedMeal(porridge.id, LocalDate.now().plusDays(it.toLong())) }
        val remoteId = "srv-${porridge.id}"
        val created = mutableSetOf<String>()
        KitchenStore(app, key).use { db ->
            db.saveRecipe(porridge)
            meals.forEach(db::saveMeal)
            api.answer = { batch ->
                val first = batch.getInt("sequence") == 1
                val changes = batch.getJSONArray("changes")
                assertEquals(200, changes.length())
                for (i in 0 until changes.length()) {
                    val op = changes.getJSONObject(i)
                    assertTrue(created.add(op.getString("localId")))
                    if (first && i == 0) assertEquals(porridge.id, op.getString("localId"))
                    else if (first) assertEquals(porridge.id, op.getString("recipeLocalId"))
                    else {
                        assertFalse(op.has("recipeLocalId"))
                        assertEquals(remoteId, op.getJSONObject("fields").getString("recipeId"))
                    }
                }
                if (!first) throw IOException("Dropped second reply")
                acknowledge(batch)
            }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            assertEquals(200, db.serverBase().size)
        }
        KitchenStore(app, key).use { db ->
            val pending = api.batches.last().getJSONArray("changes")
            val editedId = pending.getJSONObject(0).getString("localId")
            db.saveMeal(meals.single { it.id == editedId }.copy(note = "After interruption"))
            api.answer = { batch ->
                val ops = batch.getJSONArray("changes")
                if (batch.optBoolean("settle")) {
                    assertEquals(2, batch.getInt("sequence"))
                    assertEquals(pending.toString(), ops.toString())
                } else {
                    assertEquals(3, batch.getInt("sequence"))
                    assertEquals(6, ops.length())
                    for (i in 0 until ops.length()) {
                        val op = ops.getJSONObject(i)
                        if (op.has("remoteId")) {
                            assertEquals("srv-$editedId", op.getString("remoteId"))
                            assertEquals("After interruption", op.getJSONObject("fields").getString("note"))
                        } else {
                            assertTrue(created.add(op.getString("localId")))
                            assertEquals(remoteId, op.getJSONObject("fields").getString("recipeId"))
                        }
                    }
                }
                acknowledge(batch)
            }
            sync.run(db, rules, true)
            assertEquals(405, created.size)
            assertEquals(4, api.batches.size)
            assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            assertEquals(404, db.meals().count { it.recipeId == porridge.id })
            assertEquals("After interruption", db.meals().single { it.id == editedId }.note)
        }
    }

    @Test fun laterGroceryPageUsesTheConfirmedRecipeEvenIfTheLocalRecipeChanges() {
        val api = Api()
        KitchenStore(app, key).use { db ->
            db.saveRecipe(porridge)
            repeat(201) { db.save(Food(name = "Ingredient $it", shopping = true, recipeId = porridge.id)) }
            api.answer = { batch ->
                val changes = batch.getJSONArray("changes")
                if (batch.getInt("sequence") == 1) {
                    assertEquals(200, changes.length())
                    assertEquals(porridge.id, changes.getJSONObject(1).getString("recipeLocalId"))
                    db.saveRecipe(porridge.copy(title = "Edited during upload"))
                } else {
                    assertEquals(2, changes.length())
                    for (i in 0 until changes.length()) {
                        val grocery = changes.getJSONObject(i)
                        assertEquals("ShoppingItem", grocery.getString("kind"))
                        assertFalse(grocery.has("recipeLocalId"))
                        assertEquals("srv-${porridge.id}", grocery.getJSONObject("fields").getString("recipeId"))
                    }
                }
                acknowledge(batch)
            }
            ServerSync(api, home).run(db, rules, true)
            assertEquals(2, api.batches.size)
            val next = serverChanges(db.serverBase(), db.serverRows()).single().op
            assertEquals("Edited during upload", next.getJSONObject("fields").getString("title"))
        }
    }

    @Test fun largeCookSendsTheDeductionOnlyOnceAndResolvesEarlierRecipe() {
        val api = Api()
        KitchenStore(app, key).use { db ->
            val plan = startCook(db, api)
            repeat(200) { db.save(Food(name = "Other $it")) }
            api.answer = { batch ->
                val result = acknowledge(batch)
                if (batch.getInt("sequence") == 1) {
                    assertFalse(batch.has("cook"))
                    assertEquals(200, batch.getJSONArray("changes").length())
                } else {
                    assertEquals(1, batch.getJSONArray("changes").length())
                    assertEquals("srv-${porridge.id}", batch.getJSONObject("cook").getString("recipe"))
                    api.quantity = 400
                    result.put("shoppingChanges", 0)
                }
                result
            }
            kotlinx.coroutines.runBlocking { ServerSync(api, home).cook(db, rules, porridge, serving, plan) }
            assertEquals(2, api.batches.size)
            assertEquals(400, db.items().single { it.name == "Oats" }.quantity.toInt())
            assertEquals(0, db.cookSession()?.added)
            assertEquals(ServerCookState.None, db.serverCookState())
        }
    }

    @Test fun refreshBetweenPurchaseAndUploadPreservesAnEditedGrocery() {
        val writer = Api()
        var note = "Green"
        val api = object : ServerWriter by writer {
            override fun rows(home: ServerHome, operation: String, month: String?) =
                if (operation != "shoppingList:get") writer.rows(home, operation, month)
                else JSONObject().put("items", JSONArray().put(JSONObject().put("id", "tea")
                    .put("name", "Tea").put("checked", true).put("note", note)))
        }
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.putAway()
            note = "Decaf"
            sync.run(db, rules, false)
            val review = db.checkoutReviews().single()
            assertEquals("Decaf", review.request?.string("note"))
            assertEquals("Green", review.lot.note)
            note = "Mint"
            sync.run(db, rules, false)
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(review, CheckoutChoice.RemoveRequest, rules)
            }
            db.resolveCheckout(db.checkoutReviews().single(), CheckoutChoice.KeepRequest, rules)
            assertEquals("Mint", db.items().single { it.shopping }.note)
            assertTrue(db.checkoutReviews().isEmpty())
            assertTrue(writer.batches.isEmpty())
        }
    }

    @Test fun refreshOnlyReplacesEditedReviewAfterConfirmedDeletionAndDoesNotPruneOtherRows() {
        val writer = Api()
        var visible = true
        var deleted = false
        val tea = JSONObject().put("id", "tea").put("name", "Tea").put("checked", true)
        val api = object : ServerWriter by writer {
            override fun rows(home: ServerHome, operation: String, month: String?) =
                if (operation != "shoppingList:get") writer.rows(home, operation, month)
                else JSONObject().put("items", JSONArray().apply { if (visible) put(tea) })

            override fun absent(home: ServerHome, records: JSONArray): Set<String> {
                assertEquals(1, records.length())
                assertEquals("tea", records.getJSONObject(0).getString("id"))
                return if (deleted) setOf("tea") else emptySet()
            }
        }
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.putAway()
            tea.put("note", "Decaf")
            sync.run(db, rules, false)
            val edited = db.checkoutReviews().single()
            assertEquals("Decaf", edited.request?.string("note"))
            visible = false
            writer.hide = true
            sync.run(db, rules, false)
            assertEquals(edited, db.checkoutReviews().single())
            deleted = true
            sync.run(db, rules, false)
            val removed = db.checkoutReviews().single()
            assertNull(removed.request)
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(edited, CheckoutChoice.KeepRequest, rules)
            }
            db.resolveCheckout(removed, CheckoutChoice.UseHousehold, rules)
            assertEquals("Oats", db.items().single().name)
            assertTrue(writer.batches.isEmpty())
        }
    }

    @Test fun legacyPurchasesCheckEditsAndPartialListsWithoutSendingUnsupportedFields() {
        for (guarded in listOf(true, false)) {
            val target = home.copy(id = newId())
            val writer = Api()
            var hidden = false
            val tea = JSONObject().put("id", "tea").put("name", "Tea").put("checked", true)
            val api = object : ServerWriter by writer {
                override fun homes() = listOf(target)
                override fun rows(home: ServerHome, operation: String, month: String?): JSONObject = when (operation) {
                    "companion:capabilities" -> JSONObject().put("version", 1).put("checkout", guarded)
                    "shoppingList:get" -> JSONObject().put("items", JSONArray().apply { if (!hidden) put(tea) })
                    else -> writer.rows(home, operation, month)
                }
            }
            val sync = ServerSync(api, target)
            KitchenStore(app, session.key(target)).use { db ->
                sync.run(db, rules, false)
                db.putAway()
                hidden = true
                assertTrue(assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }
                    .explanation.contains("verify this grocery"))
                assertTrue(db.checkoutReviews().isEmpty())
                hidden = false
                tea.put("quantity", 4).put("checked", false).put("unit", "box")
                assertEquals(CHECKOUT_NOTICE, assertThrows(ServerIssue::class.java) {
                    sync.run(db, rules, true)
                }.explanation)
                assertTrue(writer.batches.isEmpty())
                val review = db.checkoutReviews().single()
                assertEquals("4 box", CloudRecords.toFood(requireNotNull(review.request)).amount)
                db.resolveCheckout(review, CheckoutChoice.RemoveRequest, rules)
                writer.answer = { batch ->
                    val op = batch.getJSONArray("changes").getJSONObject(0)
                    assertEquals("tea", op.getString("remoteId"))
                    assertFalse(op.has("expectedGrocery"))
                    assertEquals(guarded, op.optBoolean("checkout"))
                    hidden = true
                    acknowledge(batch).put("householdId", target.id)
                }
                sync.run(db, rules, true)
                assertEquals(1, writer.batches.size)
                assertTrue(db.checkoutReviews().isEmpty())
            }
        }
    }

    @Test fun spentLotPreservesNewerRequestAcrossRefreshOrDirectUpload() {
        for (waitForReview in listOf(false, true)) {
            val writer = Api()
            val target = home.copy(id = newId())
            val tea = JSONObject().put("id", "tea").put("name", "Tea").put("checked", true)
            val api = object : ServerWriter by writer {
                override fun homes() = listOf(target)
                override fun rows(home: ServerHome, operation: String, month: String?): JSONObject = when (operation) {
                    "companion:capabilities" -> JSONObject().put("version", 1).put("checkout", true).put("checkoutReview", true)
                    "shoppingList:get" -> JSONObject().put("items", JSONArray().put(tea))
                    else -> writer.rows(home, operation, month)
                }
            }
            val sync = ServerSync(api, target)
            KitchenStore(app, session.key(target)).use { db ->
                sync.run(db, rules, false)
                db.putAway()
                tea.put("note", "Decaf").put("checked", false)
                if (waitForReview) {
                    sync.run(db, rules, false)
                    assertEquals(1, db.checkoutReviews().size)
                }
                db.remove(db.items().single { it.name == "Tea" })
                if (!waitForReview) {
                    writer.answer = { batch ->
                        val op = batch.getJSONArray("changes").getJSONObject(0)
                        assertTrue(op.has("expectedGrocery"))
                        assertTrue(op.getJSONObject("expectedGrocery").isNull("quantity"))
                        assertFalse(op.optBoolean("checkout"))
                        reply(batch, false).put("householdId", target.id)
                    }
                    assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }
                }
                sync.run(db, rules, true)
                assertEquals(if (waitForReview) 0 else 1, writer.batches.size)
                assertTrue(db.checkoutReviews().isEmpty())
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                val request = db.items().single { it.shopping }
                assertFalse(request.checked)
                assertEquals("Decaf", request.note)
            }
        }
    }

    @Test fun missingGroceryOnOlderServerOrLostRejectionNeedsReviewBeforeAnotherUpload() {
        for (guarded in listOf(false, true)) {
            val target = home.copy(id = newId())
            val writer = Api()
            var gone = false
            val api = object : ServerWriter by writer {
                override fun homes() = listOf(target)
                override fun absent(home: ServerHome, records: JSONArray): Set<String> {
                    assertEquals(target, home)
                    assertEquals("tea", records.getJSONObject(0).getString("id"))
                    return if (gone) setOf("tea") else emptySet()
                }
                override fun rows(home: ServerHome, operation: String, month: String?): JSONObject = when (operation) {
                    "companion:capabilities" -> JSONObject().put("version", 1).put("checkout", guarded).put("checkoutReview", guarded)
                    "shoppingList:get" -> JSONObject().put("items", JSONArray().apply {
                        if (!gone) put(JSONObject().put("id", "tea").put("name", "Tea").put("checked", true))
                    })
                    else -> writer.rows(home, operation, month)
                }
            }
            val sync = ServerSync(api, target)
            KitchenStore(app, session.key(target)).use { db ->
                sync.run(db, rules, false)
                db.putAway()
                gone = true
                if (guarded) {
                    writer.answer = { batch ->
                        val ops = batch.getJSONArray("changes")
                        assertEquals(2, ops.length())
                        assertTrue(ops.getJSONObject(0).getBoolean("checkout"))
                        assertEquals("tea", ops.getJSONObject(0).getString("remoteId"))
                        throw IOException("Lost rejection")
                    }
                    assertThrows(IOException::class.java) { sync.run(db, rules, true) }
                    assertTrue(db.checkoutReviews().isEmpty())
                }
            }
            KitchenStore(app, session.key(target)).use { db ->
                writer.answer = { batch ->
                    assertTrue(batch.getBoolean("settle"))
                    reply(batch, false).put("householdId", target.id)
                }
                assertEquals(CHECKOUT_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
                assertNull(db.readableDatabase.serverPending())
                assertEquals(if (guarded) 2 else 0, writer.batches.size)
                val decision = db.syncOverview(rules)!!.purchases.single()
                assertEquals("Tea", decision.name)
                db.resolveCheckout(decision, false)
                sync.run(db, rules, true)
                assertEquals("Oats", db.items().single().name)
                assertEquals(if (guarded) 2 else 0, writer.batches.size)
            }
        }
    }

    @Test fun multiBytePayloadSplitsByBytesAndRacingRestockKeepsItsNewLink() {
        val api = Api()
        KitchenStore(app, key).use { db ->
            val bought = Food(name = "Carrots", shopping = true, checked = true)
            db.save(bought)
            val description = "é".repeat(2900)
            repeat(175) { db.saveRecipe(Recipe(title = "Dish $it", notes = description)) }
            api.answer = {
                assertTrue(it.toString().toByteArray().size < 950_000)
                if (it.getInt("sequence") == 1) db.putAway()
                acknowledge(it)
            }
            ServerSync(api, home).run(db, rules, true)
            assertEquals(2, api.batches.size)
            assertEquals(2, serverChanges(db.serverBase(), db.serverRows()).size)
            db.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_groups", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
            assertEquals(1, db.items().count { it.name == bought.name && !it.shopping })
        }
    }
}
