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
