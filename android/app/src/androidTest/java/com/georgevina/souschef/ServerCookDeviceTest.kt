package com.georgevina.souschef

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
class ServerCookDeviceTest {
    @Test fun cookAgainstLiveStockThenRecoverACommittedMealAfterReopen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val client = CompanionClient.authenticate("http://127.0.0.1:18064",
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
}
