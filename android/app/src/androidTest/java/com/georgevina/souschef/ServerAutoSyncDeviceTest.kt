package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Headless exercise of the same scheduler and SQLite/network paths, usable
// with a sleeping display. Create only unique per-test server databases.
@RunWith(AndroidJUnit4::class)
class ServerAutoSyncDeviceTest {
    @Test fun expiredMemberRestoresOnlyTheOfflineKitchenAndSettlesTheInterruptedWrite() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        val server = CompanionServer(app, vault)
        val address = "http://127.0.0.1:18064"
        val email = "member-${newId().lowercase()}@example.org"
        val password = newId()
        val owner = CompanionClient.authenticate(address, "owner-${newId().lowercase()}@example.org", newId(), true, "Owner")
        var file: String? = null
        try {
            val client = CompanionClient.authenticate(address, email, password, true, "Member")
            vault.save(client.session)
            val personal = client.homes().single()
            val shared = owner.homes().single()
            fun invite() {
                owner.call("households:addMember", JSONObject().put("householdId", shared.id).put("email", email))
            }
            fun stock() = owner.rows(shared, "inventory:list").getJSONArray("items")
            invite()
            val selected = client.homes().single { it.id == shared.id }
            assertFalse(selected.current)
            val key = client.session.key(selected)
            check(!app.getDatabasePath(key.database).exists())
            file = key.database
            val rules = Placement(app.assets)
            val recipe = Recipe(title = "Rice", steps = listOf(RecipeStep("Wash"), RecipeStep("Simmer")))
            val paused = CookSession(recipe.id, 1.0, page = 2, showing = false)
            KitchenStore(app, key).use { db ->
                ServerMirror(client, selected).refresh(db, rules)
                server.run(ServerCommand.Automatic(selected.id, true), db, rules) { fail() }
                db.save(Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g"))
                val lostReply = object : ServerWriter by client {
                    override fun commit(batch: JSONObject): JSONObject {
                        client.commit(batch)
                        throw java.io.IOException("Lost reply")
                    }
                }
                assertThrows(java.io.IOException::class.java) { ServerSync(lostReply, selected).run(db, rules, true) }
                assertEquals(500, stock().getJSONObject(0).getInt("quantity"))
                db.save(db.items().single().copy(quantity = 425.toBigDecimal()))
                db.saveRecipe(recipe)
                db.updateSession(paused)
                client.signOut()
                assertThrows(ServerSessionEnded::class.java) { server.run(ServerCommand.Refresh, db, rules) { fail() } }
                assertNull(vault.load())
            }
            val members = (owner.call("households:getMembers", JSONObject().put("householdId", shared.id)) as JSONObject)
                .getJSONArray("users")
            val member = List(members.length()) { members.getJSONObject(it) }.single { it.getString("email") == email }
            owner.call("households:removeMember", JSONObject().put("householdId", shared.id).put("memberId", member.id()))
            KitchenStore(app, key).use { db ->
                fun connect() = ServerCommand.Connect("$address/", email.uppercase(), password, false, "")
                val pending = requireNotNull(db.readableDatabase.serverPending())
                val denied = assertThrows(ServerIssue::class.java) { server.run(connect(), db, rules) { fail() } }
                assertTrue(denied.explanation.contains("no longer has access"))
                assertNull(vault.load())
                assertEquals(pending, db.readableDatabase.serverPending())
                assertEquals(paused, db.cookSession())
                invite()
                val status = server.run(connect(), db, rules) { assertSame(db, it) }
                assertEquals(shared.id, status.selected?.id)
                assertEquals(personal.id, status.homes.single { it.current }.id)
                assertFalse(status.automatic)
                assertNull(db.readableDatabase.serverPending())
                assertEquals(paused, db.cookSession())
                assertEquals(425, db.items().single().quantity.toInt())
                assertEquals(SyncOverview(1, 1, 0, false), db.syncOverview(rules))
                assertEquals(1, stock().length())
                assertEquals(500, stock().getJSONObject(0).getInt("quantity"))
                assertEquals(0, owner.rows(shared, "recipes:list").getJSONArray("recipes").length())
            }
            KitchenStore(app, key).use { db ->
                val active = CompanionClient(requireNotNull(vault.load()))
                assertEquals(shared.id, server.restore(db).selected?.id)
                runBlocking { server.cook(db, rules, ServerCommand.Sync) }
                assertEquals(425, stock().getJSONObject(0).getInt("quantity"))
                assertEquals(1, owner.rows(shared, "recipes:list").getJSONArray("recipes").length())
                assertEquals(0, active.rows(personal, "inventory:list").getJSONArray("items").length())
                assertEquals(0, active.rows(personal, "recipes:list").getJSONArray("recipes").length())
                assertEquals(paused, db.cookSession())
            }
        } finally {
            runCatching { vault.load()?.let { CompanionClient(it).signOut() } }
            runCatching { owner.signOut() }
            vault.clear()
            file?.let { app.deleteDatabase(it) }
        }
    }

