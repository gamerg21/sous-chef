package com.georgevina.souschef

import android.app.job.JobInfo
import android.app.job.JobScheduler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// The real service uses the installed selection and vault. Only the separate
// disposable HTTPS package may run this test, never the user's debug app.
@RunWith(AndroidJUnit4::class)
class ServerBackgroundDeviceTest {
    @Test fun stoppedKitchenUploadsDownloadsAndHonorsRevocation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        assumeTrue(app.packageName == "com.georgevina.souschef.companioncheck")
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableTls") == "true")
        val selection = KitchenSelection(app)
        val vault = ServerVault(EncryptedAccountFile(app, "kitchen-server-v1"))
        val scheduler = requireNotNull(app.getSystemService(JobScheduler::class.java))
        check(selection.current() == null && vault.load() == null && scheduler.allPendingJobs.isEmpty())
        fun user(email: String) = CompanionClient.authenticate("https://127.0.0.1:18065", email, newId(), true, "Kitchen")
        val owner = user("owner-${newId().lowercase()}@example.org")
        val email = "guest-${newId().lowercase()}@example.org"
        val guest = user(email)
        val shared = owner.homes().single()
        owner.call("households:addMember", JSONObject().put("householdId", shared.id).put("email", email))
        val home = guest.homes().single { it.id == shared.id }
        val personal = guest.homes().single { it.current }
        val key = guest.session.key(home)
        val other = guest.session.key(personal)
        val ownerKey = owner.session.key(shared)
        val files = listOf(key, other, ownerKey)
        check(files.none { app.getDatabasePath(it.database).exists() })
        val rules = Placement(app.assets)
        val server = CompanionServer(app, vault)
        fun pantry() = owner.rows(shared, "inventory:list").getJSONArray("items")
        fun runJob() {
            assertTrue(ServerJobs.schedule(app, enabled = true, leaving = true))
            val periodic = requireNotNull(scheduler.getPendingJob(ServerJobs.PERIODIC))
            assertTrue(periodic.isPeriodic && periodic.isPersisted && periodic.extras.isEmpty)
            assertEquals(JobInfo.NETWORK_TYPE_ANY, periodic.networkType)
            runBlocking {
                withTimeout(45_000) {
                    while (scheduler.getPendingJob(ServerJobs.LEAVING) != null) delay(100)
                }
            }
        }
        try {
            vault.save(guest.session)
            selection.select(key)
            KitchenStore(app, key).use { db ->
                ServerMirror(guest, home).refresh(db, rules)
                db.save(Food(name = "Rice"))
                val foreground = server.run(ServerCommand.Automatic(home.id, true), db, rules) { fail() }
                assertTrue(foreground.automatic)
                assertFalse(foreground.background)
            }
            runJob()
            assertEquals(0, pantry().length())
            KitchenStore(app, key).use { db ->
                server.run(ServerCommand.Automatic(home.id, true, background = true), db, rules) { fail() }
                assertTrue(server.restore(db).background)
            }
            KitchenStore(app, other).use { db ->
                ServerMirror(guest, personal).refresh(db, rules)
                db.save(Food(name = "Private"))
            }
            selection.select(other)
            runJob()
            assertEquals(0, guest.rows(personal, "inventory:list").getJSONArray("items").length())
            assertEquals(0, pantry().length())
            selection.select(key)
            KitchenStore(app, ownerKey).use { db ->
                ServerMirror(owner, shared).refresh(db, rules)
                db.save(Food(name = "Apples"))
                ServerSync(owner, shared).run(db, rules, true)
            }
            runJob()
            assertEquals(2, pantry().length())
            KitchenStore(app, key).use { db ->
                assertEquals(setOf("Apples", "Rice"), db.items().map { it.name }.toSet())
                assertNull(db.readableDatabase.serverPending())
            }
            // Use the actual activity, its selected ViewModel and the normal
            // onStop callback. No manual job scheduling during this step.
            FirstLaunch(app).complete()
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                lateinit var kitchen: Kitchen
                activity.onActivity { kitchen = ViewModelProvider(it)[Kitchen::class.java] }
                runBlocking {
                    withTimeout(15_000) {
                        withContext(Dispatchers.Main) {
                            while (!kitchen.autoSync.active(key.database) || kitchen.state.value.busy ||
                                kitchen.serverStatus.value.syncing) delay(25)
                            assertTrue(kitchen.serverStatus.value.background)
                            val saved = CompletableDeferred<Unit>()
                            kitchen.save(kitchen.state.value.items.single { it.name == "Rice" }.copy(note = "Leaving")) {
                                saved.complete(Unit)
                            }
                            saved.await()
                        }
                    }
                }
                activity.moveToState(Lifecycle.State.CREATED)
                assertFalse(kitchen.autoSync.active(key.database))
                runBlocking {
                    withTimeout(45_000) {
                        while (scheduler.getPendingJob(ServerJobs.LEAVING) != null) delay(100)
                    }
                }
                val rows = pantry()
                assertEquals("Leaving", List(rows.length()) { rows.getJSONObject(it) }
                    .single { it.getString("name") == "Rice" }.getString("notes"))
                activity.moveToState(Lifecycle.State.RESUMED)
                assertEquals("Leaving", kitchen.state.value.items.single { it.name == "Rice" }.note)
                // Disable queueing another stop job when closing the test activity.
                activity.onActivity { kitchen.server(ServerCommand.Automatic(home.id, true)) }
                runBlocking { withTimeout(10_000) { while (kitchen.state.value.busy) delay(25) } }
                assertFalse(kitchen.serverStatus.value.background)
                assertTrue(scheduler.allPendingJobs.isEmpty())
            }
            KitchenStore(app, key).use { db ->
                server.run(ServerCommand.Automatic(home.id, true, background = true), db, rules) { fail() }
                db.save(Food(name = "Beans"))
            }
            val members = (owner.call("households:getMembers", JSONObject().put("householdId", shared.id)) as JSONObject)
                .getJSONArray("users")
            val guestId = List(members.length()) { members.getJSONObject(it) }.single { it.getString("email") == email }.id()
            owner.call("households:removeMember", JSONObject().put("householdId", shared.id).put("memberId", guestId))
            runJob()
            assertEquals(2, pantry().length())
            KitchenStore(app, key).use { db ->
                assertEquals(3, db.items().size)
                assertNull(db.readableDatabase.serverPending())
                server.run(ServerCommand.Automatic(home.id, false), db, rules) { fail() }
                assertFalse(server.restore(db).background)
            }
            assertTrue(ServerJobs.schedule(app, false))
            assertTrue(scheduler.allPendingJobs.isEmpty())
        } finally {
            ServerJobs.schedule(app, false)
            selection.select(null)
            vault.clear()
            files.forEach { app.deleteDatabase(it.database) }
        }
    }
}
