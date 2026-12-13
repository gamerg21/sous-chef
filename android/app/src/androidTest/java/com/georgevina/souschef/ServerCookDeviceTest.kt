package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerCookDeviceTest {
    @Test fun cookAgainstLiveStockThenRecoverACommittedMealAfterReopen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val client = fixtureClient("http://127.0.0.1:18064",
            "cook-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        var file: String? = null
        try {
            val server = CompanionServer(app, vault)
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            vault.save(client.session)
            val rules = Placement(app.assets)
            val day = LocalDate.now()
            fun stock() = client.rows(home, "inventory:list").getJSONArray("items")
            val remote = client.call("inventory:create", JSONObject().put("householdId", home.id)
                .put("name", "Rice").put("quantity", 500).put("unit", "g").put("locationId", "pantry")
                .put("expiresOn", day.plusDays(3).toString())) as JSONObject
            val recipe = Recipe(title = "Rice bowls", servings = 2,
                ingredients = listOf(Ingredient("Rice", 100.0, "g"), Ingredient("Beans", 50.0, "g")),
                steps = listOf(RecipeStep("Cook.")))
            val meal = PlannedMeal(recipe.id, day, servings = 4)
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                db.saveRecipe(recipe)
                db.saveMeal(meal)
                val session = CookSession(recipe.id, 2.0, page = 2, mealId = meal.id)
                db.updateSession(session)
                val preview = db.planner.plan(recipe.ingredients, db.items(), session.scale)
                assertEquals(300.0, preview.deductions.single().remaining, 0.00001)
                // Another member uses 100 g between preview and confirmation.
                client.call("inventory:update", JSONObject().put("id", remote.id()).put("quantityDelta", -100))
                val loseReply = object : ServerWriter by client {
                    override fun commit(batch: JSONObject): JSONObject {
                        client.commit(batch)
                        throw IOException("Simulated interrupted reply")
                    }
                }
                val interrupted = CompanionServer(app, vault) { loseReply }
                assertThrows(IOException::class.java) {
                    runBlocking { interrupted.cook(db, rules, ServerCommand.Cook(recipe, session, preview)) }
                }
                assertEquals(200, stock().getJSONObject(0).getInt("quantity"))
                assertEquals(ServerCookState.Unconfirmed, db.serverCookState())
                assertNotNull(db.cookSession()?.serverToken)
                assertThrows(StalePlan::class.java) {
                    db.applyPlan(recipe, 2.0, preview, true, true, rules, keepResult = true)
                }
            }
            KitchenStore(app, key).use { db ->
                assertTrue(requireNotNull(db.cookSession()).keep)
                runBlocking { server.cook(db, rules, ServerCommand.CheckCook) }
                assertEquals(ServerCookState.None, db.serverCookState())
                assertEquals(1, db.cookSession()?.added)
                assertEquals(200, db.items().single { !it.shopping }.quantity.toInt())
                assertEquals(200, stock().getJSONObject(0).getInt("quantity"))
                assertEquals(100, db.items().single { it.shopping }.quantity.toInt())
                assertNotNull(db.meals().single { it.id == meal.id }.cookedAt)
                assertTrue(client.rows(home, "mealPlan:list").getJSONArray("entries").getJSONObject(0).getBoolean("cooked"))
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                db.updateSession(null)
                // Cook the same recipe outside the plan, finishing the dated lot.
                val current = db.recipes().single()
                val session = CookSession(current.id, 2.0, page = 2, addMissing = false)
                db.updateSession(session)
                val preview = db.planner.plan(current.ingredients, db.items(), session.scale)
                runBlocking { server.cook(db, rules, ServerCommand.Cook(current, session, preview)) }
                assertEquals(0, db.cookSession()?.added)
                assertTrue(db.items().all { it.shopping })
                assertEquals(0, stock().length())
                assertEquals("Rice", db.outcomes().single().name)
                assertFalse(db.outcomes().single().wasted)
                assertEquals(1, db.items().size)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                db.updateSession(null)

                // Running out during offline cooking must not delete a refill
                // that another member added after the phone went offline.
                val lot = client.call("inventory:create", JSONObject().put("householdId", home.id)
                    .put("name", "Rice").put("quantity", 100).put("unit", "g").put("locationId", "pantry")
                    .put("expiresOn", day.plusDays(2).toString())) as JSONObject
                val sync = ServerSync(client, home)
                sync.run(db, rules, false)
                val dish = db.recipes().single()
                db.updateSession(CookSession(dish.id, 1.0, page = 2, addMissing = false))
                val localPreview = db.planner.plan(dish.ingredients, db.items(), 1.0)
                db.applyPlan(dish, 1.0, localPreview, true, false, rules, keepResult = true)
                assertTrue(db.items().single { !it.shopping }.out)
                val refillDate = day.plusDays(14)
                client.call("inventory:update", JSONObject().put("id", lot.id()).put("quantityDelta", 250)
                    .put("expiresOn", refillDate.toString()))
                sync.run(db, rules, true)
                assertEquals(250, stock().getJSONObject(0).getInt("quantity"))
                assertEquals(250, db.items().single { !it.shopping }.quantity.toInt())
                assertEquals(refillDate, db.items().single { !it.shopping }.expires)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
        } finally {
            try { client.signOut() } finally {
                vault.clear()
                file?.let { app.deleteDatabase(it) }
            }
        }
    }

    @Test fun pausedCookFollowsReplacementRowsAndKeepsItsGuardWhenTheMealDisappears() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val client = fixtureClient("http://127.0.0.1:18064",
            "pause-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            vault.save(client.session)
            val companion = CompanionServer(app, vault)
            val dish = Recipe(title = "Test rice", servings = 2,
                ingredients = listOf(Ingredient("Rice", 100.0, "g"), Ingredient("Beans", 25.0, "g")),
                steps = listOf(RecipeStep("Wash"), RecipeStep("Steam"), RecipeStep("Serve")))
            val meal = PlannedMeal(dish.id, LocalDate.now(), servings = 4)
            val timer = CookTimer("Steam", 300, customStep = 1)
            val paused = CookSession(dish.id, 2.0, 2, setOf(dish.ingredients.first().id), mealId = meal.id,
                showing = false, timers = listOf(timer))
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                db.saveRecipe(dish)
                db.saveMeal(meal)
                db.updateSession(paused)
                runBlocking { companion.cook(db, rules, ServerCommand.Sync) }
                val saved = db.recipes().single()
                // iOS keeps local identities on an unchanged round trip.
                assertEquals(dish.ingredients, saved.ingredients)
                assertEquals(dish.steps, saved.steps)
                assertEquals(paused, db.cookSession())
                val ids = db.serverBase()
                val changed = dish.copy(ingredients = dish.ingredients.reversed(), steps = dish.steps.relocate(1, 0))
                val args = CloudRecords.recipe(changed).arguments()
                client.call("recipes:update", JSONObject().put("id", ids.getValue(dish.id).remoteId)
                    .put("ingredients", args.getJSONArray("ingredients")).put("steps", args.getJSONArray("steps")))
                client.call("mealPlan:update", JSONObject().put("id", ids.getValue(meal.id).remoteId).put("servings", 6))
                runBlocking { companion.cook(db, rules, ServerCommand.Refresh) }
            }
            KitchenStore(app, key).use { db ->
                val current = db.recipes().single()
                val resumed = requireNotNull(db.cookSession())
                assertEquals("Steam", current.steps.first().text)
                assertEquals("Rice", current.ingredients.last().name)
                assertNotEquals(dish.ingredients.first().id, current.ingredients.last().id)
                assertNotEquals(dish.steps[1].id, current.steps.first().id)
                assertEquals(paused.copy(scale = 3.0, page = 1, gathered = setOf(current.ingredients.last().id),
                    timers = listOf(timer.copy(customStep = 0))), resumed)
                client.call("mealPlan:remove", JSONObject().put("id", db.serverBase().getValue(meal.id).remoteId))
                runBlocking { companion.cook(db, rules, ServerCommand.Sync) }
                assertTrue(db.meals().isEmpty())
                assertEquals(resumed, db.cookSession())
                val preview = db.planner.plan(current.ingredients, db.items(), resumed.scale)
                assertThrows(StalePlan::class.java) { db.applyPlan(current, resumed.scale, preview, true, true, rules) }
                assertTrue(db.items().isEmpty())
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
        } finally {
            vault.clear()
            try { client.signOut() } finally { file?.let { app.deleteDatabase(it) } }
        }
    }

    @Test fun changingTimeZonesDoesNotOverwriteAnIndependentExpiryAfterALostReply() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val client = fixtureClient("http://127.0.0.1:18064",
            "expiry-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        val original = TimeZone.getDefault()
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val day = LocalDate.parse("2030-03-10")
            fun remote() = client.rows(home, "inventory:list").getJSONArray("items").getJSONObject(0)
            var requests = 0
            val writer = object : ServerWriter by client {
                override fun commit(batch: JSONObject): JSONObject {
                    val ops = batch.getJSONArray("changes")
                    assertEquals(1, ops.length())
                    val patch = ops.getJSONObject(0).getJSONObject("fields")
                    when (++requests) {
                        1 -> assertEquals(day.toString(), patch.getString("expiresOn"))
                        2, 3 -> {
                            assertEquals(requests == 3, batch.optBoolean("settle"))
                            assertEquals(setOf("notes"), patch.keys().asSequence().toSet())
                        }
                        4 -> assertTrue(patch.has("expiresOn") && patch.isNull("expiresOn"))
                        else -> error("Unexpected extra edit")
                    }
                    val response = client.commit(batch)
                    if (requests == 2) throw IOException("Lost note reply")
                    return response
                }
            }
            val sync = ServerSync(writer, home)
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            KitchenStore(app, key).use { db ->
                db.save(Food(name = "Yogurt", expires = day))
                sync.run(db, rules, true)
                db.save(db.items().single().copy(note = "Use first"))
                assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            }
            client.call("inventory:update", JSONObject().put("id", remote().id())
                .put("expiresOn", day.plusDays(2).toString()))
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            KitchenStore(app, key).use { db ->
                assertEquals(SyncOverview(0, 1, 0, true), db.syncOverview(rules))
                assertEquals(2, requests)
                sync.run(db, rules, true)
                assertEquals(SyncOverview(0, 0, 0, false), db.syncOverview(rules))
                assertEquals(day.plusDays(2), db.items().single().expires)
                assertEquals("Use first", db.items().single().note)
                assertEquals(day.plusDays(2).toString(), remote().getString("expiresOn"))
                assertEquals(3, requests)
            }
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, true)
                assertEquals(3, requests)
                db.save(db.items().single().copy(expires = null))
                sync.run(db, rules, true)
                assertNull(db.items().single().expires)
                assertTrue(remote().isNull("expiresOn"))
                assertEquals(4, requests)
            }
        } finally {
            TimeZone.setDefault(original)
            try { client.signOut() } finally { file?.let { app.deleteDatabase(it) } }
        }
    }

    @Test fun recoverRecipeReceiptAndResolveAPlanAcrossPages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val client = fixtureClient("http://127.0.0.1:18064",
            "plan-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val dish = Recipe(title = "Test risotto", servings = 3,
                ingredients = listOf(Ingredient("Rice", 1.0, "cup")), steps = listOf(RecipeStep("Stir.")))
            val day = LocalDate.now()
            val plan = List(405) { PlannedMeal(dish.id, day.plusDays(it.toLong()), servings = 3) }
            val sizes = mutableListOf<Int>()
            fun recipes() = client.rows(home, "recipes:list").getJSONArray("recipes")
            fun meals() = client.rows(home, "mealPlan:list").getJSONArray("entries")
            val writer = object : ServerWriter by client {
                override fun commit(batch: JSONObject): JSONObject {
                    val changes = batch.getJSONArray("changes")
                    sizes.add(changes.length())
                    val reply = client.commit(batch)
                    if (sizes.size == 1) throw IOException("Lost recipe receipt")
                    return reply
                }
            }
            val sync = ServerSync(writer, home)
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                assertTrue(db.recipes().isEmpty() && db.meals().isEmpty())
                db.writableDatabase.beginTransaction()
                try {
                    db.saveRecipe(dish)
                    plan.forEach(db::saveMeal)
                    db.writableDatabase.setTransactionSuccessful()
                } finally { db.writableDatabase.endTransaction() }
                assertThrows(IOException::class.java) { sync.run(db, rules, true) }
                assertEquals(1, recipes().length())
                assertEquals(199, meals().length())
                db.saveMeal(plan.first().copy(note = "Extra herbs"))
            }
            KitchenStore(app, key).use { db ->
                sync.run(db, rules, true)
                assertEquals(listOf(200, 200, 200, 7), sizes)
                assertEquals(1, recipes().length())
                val remote = recipes().getJSONObject(0).getString("id")
                val entries = meals()
                assertEquals(405, entries.length())
                assertTrue((0 until entries.length()).all { entries.getJSONObject(it).getString("recipeId") == remote })
                assertEquals(plan.map { it.id }, db.meals().map { it.id })
                assertEquals("Extra herbs", db.meals().first().note)
                assertTrue(db.meals().all { it.recipeId == dish.id })
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                sync.run(db, rules, true)
                assertEquals(4, sizes.size)
                db.deleteRecipe(db.recipes().single())
                sync.run(db, rules, true)
                assertEquals(listOf(200, 200, 6), sizes.drop(4))
                assertEquals(0, recipes().length())
                assertEquals(0, meals().length())
                assertTrue(db.meals().isEmpty() && db.recipes().isEmpty())
            }
        } finally {
            try { client.signOut() } finally { file?.let { app.deleteDatabase(it) } }
        }
    }

    @Test fun recoverTheSecondOfThreePagesAndMergeIndependentChanges() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val client = fixtureClient("http://127.0.0.1:18064",
            "batch-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        var file: String? = null
        try {
            val home = client.homes().single()
            val key = client.session.key(home)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val recipe = Recipe(title = "Fruit salad", servings = 2,
                ingredients = listOf(Ingredient("Apples", 2.0, "each")), steps = listOf(RecipeStep("Chop.")))
            val meal = PlannedMeal(recipe.id, LocalDate.now())
            val grocery = Food(name = "Apples", shopping = true, recipeId = recipe.id)
            val sizes = mutableListOf<Int>()
            var lost = ""
            var remoteId = ""
            val writer = object : ServerWriter by client {
                override fun commit(batch: JSONObject): JSONObject {
                    val changes = batch.getJSONArray("changes")
                    sizes.add(changes.length())
                    val result = client.commit(batch)
                    if (sizes.size == 2) {
                        val row = result.getJSONArray("results").getJSONObject(0)
                        lost = row.getString("localId")
                        remoteId = row.getString("id")
                        throw IOException("Simulated second receipt lost")
                    }
                    return result
                }
            }
            fun stock() = client.rows(home, "inventory:list").getJSONArray("items")
            KitchenStore(app, key).use { db ->
                ServerMirror(client, home).refresh(db, rules)
                assertTrue(db.items().isEmpty())
                db.saveRecipe(recipe)
                db.saveMeal(meal)
                db.save(grocery)
                db.writableDatabase.beginTransaction()
                try {
                    repeat(405) { db.save(Food(name = "Batch $it", quantity = 500.toBigDecimal(), unit = "g")) }
                    db.writableDatabase.setTransactionSuccessful()
                } finally { db.writableDatabase.endTransaction() }
                assertThrows(IOException::class.java) { ServerSync(writer, home).run(db, rules, true) }
                assertEquals(listOf(200, 200), sizes)
                assertEquals(397, stock().length())
                val row = db.items().single { it.id == lost }
                db.save(row.copy(note = "Later edit", quantity = 475.toBigDecimal()))
            }
            client.call("inventory:update", JSONObject().put("id", remoteId).put("quantityDelta", -50))
            KitchenStore(app, key).use { db ->
                val sync = ServerSync(writer, home)
                sync.run(db, rules, false)
                assertEquals(397, stock().length())
                assertEquals(9, serverChanges(db.serverBase(), db.serverRows()).size)
                sync.run(db, rules, true)
                assertEquals(listOf(200, 200, 200, 9), sizes)
                assertEquals(405, stock().length())
                val changed = db.items().single { it.id == lost }
                assertEquals("Later edit", changed.note)
                assertEquals(425, changed.quantity.toInt())
                assertEquals(recipe.id, db.recipes().single().id)
                assertEquals(recipe.id, db.meals().single().recipeId)
                assertEquals(recipe.id, db.items().single { it.shopping }.recipeId)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                sync.run(db, rules, true)
                assertEquals(4, sizes.size)
                assertEquals(405, stock().length())
            }
        } finally {
            try { client.signOut() } finally { file?.let { app.deleteDatabase(it) } }
        }
    }
}