    @Test fun sendsAndFetchesAfterResumeWithoutLeakingBetweenKitchens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableServer") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val alias = "fixture-${newId()}"
        val vault = ServerVault(EncryptedAccountFile(app, alias))
        val server = CompanionServer(app, vault)
        val client = CompanionClient.authenticate("http://127.0.0.1:18064",
            "cook-${newId().lowercase()}@example.org", newId(), true, "Fixture")
        val files = mutableListOf<String>()
        try {
            val home = client.homes().single()
            client.call("households:create", JSONObject().put("name", "Second kitchen"))
            val second = client.homes().single { it.id != home.id }
            val rules = Placement(app.assets)
            vault.save(client.session)
            fun database(home: ServerHome): KitchenStore {
                val source = client.session.key(home)
                check(!app.getDatabasePath(source.database).exists())
                files.add(source.database)
                return KitchenStore(app, source)
            }
            val first = database(home)
            first.use {
                ServerMirror(client, home).refresh(it, rules)
                it.save(Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g"))
                server.run(ServerCommand.Automatic(home.id, true), it, rules) { fail() }
                assertTrue(server.restore(it).automatic)
            }
            database(second).use {
                ServerMirror(client, second).refresh(it, rules)
                assertFalse(server.restore(it).automatic)
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { server.automatic(it, rules) { apply -> apply() } }
                }
            }
            KitchenStore(app, client.session.key(home)).use { db ->
                val key = db.scopeId
                assertTrue(server.restore(db).homes.isEmpty())
                assertEquals(setOf(home.id, second.id), server.availableHomes(client.session.key(home), home).map { it.id }.toSet())
                assertEquals(SyncOverview(1, 0, 0, false), db.syncOverview(rules))
                assertEquals(0, client.rows(home, "inventory:list").getJSONArray("items").length())
                runBlocking {
                    val events = Channel<Result<Unit>>(Channel.UNLIMITED)
                    val main = CoroutineScope(coroutineContext + Dispatchers.Main.immediate)
                    val scheduler = ServerAutoSync(main) { selected ->
                        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                        events.send(runCatching {
                            check(key == selected)
                            withContext(Dispatchers.IO) {
                                server.automatic(db, rules) { apply -> apply() }
                            }
                            Unit
                        })
                        ServerAutoSync.Result.Done
                    }
                    suspend fun waitForSync() = withTimeout(20_000) { events.receive().getOrThrow() }
                    fun remote() = client.rows(home, "inventory:list").getJSONArray("items").getJSONObject(0)
                    withContext(Dispatchers.Main.immediate) { scheduler.resume(key) }
                    waitForSync()
                    assertEquals(500, remote().getInt("quantity"))
                    assertEquals(SyncOverview(0, 0, 0, false), db.syncOverview(rules))
                    val rice = db.items().single()
                    db.save(rice.copy(quantity = 425.toBigDecimal()))
                    assertEquals(SyncOverview(0, 1, 0, false), db.syncOverview(rules))
                    withContext(Dispatchers.Main.immediate) { repeat(3) { scheduler.edited(key) } }
                    waitForSync()
                    assertEquals(425, remote().getInt("quantity"))
                    withContext(Dispatchers.Main.immediate) { scheduler.pause(key) }
                    client.call("inventory:update", JSONObject().put("id", remote().id()).put("quantity", 350))
                    withContext(Dispatchers.Main.immediate) { scheduler.now(key) }
                    delay(200)
                    assertTrue(events.tryReceive().isFailure)
                    assertEquals(425, db.items().single().quantity.toInt())
                    withContext(Dispatchers.Main.immediate) { scheduler.resume(key) }
                    waitForSync()
                    assertEquals(350, db.items().single().quantity.toInt())
                    withContext(Dispatchers.Main.immediate) { scheduler.pause(key) }
                }
                assertEquals(0, client.rows(second, "inventory:list").getJSONArray("items").length())
                server.run(ServerCommand.Automatic(home.id, false), db, rules) { fail() }
                assertFalse(server.restore(db).automatic)
            }
        } finally {
            try { client.signOut() } finally {
                vault.clear()
                files.forEach { app.deleteDatabase(it) }
            }
        }
    }
}
