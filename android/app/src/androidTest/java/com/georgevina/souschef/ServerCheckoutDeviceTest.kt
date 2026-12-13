package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerCheckoutDeviceTest {
    @Test fun householdRecipesRecheckAChangedListAfterALostRejectionAndKeepMealLinks() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val address = "http://127.0.0.1:18064"
        val owner = fixtureClient(address, "owner-${newId()}@example.org", newId(), true, "Owner")
        val member = fixtureClient(address, "member-${newId()}@example.org", newId(), true, "Member")
        var file: String? = null
        try {
            val home = owner.homes().single()
            fun args() = JSONObject().put("householdId", home.id)
            owner.call("households:addMember", args().put("email", member.session.email))
            val shared = member.homes().single { it.id == home.id }
            val key = member.session.key(shared)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val sync = ServerSync(member, shared)
            assertTrue(member.rows(shared, "companion:capabilities").getBoolean("recipeReview"))
            fun steps(minutes: Int) = JSONArray().put(JSONObject().put("text", "Rest $minutes minutes.")).apply {
                if (minutes == 20) put(JSONObject().put("text", "Preheat."))
                put(JSONObject().put("text", "Bake."))
            }
            val timer = CookTimer("Step 2", 600)
            fun flour(grams: Int) = JSONArray().put(JSONObject().put("name", "Flour").put("unit", "g")
                .put("quantity", grams).put("mapping", JSONObject().put("inventoryItemLabel", "Bread flour")))
            val id = owner.call("recipes:create", args().put("title", "Pita").put("ingredients", flour(300))
                .put("steps", steps(5))) as String
            owner.call("mealPlan:add", args().put("recipeId", id).put("slot", "dinner")
                .put("date", java.time.LocalDate.now().toString()))
            fun recipes() = owner.rows(home, "recipes:list").rows("recipes", 10) { it }
            fun instruction(row: JSONObject) = row.getJSONArray("steps").getJSONObject(0).getString("text")
            val lost = object : ServerWriter by member {
                override fun commit(batch: JSONObject): JSONObject {
                    val op = batch.getJSONArray("changes").getJSONObject(0)
                    val expected = op.getJSONObject("expectedRecipe")
                    assertEquals("Rest 5 minutes.", instruction(expected))
                    assertFalse(expected.has("ingredients"))
                    owner.call("recipes:update", JSONObject().put("id", id).put("steps", steps(15))
                        .put("ingredients", flour(450)).put("notes", "Whole wheat"))
                    assertFalse(member.commit(batch).getBoolean("applied"))
                    throw IOException("Dropped recipe receipt")
                }
            }
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, false)
                val dish = db.recipes().single()
                db.saveRecipeEdit(dish, dish.copy(steps = listOf(dish.steps.first().copy(text = "Rest 10 minutes."), dish.steps.last())))
                db.updateSession(CookSession(dish.id, 1.0, page = 2, showing = false,
                    mealId = db.meals().single().id, timers = listOf(timer)))
                assertEquals("Dropped recipe receipt", assertThrows(IOException::class.java) {
                    ServerSync(lost, shared).run(db, rules, true)
                }.message)
                assertNotNull(db.readableDatabase.serverPending())
                assertEquals("Rest 15 minutes.", instruction(recipes().single()))
            }
            KitchenStore(app, key).use { db ->
                assertEquals(RECIPE_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
                assertNull(db.readableDatabase.serverPending())
                val review = db.syncOverview(rules)!!.recipes.single()
                assertEquals(setOf(RecipePart.Steps), review.parts)
                assertEquals(450.0, review.mine.ingredients.single().quantity!!, 0.0)
                assertEquals("Whole wheat", review.mine.notes)
                db.resolveRecipe(review, RecipeChoice.Device)
                owner.call("recipes:update", JSONObject().put("id", id).put("steps", steps(20)))
                assertEquals(RECIPE_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
                val newer = db.recipeReviews().single()
                assertEquals("Rest 20 minutes.", newer.theirs.steps.first().text)
                db.resolveRecipe(newer, RecipeChoice.Both)
                sync.run(db, rules, true)
                sync.run(db, rules, true)
                assertEquals(0, db.syncOverview(rules)!!.total)
                assertEquals(2, db.recipes().size)
                assertEquals(review.mine.id, db.meals().single().recipeId)
                val pause = requireNotNull(db.cookSession())
                assertEquals(db.meals().single().id, pause.mealId)
                assertEquals(3, pause.page)
                assertEquals(timer.copy(label = "Step 3"), pause.timers.single())
                db.updateSession(null)
                val original = db.storedRecipe(review.mine.id)!!
                db.saveRecipeEdit(original, original.copy(ingredients = emptyList()))
                sync.run(db, rules, true)
                assertTrue(db.storedRecipe(original.id)!!.ingredients.isEmpty())
            }
            val rows = recipes()
            assertEquals(2, rows.size)
            val original = rows.single { it.id() == id }
            val copy = rows.single { it.id() != id }
            assertEquals("Rest 20 minutes.", instruction(original))
            assertEquals(0, original.getJSONArray("ingredients").length())
            assertEquals("Pita (copy)", copy.getString("title"))
            assertEquals("Rest 10 minutes.", instruction(copy))
            assertEquals("Bread flour", copy.getJSONArray("ingredients").getJSONObject(0)
                .getJSONObject("mapping").getString("inventoryItemLabel"))
        } finally {
            file?.let { app.deleteDatabase(it) }
            runCatching { member.signOut() }
            runCatching { owner.signOut() }
        }
    }

    @Test fun ownerRemeasurementRejectsTheWholeBatchAndSurvivesALostReply() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val address = "http://127.0.0.1:18064"
        val owner = fixtureClient(address, "owner-${newId()}@example.org", newId(), true, "Owner")
        val member = fixtureClient(address, "member-${newId()}@example.org", newId(), true, "Member")
        var file: String? = null
        try {
            val home = owner.homes().single()
            fun args() = JSONObject().put("householdId", home.id)
            owner.call("households:addMember", args().put("email", member.session.email))
            val shared = member.homes().single { it.id == home.id }
            val key = member.session.key(shared)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val sync = ServerSync(member, shared)
            assertTrue(member.rows(shared, "companion:capabilities").getBoolean("amountReview"))
            val rice = owner.call("inventory:create", args().put("name", "Rice").put("quantity", 500)
                .put("unit", "g").put("locationId", "pantry")) as JSONObject
            val tea = owner.call("shoppingList:addItem", args().put("name", "Tea").put("quantity", 2)
                .put("unit", "box")) as JSONObject
            fun stock() = owner.rows(home, "inventory:list").getJSONArray("items").getJSONObject(0)
            fun grocery() = owner.rows(home, "shoppingList:get").getJSONArray("items").getJSONObject(0)
            val lost = object : ServerWriter by member {
                override fun commit(batch: JSONObject): JSONObject {
                    assertEquals(2, batch.getJSONArray("changes").length())
                    // The owner changes both measurements after the phone
                    // builds its request and before the server applies it.
                    owner.call("inventory:update", JSONObject().put("id", rice.id())
                        .put("quantity", 0.5).put("unit", "kg"))
                    owner.call("shoppingList:updateItem", JSONObject().put("id", tea.id())
                        .put("unit", "bag").put("quantity", 20).put("checked", true))
                    val receipt = member.commit(batch)
                    assertFalse(receipt.getBoolean("applied"))
                    throw IOException("Interrupted measurement reply")
                }
            }
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, false)
                db.save(db.items().single { it.shopping }.copy(quantity = 3.toBigDecimal(), note = "Green"))
                db.save(db.items().single { !it.shopping }.copy(quantity = 400.toBigDecimal(), note = "Opened"))
                assertEquals("Interrupted measurement reply", assertThrows(IOException::class.java) {
                    ServerSync(lost, shared).run(db, rules, true)
                }.message)
                assertNotNull(db.readableDatabase.serverPending())
                assertTrue(grocery().isNull("note"))
                assertTrue(stock().isNull("notes"))
            }
            KitchenStore(app, key).use { db ->
                assertEquals(AMOUNT_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
                assertNull(db.readableDatabase.serverPending())
                val amounts = db.syncOverview(rules)!!.amounts
                assertEquals(2, amounts.size)
                val pantry = amounts.single { !it.mine.shopping }
                assertEquals("400 g", pantry.mine.amount)
                assertEquals("0.5 kg", pantry.theirs.amount)
                db.resolveAmount(pantry, false)
                assertEquals(AMOUNT_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
            }
            KitchenStore(app, key).use { db ->
                val review = db.amountReviews().single()
                assertEquals("3 box", review.mine.amount)
                assertTrue(review.mine.checked)
                assertEquals("20 bag", review.theirs.amount)
                db.resolveAmount(review, true)
                sync.run(db, rules, true)
                sync.run(db, rules, true)
                assertTrue(db.amountReviews().isEmpty())
                assertEquals(0, db.syncOverview(rules)!!.total)
                assertEquals("0.5 kg", db.items().single { !it.shopping }.amount)
                assertEquals("3 box", db.items().single { it.shopping }.amount)
            }
            assertEquals("kg", stock().getString("unit"))
            assertEquals(0.5, stock().getDouble("quantity"), 0.0)
            assertEquals("Opened", stock().getString("notes"))
            assertEquals("box", grocery().getString("unit"))
            assertEquals(3, grocery().getInt("quantity"))
            assertTrue(grocery().getBoolean("checked"))
            assertEquals("Green", grocery().getString("note"))
        } finally {
            file?.let { app.deleteDatabase(it) }
            runCatching { member.signOut() }
            runCatching { owner.signOut() }
        }
    }

    @Test fun expiredSessionReopensReviewWithoutUploadingOrSigningInTwice() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val server = CompanionServer(app, vault)
        val address = "http://127.0.0.1:18064"
        val email = "cook-${newId().lowercase()}@example.org"
        val password = newId()
        val client = fixtureClient(address, email, password, true, "Cook")
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val tea = client.call("shoppingList:addItem", JSONObject().put("householdId", home.id)
                .put("name", "Tea")) as JSONObject
            vault.save(client.session)
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                assertTrue(db.items().single().unspecified)
                db.save(db.items().single().copy(quantity = 3.toBigDecimal(), unspecified = false, unit = "box", note = "Offline"))
                val lost = object : ServerWriter by client {
                    override fun commit(batch: JSONObject): JSONObject {
                        val expected = batch.getJSONArray("changes").getJSONObject(0).getJSONObject("expectedAmount")
                        assertTrue(expected.has("quantity") && expected.isNull("quantity"))
                        assertTrue(expected.has("unit") && expected.isNull("unit"))
                        client.call("shoppingList:updateItem", JSONObject().put("id", tea.id())
                            .put("unit", "bag").put("quantity", 20))
                        assertFalse(client.commit(batch).getBoolean("applied"))
                        throw IOException("Lost response")
                    }
                }
                assertEquals("Lost response", assertThrows(IOException::class.java) {
                    ServerSync(lost, home).run(db, rules, true)
                }.message)
                client.signOut()
                assertThrows(ServerSessionEnded::class.java) { server.run(ServerCommand.Refresh, db, rules) { fail() } }
                assertNull(vault.load())
                assertNotNull(db.readableDatabase.serverPending())
            }
            KitchenStore(app, key).use { db ->
                val connect = ServerCommand.Connect(address, email, password, false, "", "$address/")
                val restored = server.run(connect, db, rules) { assertSame(db, it) }
                assertEquals(home.id, restored.selected?.id)
                assertNull(db.readableDatabase.serverPending())
                val review = db.amountReviews().single()
                assertEquals("3 box", review.mine.amount)
                assertEquals("20 bag", review.theirs.amount)
                assertEquals("Offline", review.mine.note)
                val active = CompanionClient(requireNotNull(vault.load()))
                val grocery = active.rows(home, "shoppingList:get").getJSONArray("items").getJSONObject(0)
                assertTrue(grocery.isNull("note"))
                assertEquals("bag", grocery.getString("unit"))
                assertEquals(20, grocery.getInt("quantity"))
            }
        } finally {
            runCatching { vault.load()?.let { CompanionClient(it).signOut() } }
            vault.clear()
            file?.let { app.deleteDatabase(it) }
        }
    }

    @Test fun memberReviewsNewOwnerRequestsAfterOfflineCheckoutAndLostReplies() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val address = "http://127.0.0.1:18064"
        val owner = fixtureClient(address, "owner-${newId()}@example.org", newId(), true, "Owner")
        val member = fixtureClient(address, "member-${newId()}@example.org", newId(), true, "Member")
        var file: String? = null
        try {
            val home = owner.homes().single()
            fun args() = JSONObject().put("householdId", home.id)
            owner.call("households:addMember", args().put("email", member.session.email))
            val shared = member.homes().single { it.id == home.id }
            val key = member.session.key(shared)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val sync = ServerSync(member, shared)
            assertTrue(member.rows(shared, "companion:capabilities").getBoolean("checkoutReview"))
            fun add(name: String) = (owner.call("shoppingList:addItem", args().put("name", name)
                .put("quantity", 1).put("unit", "box")) as JSONObject).id()
            val tea = add("Tea")
            val oats = add("Oats")
            fun shopping() = owner.rows(home, "shoppingList:get").rows("items", 10) { it }
            fun pantry() = owner.rows(home, "inventory:list").rows("items", 10) { it }
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, false)
                db.items().forEach { db.save(it.copy(checked = true)) }
                db.putAway()
                assertEquals(2, db.items().count { !it.shopping })
            }
            var attempts = 0
            val competing = object : ServerWriter by member {
                override fun commit(batch: JSONObject): JSONObject {
                    val ops = batch.rows("changes", 4) { it }
                    val request = ops.single { it.optString("remoteId") == tea }.getJSONObject("expectedGrocery")
                    assertFalse(request.getBoolean("checked"))
                    assertEquals("box", request.getString("unit"))
                    when (++attempts) {
                        1 -> {
                            assertEquals(4, ops.size)
                            assertEquals(1, request.getInt("quantity"))
                            owner.call("shoppingList:updateItem", JSONObject().put("id", tea).put("quantity", 3))
                            owner.call("shoppingList:updateItem", JSONObject().put("id", oats).put("note", "Steel cut"))
                        }
                        2 -> {
                            assertEquals(4, ops.size)
                            assertEquals(3, request.getInt("quantity"))
                            owner.call("shoppingList:updateItem", JSONObject().put("id", tea).put("quantity", 4))
                        }
                        else -> error("Unexpected upload")
                    }
                    val result = member.commit(batch)
                    assertFalse(result.getBoolean("applied"))
                    if (attempts == 1) throw IOException("Lost checkout reply")
                    return result
                }
            }
            KitchenStore(app, key).use { db ->
                val error = assertThrows(IOException::class.java) { ServerSync(competing, shared).run(db, rules, true) }
                assertEquals("Lost checkout reply", error.message)
                assertNotNull(db.readableDatabase.serverPending())
                assertTrue(pantry().isEmpty())
            }
            // Settle the interrupted attempt on a download-only reconnect.
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, false)
                assertNull(db.readableDatabase.serverPending())
                val reviews = db.checkoutReviews()
                assertEquals(2, reviews.size)
                assertEquals("Steel cut", reviews.single { it.name == "Oats" }.request?.string("note"))
                assertEquals(3.0, reviews.single { it.name == "Tea" }.request?.number("quantity"))
                for (review in reviews) db.resolveCheckout(review, CheckoutChoice.RemoveRequest, rules)
                val error = assertThrows(ServerIssue::class.java) { ServerSync(competing, shared).run(db, rules, true) }
                assertEquals(CHECKOUT_NOTICE, error.explanation)
                assertTrue(pantry().isEmpty())
                assertEquals(2, shopping().size)
            }
            KitchenStore(app, key).use { db ->
                val review = db.checkoutReviews().single()
                assertEquals(4.0, review.request?.number("quantity"))
                db.resolveCheckout(review, CheckoutChoice.KeepRequest, rules)
                val lost = object : ServerWriter by member {
                    override fun commit(batch: JSONObject): JSONObject {
                        val ops = batch.rows("changes", 3) { it }
                        assertEquals(3, ops.size)
                        assertEquals(oats, ops.single { it.optBoolean("checkout") }.getString("remoteId"))
                        assertTrue(member.commit(batch).getBoolean("applied"))
                        throw IOException("Lost success")
                    }
                }
                assertEquals("Lost success", assertThrows(IOException::class.java) {
                    ServerSync(lost, shared).run(db, rules, true)
                }.message)
            }
            KitchenStore(app, key).use { db ->
                repeat(2) { sync.run(db, rules, true) }
                assertNull(db.readableDatabase.serverPending())
                assertTrue(db.checkoutReviews().isEmpty())
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                assertEquals("4 box", db.items().single { it.shopping }.amount)
                assertEquals(tea, shopping().single().id())
                assertEquals(4, shopping().single().getInt("quantity"))
                val lots = pantry()
                assertEquals(listOf("Oats", "Tea"), lots.map { it.getString("name") }.sorted())
                assertTrue(lots.all { it.getInt("quantity") == 1 && it.getString("unit") == "box" })

                // The owner can also remove a revised request while a
                // decision is open. Refresh must invalidate that choice.
                val rice = add("Rice")
                sync.run(db, rules, false)
                db.save(db.items().single { it.shopping && it.name == "Rice" }.copy(checked = true))
                db.putAway()
                owner.call("shoppingList:updateItem", JSONObject().put("id", rice).put("note", "Brown"))
                sync.run(db, rules, false)
                val edited = db.checkoutReviews().single()
                assertEquals("Brown", edited.request?.string("note"))
                owner.call("shoppingList:deleteItem", JSONObject().put("id", rice))
                sync.run(db, rules, false)
                val removed = db.checkoutReviews().single()
                assertNull(removed.request)
                assertThrows(android.database.SQLException::class.java) {
                    db.resolveCheckout(edited, CheckoutChoice.KeepRequest, rules)
                }
                db.resolveCheckout(removed, CheckoutChoice.UseHousehold, rules)
                sync.run(db, rules, true)
                assertEquals(tea, shopping().single().id())
                assertEquals(listOf("Oats", "Tea"), pantry().map { it.getString("name") }.sorted())
            }
        } finally {
            file?.let { app.deleteDatabase(it) }
            runCatching { member.signOut() }
            runCatching { owner.signOut() }
        }
    }

    @Test fun independentMembersStockOneGroceryAndResolveALostRejection() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val address = "http://127.0.0.1:18064"
        val owner = fixtureClient(address, "owner-${newId()}@example.org", newId(), true, "Owner")
        val member = fixtureClient(address, "member-${newId()}@example.org", newId(), true, "Member")
        val home = owner.homes().single()
        fun args() = JSONObject().put("householdId", home.id)
        fun stock() = owner.rows(home, "inventory:list").getJSONArray("items")
        val files = mutableSetOf<String>()
        try {
            owner.call("households:addMember", args().put("email", member.session.email))
            val shared = member.homes().single { it.id == home.id }
            val ownerKey = owner.session.key(home)
            val memberKey = member.session.key(shared)
            assertNotEquals(ownerKey, memberKey)
            for (key in listOf(ownerKey, memberKey)) {
                check(!app.getDatabasePath(key.database).exists())
                files.add(key.database)
            }
            assertTrue(owner.rows(home, "companion:capabilities").getBoolean("checkout"))
            val rules = Placement(app.assets)
            val sync = ServerSync(member, shared)
            for (keep in listOf(false, true)) {
                val name = if (keep) "Jasmine rice" else "Brown rice"
                owner.call("shoppingList:addItem", args().put("name", name).put("quantity", 500).put("unit", "g"))
                for ((key, session) in listOf(ownerKey to ServerSync(owner, home), memberKey to sync)) {
                    KitchenStore(app, key).use { db ->
                        session.run(db, rules, false)
                        val line = db.items().single { it.shopping }.copy(checked = true)
                        db.save(line)
                        val grams = if (key == ownerKey) "500" else "250"
                        db.putAway(listOf(Purchase(line, db.scopeId).copy(amount = grams)))
                        assertEquals("$grams g", db.items().single { it.name == name }.amount)
                    }
                }
                KitchenStore(app, ownerKey).use { ServerSync(owner, home).run(it, rules, true) }
                val lost = object : ServerWriter by member {
                    override fun commit(batch: JSONObject): JSONObject {
                        val reply = member.commit(batch)
                        assertFalse(reply.getBoolean("applied"))
                        throw IOException("Lost checkout rejection")
                    }
                }
                KitchenStore(app, memberKey).use { db ->
                    val error = assertThrows(IOException::class.java) { ServerSync(lost, shared).run(db, rules, true) }
                    assertEquals("Lost checkout rejection", error.message)
                    assertNotNull(db.readableDatabase.serverPending())
                }
                KitchenStore(app, memberKey).use { db ->
                    assertEquals(CHECKOUT_NOTICE, assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }.explanation)
                    assertNull(db.readableDatabase.serverPending())
                    val review = db.checkoutReviews().single()
                    assertEquals(name, review.name)
                    assertEquals("250 g", review.lot.amount)
                    db.resolveCheckout(review, keep)
                    sync.run(db, rules, true)
                    sync.run(db, rules, true)
                    assertTrue(db.checkoutReviews().isEmpty())
                    assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                }
                val inventory = stock()
                val lots = (0 until inventory.length()).map { inventory.getJSONObject(it) }.filter { it.getString("name") == name }
                assertEquals(if (keep) listOf(250, 500) else listOf(500), lots.map { it.getInt("quantity") }.sorted())
                assertEquals(0, owner.rows(home, "shoppingList:get").getJSONArray("items").length())
            }
        } finally {
            files.forEach { app.deleteDatabase(it) }
            runCatching { member.signOut() }
            runCatching { owner.signOut() }
        }
    }
}
